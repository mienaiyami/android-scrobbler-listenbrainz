package io.github.mienaiyami.listenbrainz.listen

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ListenEngineTest {
    @Test
    fun halfOfAShortTrackOrFourMinutes() {
        assertEquals(90_000L, targetMs(facts(durationMs = 180_000)))
        assertEquals(UNKNOWN_LENGTH_TARGET_MS, targetMs(facts(durationMs = 20 * 60 * 1000)))
    }

    @Test
    fun streamAndUnknownLengthUseTheFixedTarget() {
        assertEquals(UNKNOWN_LENGTH_TARGET_MS, targetMs(facts(durationMs = 20 * 60 * 1000, stream = true)))
        assertEquals(UNKNOWN_LENGTH_TARGET_MS, targetMs(facts(durationMs = -1)))
        assertTrue(usesFixedTarget(facts(durationMs = -1)))
    }

    @Test
    fun knownLengthUnderTheMinimumIsSkipped() {
        val session = playing(facts(durationMs = 4_000))
        val choice = decision(session, elapsedMs = 0, settings())
        assertEquals(Decision.Skipped(SkipReason.TooShort), choice)
        assertNull(nextDelayMs(session, elapsedMs = 0, settings()))
    }

    @Test
    fun fileLengthFillsInWhenThePlayerOmittedIt() {
        val tagged = facts(durationMs = -1).copy(
            tags = ReadTags(attempted = true, opened = true, durationMs = 180_000),
        )
        assertEquals(90_000L, targetMs(tagged))
    }

    @Test
    fun missingNamesAndFailedTracksSkip() {
        assertEquals(
            Decision.Skipped(SkipReason.MissingArtist),
            decision(playing(facts(artist = "")), 0, settings()),
        )
        assertEquals(
            Decision.Skipped(SkipReason.MissingTitle),
            decision(playing(facts(title = " ")), 0, settings()),
        )
        assertEquals(
            Decision.Skipped(SkipReason.FailedToLoad),
            decision(playing(facts(failed = true)), 0, settings()),
        )
    }

    @Test
    fun filtersMatchSubstringsWithoutCase() {
        val session = playing(facts(artist = "The Beatles", title = "Hey Jude", genres = listOf("Rock")))
        assertEquals(
            Decision.Skipped(SkipReason.ArtistFilter),
            decision(session, 0, settings(artists = "beatles")),
        )
        assertEquals(
            Decision.Skipped(SkipReason.TitleFilter),
            decision(session, 0, settings(titles = "jude")),
        )
        assertEquals(
            Decision.Skipped(SkipReason.GenreFilter),
            decision(session, 0, settings(genres = "rock")),
        )
    }

    @Test
    fun genreFilterIsNotAppliedUntilTheFileReadFails() {
        val unread = playing(facts())
        assertEquals(Decision.Counting::class, decision(unread, 0, settings(genres = "jazz"))::class)
        assertFalse(genreFilterUnapplied(unread, settings(genres = "jazz")))
        val failedRead = playing(facts().copy(tags = ReadTags(attempted = true, opened = false)))
        assertTrue(genreFilterUnapplied(failedRead, settings(genres = "jazz")))
        assertFalse(decision(failedRead, 0, settings(genres = "jazz")) is Decision.Skipped)
    }

    @Test
    fun pauseFreezesPlayedTimeAndARepeatPlayingEventDoesNotMoveTheAnchor() {
        var session = playing(facts(durationMs = 180_000), elapsedMs = 0)
        session = ListenEngine.onPlayback(session, Playback.Playing, elapsedMs = 5_000).session!!
        assertEquals(5_000L, playedMs(session, 5_000))
        session = ListenEngine.onPlayback(session, Playback.Paused, elapsedMs = 30_000).session!!
        assertEquals(30_000L, playedMs(session, 100_000))
        session = ListenEngine.onPlayback(session, Playback.Playing, elapsedMs = 100_000).session!!
        assertEquals(90_000L, playedMs(session, 160_000))
    }

    @Test
    fun duplicateTrackEventDoesNotResetTheClock() {
        val first = playing(facts(id = 7), elapsedMs = 0, epochSec = 100)
        val again = ListenEngine.onTrack(
            previous = first,
            facts = facts(id = 7, positionMs = 0),
            fromTrackChange = true,
            currentlyPlaying = true,
            elapsedMs = 40_000,
            epochSec = 140,
            settings = settings(),
        ).session!!
        assertEquals(100L, again.listenedAtEpochSec)
        assertEquals(40_000L, playedMs(again, 40_000))
    }

    @Test
    fun restartAfterSubmitStartsANewPlay() {
        val done = playing(facts(id = 7, positionMs = 0), elapsedMs = 0).copy(submitted = true, playedMs = 90_000, running = true)
        val restarted = ListenEngine.onTrack(
            previous = done,
            facts = facts(id = 7, positionMs = 0),
            fromTrackChange = true,
            currentlyPlaying = true,
            elapsedMs = 200_000,
            epochSec = 500,
            settings = settings(),
        ).session!!
        assertEquals(500L, restarted.listenedAtEpochSec)
        assertFalse(restarted.submitted)
        val fromStatus = ListenEngine.onTrack(
            previous = done,
            facts = facts(id = 7, positionMs = 0),
            fromTrackChange = false,
            currentlyPlaying = true,
            elapsedMs = 200_000,
            epochSec = 500,
            settings = settings(),
        ).session!!
        assertTrue(fromStatus.submitted)
    }

    @Test
    fun submissionOffAtTheStartDoesNotArmThePlay() {
        val session = ListenEngine.onTrack(
            previous = null,
            facts = facts(),
            fromTrackChange = true,
            currentlyPlaying = true,
            elapsedMs = 0,
            epochSec = 1,
            settings = settings(enabled = false),
        ).session!!
        assertFalse(session.armed)
        assertNull(nextDelayMs(session, 10_000, settings(enabled = true)))
        assertEquals(Decision.Skipped(SkipReason.SubmissionOff), decision(session, 10_000, settings(enabled = true)))
    }

    @Test
    fun switchOffAtTheTargetLatchesInsteadOfSending() {
        val session = playing(facts(durationMs = 180_000))
        val step = ListenEngine.onDue(session, elapsedMs = 90_000, settings(enabled = false))
        assertTrue(step.effects.isEmpty())
        assertEquals(SkipReason.SubmissionOffAtSend, step.session!!.latched)
        val later = ListenEngine.onDue(step.session!!, elapsedMs = 120_000, settings(enabled = true))
        assertTrue(later.effects.isEmpty())
    }

    @Test
    fun playingNowThenListen() {
        val session = playing(facts(durationMs = 180_000))
        val nowPlaying = ListenEngine.onDue(session, elapsedMs = 2_000, settings())
        assertEquals(listOf(Effect.PlayingNow), nowPlaying.effects)
        val listen = ListenEngine.onDue(nowPlaying.session!!, elapsedMs = 90_000, settings())
        assertEquals(listOf(Effect.Listen), listen.effects)
        assertEquals(100L, listenFields(listen.session!!, includeListenedAt = true, includeClient = true, clientVersion = "2").listenedAtEpochSec)
    }

    @Test
    fun lateClockSendsPlayingNowAndListenTogether() {
        val session = playing(facts(durationMs = 180_000))
        val step = ListenEngine.onDue(session, elapsedMs = 90_000, settings())
        assertEquals(listOf(Effect.PlayingNow, Effect.Listen), step.effects)
    }

    @Test
    fun userSkipSendsNothing() {
        val session = ListenEngine.skipCurrent(playing(facts()), elapsedMs = 10_000).session!!
        val step = ListenEngine.onDue(session, elapsedMs = 200_000, settings())
        assertTrue(step.effects.isEmpty())
        assertEquals(Decision.Skipped(SkipReason.UserSkipped), decision(session, 200_000, settings()))
    }

    @Test
    fun clientDetailsAndMbidsFollowTheToggle() {
        val tags = ReadTags(
            attempted = true,
            opened = true,
            albumArtist = "Album Artist",
            releaseMbid = "not-a-uuid 11111111-1111-1111-1111-111111111111 trailing",
            artistMbids = listOf("22222222-2222-2222-2222-222222222222"),
            genres = listOf("Jazz", "x".repeat(80), ""),
        )
        val session = playing(facts(durationMs = 180_000).copy(tags = tags))
        val withClient = listenFields(session, includeListenedAt = false, includeClient = true, clientVersion = "2.0.0")
        assertEquals(MEDIA_PLAYER, withClient.additional.mediaPlayer)
        assertEquals(SUBMISSION_CLIENT, withClient.additional.submissionClient)
        assertEquals("11111111-1111-1111-1111-111111111111", withClient.additional.releaseMbid)
        assertEquals(listOf("22222222-2222-2222-2222-222222222222"), withClient.additional.artistMbids)
        assertEquals(2, withClient.additional.tags.size)
        assertEquals(MAX_TAG_LENGTH, withClient.additional.tags[1].length)
        val withoutClient = listenFields(session, includeListenedAt = false, includeClient = false, clientVersion = "2.0.0")
        assertNull(withoutClient.additional.mediaPlayer)
        assertNull(withoutClient.additional.submissionClient)
    }

    @Test
    fun tokenAndApiRootNormalization() {
        assertEquals("abc", normalizeToken("  Token abc  "))
        assertEquals(DEFAULT_API_ROOT, normalizeApiRoot("  "))
        assertEquals(
            "https://example.test",
            normalizeApiRoot("https://example.test/1/submit-listens/"),
        )
    }

    @Test
    fun profileUrlDropsTheApiHostLabel() {
        assertEquals(
            "https://listenbrainz.org/user/alice",
            profileUrl("https://api.listenbrainz.org", "alice"),
        )
        assertEquals(
            "https://example.test/user/alice",
            profileUrl("https://example.test/1/submit-listens", " alice "),
        )
        assertNull(profileUrl("https://listenbrainz.org", " "))
    }

    @Test
    fun blankPollIntervalUsesTheDefault() {
        assertEquals(DEFAULT_ELSEWHERE_POLL_MS, elsewherePollMs(""))
        assertEquals(DEFAULT_ELSEWHERE_POLL_MS, elsewherePollMs("0"))
        assertEquals(DEFAULT_ELSEWHERE_POLL_MS, elsewherePollMs("nope"))
        assertEquals(15_000L, elsewherePollMs(" 15 "))
    }

    @Test
    fun storageDocumentIdsStayInsideTheTree() {
        assertEquals(
            "primary:Music/a.flac",
            storagePathToDocumentId("/storage/emulated/0/Music/a.flac"),
        )
        assertEquals(
            "ABCD-1234:Music/a.flac",
            storagePathToDocumentId("/storage/ABCD-1234/Music/a.flac"),
        )
        assertNull(storagePathToDocumentId("relative/a.flac"))
        assertEquals(
            listOf("primary:Music/Artist/a.flac"),
            documentIdsForGrantedTree("Artist/a.flac", "primary:Music"),
        )
        assertEquals(
            listOf("primary:Music/Music/a.flac", "primary:Music/a.flac"),
            documentIdsForGrantedTree("Music/a.flac", "primary:Music"),
        )
        assertEquals(
            listOf("primary:Music/a.flac"),
            documentIdsForGrantedTree("/storage/emulated/0/Music/a.flac", "primary:Music"),
        )
        assertEquals(
            listOf("ABCD-1234:Music/Album/a.flac"),
            documentIdsForGrantedTree(
                "ABCD-1234/Music/Album/a.flac",
                "ABCD-1234:Music",
            ),
        )
        assertTrue(documentIdsForGrantedTree("../secret", "primary:Music").isEmpty())
        assertTrue(documentIsUnderTree("primary:Music/a.flac", "primary:Music"))
        assertTrue(documentIsUnderTree("primary:Music/a.flac", "primary:"))
        assertFalse(documentIsUnderTree("primary:MusicVideo/a.flac", "primary:Music"))
    }

    @Test
    fun otherDeviceIgnoresThisClientAndShowsADifferentOne() {
        val other = RemotePlay("Someone", "Song", "foo_listenbrainz2", "foobar2000")
        assertEquals(other, otherDevicePlay(other, "Artist", "Title"))
        val ours = other.copy(submissionClient = SUBMISSION_CLIENT)
        assertNull(otherDevicePlay(ours, "Someone", "Song"))
        val unnamedSame = RemotePlay("Artist", "Title", "", "Poweramp")
        assertNull(otherDevicePlay(unnamedSame, "Artist", "Title"))
        val unnamedOther = RemotePlay("Other", "Track", "", "")
        assertEquals(unnamedOther, otherDevicePlay(unnamedOther, "Artist", "Title"))
    }

    @Test
    fun parseSkipListDropsBlanks() {
        assertEquals(listOf("a", "b"), parseSkipList(" a, ,b, "))
    }

    private fun playing(facts: TrackFacts, elapsedMs: Long = 0, epochSec: Long = 100): PlaySession {
        return ListenEngine.onTrack(
            previous = null,
            facts = facts,
            fromTrackChange = true,
            currentlyPlaying = true,
            elapsedMs = elapsedMs,
            epochSec = epochSec,
            settings = settings(),
        ).session!!
    }

    @Test
    fun audioExtensionIsTheFilenameSuffix() {
        assertEquals(".flac", audioExtension("Album/track.flac"))
        assertEquals(".mp3", audioExtension("track.MP3"))
        assertEquals("", audioExtension("track"))
        assertEquals("", audioExtension(".gitignore"))
    }

    @Test
    fun missingFileRecordsWhyTheReadFailed() {
        val read = readTagsFromFile(File("missing-not-a-real-file.wav"))
        assertTrue(read.attempted)
        assertFalse(read.opened)
        assertTrue(read.failure.isNotBlank())
    }

    @Test
    fun fileTagsKeepTheRecordingId() {
        val recordingId = "12345678-1234-1234-1234-123456789abc"
        val file = File.createTempFile("tagged", ".wav")
        try {
            writeSilentWav(file)
            val audio = AudioFileIO.read(file)
            val tag = audio.tagOrCreateAndSetDefault
            tag.setField(FieldKey.MUSICBRAINZ_TRACK_ID, "prefix $recordingId extra")
            audio.tag = tag
            audio.commit()
            val read = readTagsFromFile(file)
            assertTrue(read.opened)
            assertEquals(recordingId, read.recordingMbid)
        } finally {
            file.delete()
        }
    }

    private fun writeSilentWav(file: File) {
        val samples = 800
        val dataSize = samples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(8000)
        header.putInt(16000)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        file.outputStream().use { output ->
            output.write(header.array())
            output.write(ByteArray(dataSize))
        }
    }

    private fun facts(
        id: Long = 1,
        title: String = "Title",
        artist: String = "Artist",
        durationMs: Long = 180_000,
        positionMs: Long = -1,
        stream: Boolean = false,
        failed: Boolean = false,
        genres: List<String> = emptyList(),
    ): TrackFacts {
        return TrackFacts(
            trackId = id,
            title = title,
            artist = artist,
            album = "Album",
            playerDurationMs = durationMs,
            positionMs = positionMs,
            stream = stream,
            failed = failed,
            path = "/storage/emulated/0/Music/a.flac",
            tags = if (genres.isEmpty()) {
                ReadTags()
            } else {
                ReadTags(attempted = true, opened = true, genres = genres)
            },
        )
    }

    private fun settings(
        enabled: Boolean = true,
        artists: String = "",
        titles: String = "",
        genres: String = "",
    ): RuleSettings {
        return RuleSettings(
            submissionEnabled = enabled,
            artistSkips = parseSkipList(artists),
            titleSkips = parseSkipList(titles),
            genreSkips = parseSkipList(genres),
        )
    }
}
