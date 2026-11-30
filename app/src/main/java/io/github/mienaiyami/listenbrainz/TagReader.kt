package io.github.mienaiyami.listenbrainz

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import io.github.mienaiyami.listenbrainz.listen.ReadTags
import io.github.mienaiyami.listenbrainz.listen.documentIsUnderTree
import io.github.mienaiyami.listenbrainz.listen.storagePathToDocumentId
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import java.io.File

/**
 * Reads tags that are already in a music file.
 * Opens files for read only and never commits a tag change.
 */
class TagReader(private val context: Context) {
    /**
     * Reads [path]. A blank or unreadable path still counts as attempted so the genre filter can say it was not applied.
     */
    fun read(path: String): ReadTags {
        if (path.isBlank()) {
            return ReadTags(attempted = true, opened = false)
        }
        if (path.startsWith("content:")) {
            return readUri(Uri.parse(path))
        }
        val direct = File(path)
        if (direct.isFile && direct.canRead()) {
            return readFile(direct)
        }
        val documentId = storagePathToDocumentId(path) ?: return ReadTags(attempted = true, opened = false)
        val uri = findGrantedUri(documentId) ?: return ReadTags(attempted = true, opened = false)
        return readUri(uri)
    }

    private fun findGrantedUri(documentId: String): Uri? {
        val resolver = context.contentResolver
        for (permission in resolver.persistedUriPermissions) {
            if (!permission.isReadPermission) {
                continue
            }
            val treeId = try {
                DocumentsContract.getTreeDocumentId(permission.uri)
            } catch (error: Exception) {
                Log.w(TAG, "Granted folder has no document id", error)
                continue
            }
            if (!documentIsUnderTree(documentId, treeId)) {
                continue
            }
            return DocumentsContract.buildDocumentUriUsingTree(permission.uri, documentId)
        }
        return null
    }

    private fun readUri(uri: Uri): ReadTags {
        val resolver = context.contentResolver
        val descriptor = try {
            resolver.openFileDescriptor(uri, "r")
        } catch (error: Exception) {
            Log.w(TAG, "Could not open a read descriptor", error)
            return ReadTags(attempted = true, opened = false)
        } ?: return ReadTags(attempted = true, opened = false)
        return try {
            val linked = File("/proc/self/fd/${descriptor.fd}").canonicalFile
            // the link can point at a pipe the library cannot seek, so only use a real file
            if (linked.isFile && linked.canRead() && !linked.path.startsWith("/proc")) {
                readFile(linked)
            } else {
                ReadTags(attempted = true, opened = false)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not resolve a granted file", error)
            ReadTags(attempted = true, opened = false)
        } finally {
            descriptor.close()
        }
    }

    private fun readFile(file: File): ReadTags {
        return try {
            val audio = AudioFileIO.read(file)
            val tag = audio.tag
            val seconds = audio.audioHeader?.trackLength ?: 0
            ReadTags(
                attempted = true,
                opened = true,
                artist = first(tag, FieldKey.ARTIST),
                title = first(tag, FieldKey.TITLE),
                album = first(tag, FieldKey.ALBUM),
                albumArtist = first(tag, FieldKey.ALBUM_ARTIST),
                genres = genres(tag),
                durationMs = if (seconds > 0) seconds * 1000L else -1,
                date = first(tag, FieldKey.YEAR),
                trackNumber = first(tag, FieldKey.TRACK),
                totalTracks = first(tag, FieldKey.TRACK_TOTAL),
                discNumber = first(tag, FieldKey.DISC_NO),
                totalDiscs = first(tag, FieldKey.DISC_TOTAL),
                isrc = first(tag, FieldKey.ISRC),
                releaseMbid = first(tag, FieldKey.MUSICBRAINZ_RELEASEID),
                releaseGroupMbid = first(tag, FieldKey.MUSICBRAINZ_RELEASE_GROUP_ID),
                recordingMbid = first(tag, FieldKey.MUSICBRAINZ_TRACK_ID),
                trackMbid = first(tag, FieldKey.MUSICBRAINZ_RELEASE_TRACK_ID),
                artistMbids = all(tag, FieldKey.MUSICBRAINZ_ARTISTID),
                workMbids = all(tag, FieldKey.MUSICBRAINZ_WORK_ID),
            )
        } catch (error: Exception) {
            Log.w(TAG, "Tag read failed", error)
            ReadTags(attempted = true, opened = false)
        }
    }

    /** First value only. Multi-value artist credits are not joined. */
    private fun first(tag: Tag?, key: FieldKey): String {
        if (tag == null) {
            return ""
        }
        return try {
            tag.getFirst(key)?.trim().orEmpty()
        } catch (error: Exception) {
            ""
        }
    }

    private fun all(tag: Tag?, key: FieldKey): List<String> {
        if (tag == null) {
            return emptyList()
        }
        return try {
            tag.getAll(key).map { it.trim() }.filter { it.isNotEmpty() }
        } catch (error: Exception) {
            emptyList()
        }
    }

    /** Splits a single stored genre string on semicolons, which some taggers use for several genres. */
    private fun genres(tag: Tag?): List<String> {
        return all(tag, FieldKey.GENRE).flatMap { value -> value.split(';') }.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private companion object {
        const val TAG = "TagReader"
    }
}
