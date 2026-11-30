package io.github.mienaiyami.listenbrainz

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.util.Log
import io.github.mienaiyami.listenbrainz.listen.ReadTags
import io.github.mienaiyami.listenbrainz.listen.audioExtension
import io.github.mienaiyami.listenbrainz.listen.documentIdsForGrantedTree
import io.github.mienaiyami.listenbrainz.listen.readTagsFromFile
import java.io.File
import java.io.FileInputStream

/**
 * Reads tags that are already in a music file.
 * Opens files for read only and never commits a tag change.
 * When the file is not opened, [ReadTags.failure] lists the granted folders, the document ids tried, and the error.
 */
class TagReader(private val context: Context) {
    /**
     * Reads [path]. A blank or unreadable path still counts as attempted so the genre filter can say it was not applied.
     * A direct file is preferred. Otherwise each granted folder is tried, including a path that is relative to that folder.
     */
    fun read(path: String): ReadTags {
        val notes = mutableListOf<String>()
        val normalized = path.trim().removePrefix("file://")
        if (normalized.isBlank()) {
            return unread(listOf("path was blank"))
        }
        val extension = audioExtension(normalized)
        if (normalized.startsWith("content:")) {
            val read = readUri(Uri.parse(normalized), notes, extension)
            return finish(read, notes)
        }
        val direct = File(normalized)
        notes.add("direct file: exists=${direct.isFile} readable=${direct.canRead()}")
        if (direct.isFile && direct.canRead()) {
            val read = readTagsFromFile(direct)
            if (read.opened) {
                return read
            }
            notes.add("direct read: ${read.failure.ifBlank { "not opened" }}")
        }
        val grants = grants(notes)
        if (grants.isEmpty() && notes.none { it.startsWith("tree ") }) {
            notes.add("granted folders: none")
        }
        var tried = 0
        for ((treeId, permissionUri) in grants) {
            val ids = documentIdsForGrantedTree(normalized, treeId)
            notes.add("tree $treeId ids=${ids.joinToString(" | ").ifBlank { "none" }}")
            for (documentId in ids) {
                tried += 1
                val uri = DocumentsContract.buildDocumentUriUsingTree(permissionUri, documentId)
                val read = readUri(uri, notes, extension)
                if (read.opened) {
                    return read
                }
            }
        }
        if (tried == 0 && grants.isNotEmpty()) {
            notes.add("no document id was inside a granted folder")
        }
        return finish(ReadTags(attempted = true, opened = false), notes)
    }

    /** Keeps a successful read. A failed one is replaced with the notes collected for the clipboard. */
    private fun finish(read: ReadTags, notes: List<String>): ReadTags {
        if (read.opened) {
            return read
        }
        val result = unread(notes)
        Log.w(TAG, result.failure)
        return result
    }

    private fun grants(notes: MutableList<String>): List<Pair<String, Uri>> {
        val found = mutableListOf<Pair<String, Uri>>()
        for (permission in context.contentResolver.persistedUriPermissions) {
            if (!permission.isReadPermission) {
                notes.add("grant without read: ${permission.uri}")
                continue
            }
            val treeId = try {
                DocumentsContract.getTreeDocumentId(permission.uri)
            } catch (error: Exception) {
                notes.add("grant ${permission.uri} has no document id: ${errorText(error)}")
                continue
            }
            found.add(treeId to permission.uri)
        }
        return found
    }

    /**
     * Copies the descriptor before the tag library sees it.
     * The descriptor often has no filesystem path the library can seek, and the music file itself must stay untouched.
     */
    private fun readUri(uri: Uri, notes: MutableList<String>, extension: String): ReadTags {
        val descriptor = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (error: Exception) {
            notes.add("open $uri: ${errorText(error)}")
            Log.w(TAG, "Could not open a read descriptor", error)
            return unread(notes)
        } ?: run {
            notes.add("open $uri: no descriptor")
            return unread(notes)
        }
        return try {
            val read = readDescriptor(descriptor, notes, extension)
            if (!read.opened && read.failure.isNotBlank()) {
                notes.add(read.failure)
            }
            read
        } finally {
            descriptor.close()
        }
    }

    private fun readDescriptor(
        descriptor: ParcelFileDescriptor,
        notes: MutableList<String>,
        extension: String,
    ): ReadTags {
        // the tag library picks a reader from the suffix, so the copy cannot be extensionless
        val temp = File(context.cacheDir, "tag-read-${descriptor.fd}$extension")
        return try {
            FileInputStream(descriptor.fileDescriptor).use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            notes.add("copied ${temp.length()} bytes")
            val read = readTagsFromFile(temp)
            if (read.opened) read else read.copy(failure = read.failure.ifBlank { "tag library did not open the copy" })
        } catch (error: Exception) {
            Log.w(TAG, "Could not read a granted file", error)
            ReadTags(attempted = true, opened = false, failure = "copy: ${errorText(error)}")
        } finally {
            temp.delete()
        }
    }

    private fun unread(notes: List<String>): ReadTags {
        return ReadTags(attempted = true, opened = false, failure = notes.joinToString("\n").take(MAX_FAILURE))
    }

    private fun errorText(error: Exception): String {
        val message = error.message?.trim().orEmpty()
        val name = error.javaClass.simpleName.ifBlank { "Exception" }
        return if (message.isEmpty()) name else "$name: $message"
    }

    private companion object {
        const val TAG = "TagReader"
        const val MAX_FAILURE = 1200
    }
}
