package ch.weissheimer.poly.data

import ch.weissheimer.poly.annotation.Annotation
import ch.weissheimer.poly.annotation.AnnotationColor
import ch.weissheimer.poly.annotation.AnnotationType
import ch.weissheimer.poly.annotation.EmbeddedMarking
import ch.weissheimer.poly.annotation.ReAnchor
import ch.weissheimer.poly.annotation.TextAnchor
import ch.weissheimer.poly.core.DocumentFormat
import ch.weissheimer.poly.data.db.AnnotationDao
import ch.weissheimer.poly.data.db.AnnotationEntity
import java.util.UUID

class ReAnchorOutcome(
    val anchored: List<Annotation>,
    val orphanedCount: Int,
)

class AnnotationRepository(
    private val dao: AnnotationDao,
    private val importLog: EmbeddedImportLog = EmbeddedImportLog.InMemory(),
) {

    fun observeAnnotatedHashes() = dao.observeAnnotatedHashes()

    suspend fun save(annotation: Annotation) = dao.upsert(annotation.toEntity(orphaned = false))

    suspend fun delete(id: String) = dao.delete(id)

    /** The file with [fileHash] was written by us from what the database holds. */
    fun markImported(fileHash: String) = importLog.add(fileHash)

    /**
     * Takes markings found in the file itself over into the database, once per
     * file content. Those already [existing] are skipped, as are repetitions
     * within the file (earlier versions wrote the same marking several times).
     *
     * @return the added annotations.
     */
    suspend fun importEmbedded(
        info: DocumentInfo,
        embedded: List<EmbeddedMarking>,
        existing: List<Annotation>,
    ): List<Annotation> = importEmbedded(info.uri.toString(), info.sha256, embedded, existing)

    suspend fun importEmbedded(
        fileUri: String,
        fileHash: String,
        embedded: List<EmbeddedMarking>,
        existing: List<Annotation>,
    ): List<Annotation> {
        if (embedded.isEmpty() || importLog.contains(fileHash)) return emptyList()
        val added = mutableListOf<Annotation>()
        val now = System.currentTimeMillis()
        for (marking in embedded) {
            if ((existing + added).any { marking.sameShapeAs(it.type, it.pageIndex, it.points) }) continue
            added += Annotation(
                id = UUID.randomUUID().toString(),
                fileHash = fileHash,
                fileUri = fileUri,
                format = DocumentFormat.PDF,
                type = marking.type,
                color = marking.color,
                anchor = null,
                pageIndex = marking.pageIndex,
                points = marking.points,
                createdAt = now + added.size, // keeps the stacking order
                updatedAt = now,
            )
        }
        dao.upsertAll(added.map { it.toEntity(orphaned = false) })
        importLog.add(fileHash)
        return added
    }

    suspend fun loadFor(info: DocumentInfo, text: String?): ReAnchorOutcome =
        loadFor(info.uri.toString(), info.sha256, text)

    /**
     * Loads displayable annotations for a document. Exact hash match wins;
     * otherwise earlier annotations on the same URI are re-anchored against
     * [text] (text highlights) or re-bound directly (geometric shapes, their
     * normalized coordinates stay valid), persisted under the new hash.
     * Unresolvable text highlights are stored as orphaned.
     */
    suspend fun loadFor(fileUri: String, fileHash: String, text: String?): ReAnchorOutcome {
        val byHash = dao.byHash(fileHash)
        if (byHash.isNotEmpty()) {
            return ReAnchorOutcome(byHash.mapNotNull { it.toDomain() }, 0)
        }

        val previous = dao.byUri(fileUri)
            .filter { it.fileHash != fileHash && !it.orphaned }
        if (previous.isEmpty()) return ReAnchorOutcome(emptyList(), 0)

        val anchored = mutableListOf<Annotation>()
        val updatedEntities = mutableListOf<AnnotationEntity>()
        var orphaned = 0

        for (entity in previous) {
            val domain = entity.toDomain() ?: continue
            if (domain.type == AnnotationType.TEXT_HIGHLIGHT) {
                val anchor = domain.anchor
                val rebound = if (anchor != null && text != null) {
                    ReAnchor.anchor(anchor, text)
                } else null
                if (rebound != null) {
                    val updated = domain.copy(
                        fileHash = fileHash,
                        anchor = rebound,
                        updatedAt = System.currentTimeMillis(),
                    )
                    anchored.add(updated)
                    updatedEntities.add(updated.toEntity(orphaned = false))
                } else {
                    orphaned++
                    updatedEntities.add(entity.copy(orphaned = true))
                }
            } else {
                val updated = domain.copy(
                    fileHash = fileHash,
                    updatedAt = System.currentTimeMillis(),
                )
                anchored.add(updated)
                updatedEntities.add(updated.toEntity(orphaned = false))
            }
        }
        dao.upsertAll(updatedEntities)
        return ReAnchorOutcome(anchored, orphaned)
    }
}

private fun Annotation.toEntity(orphaned: Boolean) = AnnotationEntity(
    id = id,
    fileHash = fileHash,
    fileUri = fileUri,
    format = format.name,
    type = type.name,
    color = color.name,
    startOffset = anchor?.startOffset,
    endOffset = anchor?.endOffset,
    quotedText = anchor?.quotedText,
    prefix = anchor?.prefix,
    suffix = anchor?.suffix,
    pageIndex = pageIndex,
    points = points.takeIf { it.isNotEmpty() }?.joinToString(","),
    orphaned = orphaned,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun AnnotationEntity.toDomain(): Annotation? {
    val annotationType = runCatching { AnnotationType.valueOf(type) }.getOrNull() ?: return null
    val annotationColor = runCatching { AnnotationColor.valueOf(color) }.getOrNull()
        ?: AnnotationColor.YELLOW
    val documentFormat = runCatching { DocumentFormat.valueOf(format) }.getOrNull()
        ?: DocumentFormat.UNKNOWN
    val anchor = if (startOffset != null && endOffset != null && quotedText != null) {
        TextAnchor(startOffset, endOffset, quotedText, prefix.orEmpty(), suffix.orEmpty())
    } else null
    return Annotation(
        id = id,
        fileHash = fileHash,
        fileUri = fileUri,
        format = documentFormat,
        type = annotationType,
        color = annotationColor,
        anchor = anchor,
        pageIndex = pageIndex,
        points = points?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: emptyList(),
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}
