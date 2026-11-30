package io.github.mienaiyami.listenbrainz.listen

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import java.io.File

/**
 * Reads tags from a file the tag library can seek.
 * Does not write the file. A file that cannot be parsed still counts as attempted and not opened, and [ReadTags.failure] names the error.
 */
fun readTagsFromFile(file: File): ReadTags {
    return try {
        val audio = AudioFileIO.read(file)
        val seconds = audio.audioHeader?.trackLength ?: 0
        tagsOf(audio.tag, seconds)
    } catch (error: Exception) {
        ReadTags(attempted = true, opened = false, failure = errorText(error))
    }
}

/** Class and message, short enough to paste from the debug screen. */
private fun errorText(error: Exception): String {
    val message = error.message?.trim().orEmpty()
    val name = error.javaClass.simpleName.ifBlank { "Exception" }
    return if (message.isEmpty()) name else "$name: $message"
}

private fun tagsOf(tag: Tag?, seconds: Int): ReadTags {
    return ReadTags(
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
        releaseMbid = firstUuid(first(tag, FieldKey.MUSICBRAINZ_RELEASEID)),
        releaseGroupMbid = firstUuid(first(tag, FieldKey.MUSICBRAINZ_RELEASE_GROUP_ID)),
        recordingMbid = firstUuid(first(tag, FieldKey.MUSICBRAINZ_TRACK_ID)),
        trackMbid = firstUuid(first(tag, FieldKey.MUSICBRAINZ_RELEASE_TRACK_ID)),
        artistMbids = all(tag, FieldKey.MUSICBRAINZ_ARTISTID).map { firstUuid(it) }.filter { it.isNotEmpty() },
        workMbids = all(tag, FieldKey.MUSICBRAINZ_WORK_ID).map { firstUuid(it) }.filter { it.isNotEmpty() },
    )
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
