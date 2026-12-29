package ch.weissheimer.poly

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.room.Room
import ch.weissheimer.poly.data.AnnotationRepository
import ch.weissheimer.poly.data.EmbeddedImportLog
import ch.weissheimer.poly.data.FileRepository
import ch.weissheimer.poly.data.RecentsRepository
import ch.weissheimer.poly.data.ThumbnailStore
import ch.weissheimer.poly.data.db.PolyDatabase
import ch.weissheimer.poly.viewer.pdf.PdfPageStore
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder

class PolyApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        trimCaches()
    }

    /** Drops cached document copies, conversions and thumbnails older than 7 days. */
    private fun trimCaches() {
        // Before any document can be opened: plain-text copies of protected PDFs
        // that an earlier version or a crash left behind.
        java.io.File(cacheDir, "pdf")
            .listFiles { file -> file.name.endsWith(PdfPageStore.DECRYPTED_SUFFIX) }
            ?.forEach { it.delete() }
        Thread {
            val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
            listOf("pdf", "docs", "html", "thumbs", "share").forEach { name ->
                java.io.File(cacheDir, name).listFiles()?.forEach { file ->
                    if (file.lastModified() < cutoff) file.delete()
                }
            }
        }.start()
    }

    /** Coil image loader with animated GIF support. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
}

/**
 * Version 1 had no annotations yet, only the recents list; it may be rebuilt.
 * Every later version holds the user's markings: a schema change needs a
 * Migration, and without one the app must fail in testing instead of wiping them.
 */
internal fun buildDatabase(context: Context, name: String): PolyDatabase =
    Room.databaseBuilder(context, PolyDatabase::class.java, name)
        .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1)
        .build()

/** Manual DI: one lazily created instance per app-scoped dependency. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: PolyDatabase by lazy {
        buildDatabase(appContext, "poly.db")
    }

    val fileRepository: FileRepository by lazy { FileRepository(appContext) }

    val recentsRepository: RecentsRepository by lazy { RecentsRepository(database.recentFileDao()) }

    val annotationRepository: AnnotationRepository by lazy {
        AnnotationRepository(database.annotationDao(), EmbeddedImportLog.Persistent(appContext))
    }

    val thumbnailStore: ThumbnailStore by lazy { ThumbnailStore(appContext) }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as PolyApp).container
