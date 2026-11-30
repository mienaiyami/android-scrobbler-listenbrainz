package io.github.mienaiyami.listenbrainz

import java.io.File

/**
 * On-disk queue of listens that could not be submitted.
 * Stored under app files, not the cache directory, so the system does not purge them.
 */
class ListenCache(private val directory: File) {
    /** Writes one listen payload. [listenedAt] is only used in the file name. */
    fun save(json: String, listenedAt: Long) {
        directory.mkdirs()
        val file = File(directory, "$listenedAt-${System.nanoTime()}.json")
        file.writeText(json)
    }

    /** Payload files currently waiting. Unreadable names are still returned so the caller can report them. */
    fun files(): List<File> {
        val found = directory.listFiles() ?: return emptyList()
        return found.filter { it.isFile }.sortedBy { it.name }
    }

    fun count(): Int = files().size

    /** Removes the files that were part of a successful import. */
    fun delete(files: List<File>) {
        files.forEach { file -> file.delete() }
    }
}
