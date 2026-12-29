package ch.weissheimer.poly.data

import android.content.Context

/**
 * Remembers which file contents had their embedded markings taken over into
 * the database. Without it, a marking deleted in the app would come back from
 * the file the next time it is opened.
 */
interface EmbeddedImportLog {
    fun contains(fileHash: String): Boolean
    fun add(fileHash: String)

    class InMemory : EmbeddedImportLog {
        private val hashes = mutableSetOf<String>()
        override fun contains(fileHash: String) = fileHash in hashes
        override fun add(fileHash: String) {
            hashes += fileHash
        }
    }

    class Persistent(context: Context) : EmbeddedImportLog {
        private val preferences =
            context.getSharedPreferences("embedded_markings", Context.MODE_PRIVATE)

        override fun contains(fileHash: String) = preferences.getBoolean(fileHash, false)
        override fun add(fileHash: String) = preferences.edit().putBoolean(fileHash, true).apply()
    }
}
