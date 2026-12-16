/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.music

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Matches currently playing [MediaSession] track metadata to local audio files on device
 * when All Files Access (`MANAGE_EXTERNAL_STORAGE`) or `READ_MEDIA_AUDIO` is granted,
 * then decodes real PCM via Android [MediaExtractor] + [MediaCodec] through
 * [MusicAudioDspAnalyzer] to produce an exact time-synced timeline of BPM, beats,
 * **Bassline grooves**, **Build-up (Riser) sections**, and **Drops** — with zero microphone permission.
 */
data class LocalTrackQuery(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0L,
    val mediaUri: String? = null,
    val sourcePackage: String? = null
) {
    val cacheKey: String
        get() = "${title.orEmpty()}|${artist.orEmpty()}|$durationMs|${mediaUri.orEmpty()}"
}

data class LocalAudioMatch(
    val uri: Uri?,
    val filePath: String?,
    val displayName: String,
    val title: String?,
    val artist: String?,
    val durationMs: Long,
    val score: Int
)

data class AnalyzedAudioTimeline(
    val trackKey: String,
    val matchedFileName: String,
    val durationMs: Long,
    val globalBpm: Float?,
    val frames: List<MusicAudioDspAnalyzer.FrameAnalysis>,
    val isComplete: Boolean
) {
    fun lookup(songPosMs: Long): MusicAudioDspAnalyzer.FrameAnalysis? {
        if (frames.isEmpty()) return null
        val target = songPosMs.coerceAtLeast(0L)
        var lo = 0
        var hi = frames.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val t = frames[mid].timestampMs
            when {
                t < target -> lo = mid + 1
                t > target -> hi = mid - 1
                else -> return frames[mid]
            }
        }
        val idx = lo.coerceIn(0, frames.lastIndex)
        val prev = (idx - 1).coerceAtLeast(0)
        return if (abs(frames[prev].timestampMs - target) <= abs(frames[idx].timestampMs - target)) {
            frames[prev]
        } else {
            frames[idx]
        }
    }

    /** Looks ahead [windowMs] in the pre-decoded track to anticipate imminent drops or strong kicks. */
    fun upcomingEventWithin(songPosMs: Long, minAheadMs: Long = 70L, windowMs: Long = 220L): MusicalEventType? {
        if (frames.isEmpty()) return null
        val start = songPosMs + minAheadMs
        val end = songPosMs + windowMs
        var lo = 0
        var hi = frames.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (frames[mid].timestampMs < start) lo = mid + 1 else hi = mid - 1
        }
        var i = lo.coerceIn(0, frames.lastIndex)
        while (i < frames.size && frames[i].timestampMs <= end) {
            val f = frames[i]
            if (f.isDrop) return MusicalEventType.MUSIC_DROP
            if (f.strongBeat) return MusicalEventType.STRONG_KICK
            i++
        }
        return null
    }
}

object LocalAudioLocator {

    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "alac")

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true

    fun hasLocalAudioAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true
        if (Build.VERSION.SDK_INT >= 33) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        }
        return false
    }

    fun normalizeTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw.lowercase(Locale.ROOT).trim()
        // Strip file extension if present
        val dotIdx = s.lastIndexOf('.')
        if (dotIdx > 0 && s.substring(dotIdx + 1) in AUDIO_EXTS) {
            s = s.substring(0, dotIdx)
        }
        // Strip common YouTube / tag decorations in brackets
        s = s.replace(Regex("\\[[^\\]]*]"), " ")
            .replace(Regex("\\((official|audio|video|lyrics|hq|hd|320\\s*kbps|kbps|mp3|remix|feat\\.?[^)]*)\\)"), " ")
        return s.replace(Regex("[^a-z0-9\\u0900-\\u097F]+"), " ").trim()
    }

    fun scoreCandidate(
        query: LocalTrackQuery,
        candTitle: String?,
        candDisplayName: String?,
        candArtist: String?,
        candAlbum: String?,
        candDurationMs: Long
    ): Int {
        val qTitleNorm = normalizeTitle(query.title)
        if (qTitleNorm.isBlank()) return 0

        val cTitleNorm = normalizeTitle(candTitle)
        val cFileNorm = normalizeTitle(candDisplayName)
        var score = 0

        when {
            cTitleNorm == qTitleNorm || cFileNorm == qTitleNorm -> score += 65
            cTitleNorm.isNotBlank() && (cTitleNorm.contains(qTitleNorm) || qTitleNorm.contains(cTitleNorm)) -> score += 38
            cFileNorm.isNotBlank() && (cFileNorm.contains(qTitleNorm) || qTitleNorm.contains(cFileNorm)) -> score += 34
            else -> {
                val qTokens = qTitleNorm.split(' ').filter { it.length >= 3 }.toSet()
                val cTokens = (cTitleNorm.split(' ') + cFileNorm.split(' ')).filter { it.length >= 3 }.toSet()
                val overlap = qTokens.intersect(cTokens).size
                if (overlap == 0) return 0
                score += min(32, overlap * 16)
            }
        }

        val qArtistNorm = normalizeTitle(query.artist)
        val cArtistNorm = normalizeTitle(candArtist)
        if (qArtistNorm.isNotBlank() && cArtistNorm.isNotBlank()) {
            if (cArtistNorm == qArtistNorm || cArtistNorm.contains(qArtistNorm) || qArtistNorm.contains(cArtistNorm)) {
                score += 22
            }
        }

        val qAlbumNorm = normalizeTitle(query.album)
        val cAlbumNorm = normalizeTitle(candAlbum)
        if (qAlbumNorm.isNotBlank() && cAlbumNorm.isNotBlank() && cAlbumNorm == qAlbumNorm) {
            score += 10
        }

        if (query.durationMs > 5_000L && candDurationMs > 5_000L) {
            val diff = abs(query.durationMs - candDurationMs)
            score += when {
                diff <= 2_500L -> 35
                diff <= 6_000L -> 15
                diff >= 18_000L -> -45
                else -> 0
            }
        }
        return score
    }

    fun findMatchingLocalAudio(context: Context, query: LocalTrackQuery): LocalAudioMatch? {
        if (!hasLocalAudioAccess(context)) return null

        // 1. Direct media URI from MediaMetadata (Poweramp, Musicolet, Auxio, VLC often populate this)
        val rawUri = query.mediaUri?.trim()
        if (!rawUri.isNullOrEmpty()) {
            val parsed = runCatching { Uri.parse(rawUri) }.getOrNull()
            if (parsed != null) {
                when (parsed.scheme?.lowercase(Locale.ROOT)) {
                    "file" -> {
                        val f = parsed.path?.let { File(it) }
                        if (f != null && f.isFile && f.canRead()) {
                            return LocalAudioMatch(
                                uri = parsed,
                                filePath = f.absolutePath,
                                displayName = f.name,
                                title = query.title,
                                artist = query.artist,
                                durationMs = query.durationMs,
                                score = 120
                            )
                        }
                    }
                    "content" -> {
                        val readable = runCatching {
                            context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { true } ?: false
                        }.getOrDefault(false)
                        if (readable) {
                            val name = parsed.lastPathSegment?.substringAfterLast('/') ?: (query.title ?: "local_audio")
                            return LocalAudioMatch(
                                uri = parsed,
                                filePath = null,
                                displayName = name,
                                title = query.title,
                                artist = query.artist,
                                durationMs = query.durationMs,
                                score = 115
                            )
                        }
                    }
                    null -> {
                        val f = File(rawUri)
                        if (f.isFile && f.canRead()) {
                            return LocalAudioMatch(
                                uri = Uri.fromFile(f),
                                filePath = f.absolutePath,
                                displayName = f.name,
                                title = query.title,
                                artist = query.artist,
                                durationMs = query.durationMs,
                                score = 120
                            )
                        }
                    }
                }
            }
        }

        if (query.title.isNullOrBlank()) return null

        // 2. Query MediaStore.Audio.Media
        var best: LocalAudioMatch? = null
        runCatching {
            val cols = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DATA
            )
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                cols,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 10000",
                null,
                null
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val durCol = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val nameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val dataCol = c.getColumnIndex(MediaStore.Audio.Media.DATA)

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val title = if (titleCol >= 0) c.getString(titleCol) else null
                    val artist = if (artistCol >= 0) c.getString(artistCol) else null
                    val album = if (albumCol >= 0) c.getString(albumCol) else null
                    val dur = if (durCol >= 0) c.getLong(durCol) else 0L
                    val disp = if (nameCol >= 0) c.getString(nameCol) else null
                    val path = if (dataCol >= 0) c.getString(dataCol) else null
                    val sc = scoreCandidate(query, title, disp, artist, album, dur)
                    if (sc >= 55 && (best == null || sc > best!!.score)) {
                        val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        best = LocalAudioMatch(
                            uri = contentUri,
                            filePath = path,
                            displayName = disp ?: title ?: "track_$id",
                            title = title,
                            artist = artist,
                            durationMs = dur,
                            score = sc
                        )
                    }
                }
            }
        }
        if (best != null && best!!.score >= 75) return best

        // 3. Direct storage folder scan fallback when All Files Access is granted
        if (hasAllFilesAccess()) {
            val scanMatch = scanStorageDirectories(query)
            if (scanMatch != null && (best == null || scanMatch.score > best!!.score)) {
                best = scanMatch
            }
        }
        return best
    }

    private fun scanStorageDirectories(query: LocalTrackQuery): LocalAudioMatch? {
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: return null
        if (!extRoot.exists() || !extRoot.canRead()) return null
        val dirs = listOf(
            File(extRoot, "Music"),
            File(extRoot, "Download"),
            File(extRoot, "Downloads"),
            File(extRoot, "Audio"),
            File(extRoot, "Recordings"),
            File(extRoot, "WhatsApp/Media/WhatsApp Audio"),
            File(extRoot, "Android/media")
        ).filter { it.isDirectory && it.canRead() }

        var best: LocalAudioMatch? = null
        val queue = ArrayDeque<Pair<File, Int>>()
        dirs.forEach { queue.add(it to 0) }
        var visited = 0

        while (queue.isNotEmpty() && visited < 1500) {
            val (dir, depth) = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                visited++
                if (child.isDirectory) {
                    if (depth < 3 && !child.name.startsWith(".")) {
                        queue.add(child to (depth + 1))
                    }
                } else if (child.isFile && child.extension.lowercase(Locale.ROOT) in AUDIO_EXTS) {
                    val quickScore = scoreCandidate(query, child.nameWithoutExtension, child.name, null, null, 0L)
                    if (quickScore >= 34) {
                        // Refine score with MediaMetadataRetriever title/duration on candidate hit
                        var title = child.nameWithoutExtension
                        var artist: String? = null
                        var album: String? = null
                        var dur = 0L
                        val mmr = MediaMetadataRetriever()
                        runCatching {
                            mmr.setDataSource(child.absolutePath)
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
                            artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                            album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                            dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        }
                        runCatching { mmr.release() }
                        val sc = scoreCandidate(query, title, child.name, artist, album, dur)
                        if (sc >= 55 && (best == null || sc > best!!.score)) {
                            best = LocalAudioMatch(
                                uri = Uri.fromFile(child),
                                filePath = child.absolutePath,
                                displayName = child.name,
                                title = title,
                                artist = artist,
                                durationMs = dur,
                                score = sc
                            )
                        }
                    }
                }
            }
        }
        return best
    }
}

/**
 * Hardware-accelerated offline local track decoder using Android [MediaExtractor] + [MediaCodec].
 * Produces incremental and cached [AnalyzedAudioTimeline] snapshots with genuine FFT beats, BPM,
 * Bassline groove, Build-up (Riser), and Drop classification synced to live playback position.
 */
class LocalAudioTrackAnalyzer {

    private val cache = object : LinkedHashMap<String, AnalyzedAudioTimeline>(6, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AnalyzedAudioTimeline>?): Boolean = size > 4
    }

    fun getCached(trackKey: String): AnalyzedAudioTimeline? = synchronized(cache) { cache[trackKey] }

    suspend fun analyzeMatch(
        context: Context,
        trackKey: String,
        match: LocalAudioMatch,
        sensitivity: BeatSensitivity,
        onPartialTimeline: (AnalyzedAudioTimeline) -> Unit
    ): AnalyzedAudioTimeline? {
        getCached(trackKey)?.let {
            onPartialTimeline(it)
            return it
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            val filePath = match.filePath
            if (!filePath.isNullOrBlank() && File(filePath).canRead()) {
                extractor.setDataSource(filePath)
            } else if (match.uri != null) {
                extractor.setDataSource(context, match.uri, null)
            } else {
                return null
            }

            var audioTrackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    format = f
                    break
                }
            }
            if (audioTrackIdx < 0 || format == null) return null
            extractor.selectTrack(audioTrackIdx)

            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44_100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                (format.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(match.durationMs)
            } else match.durationMs

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var analyzer = MusicAudioDspAnalyzer(fftSize = 1024, sampleRateHz = sampleRate.coerceIn(8_000, 192_000))
            val monoRing = ShortArray(1024)
            var monoCount = 0
            var decodedPcmSamples = 0L
            var lastRecordedMs = -100L
            var lastPublishMs = -100L
            var sawEosInput = false
            var sawEosOutput = false
            val frames = ArrayList<MusicAudioDspAnalyzer.FrameAnalysis>(4096)
            val info = MediaCodec.BufferInfo()
            val maxDecodeSongMs = 20 * 60_000L

            while (!sawEosOutput) {
                currentCoroutineContext().ensureActive()

                if (!sawEosInput) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)
                        if (buf != null) {
                            val read = extractor.readSampleData(buf, 0)
                            if (read < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawEosInput = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                extractor.advance()
                                if (ptsUs / 1000L > maxDecodeSongMs) {
                                    sawEosInput = true
                                }
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        val newSr = if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRate
                        val newCh = if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
                        if (newSr != sampleRate) {
                            sampleRate = newSr
                            analyzer = MusicAudioDspAnalyzer(fftSize = 1024, sampleRateHz = sampleRate.coerceIn(8_000, 192_000))
                        }
                        channels = newCh.coerceAtLeast(1)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val ch = channels.coerceAtLeast(1)
                            var i = 0
                            while (i + ch - 1 < totalShorts) {
                                var sum = 0
                                for (cIdx in 0 until ch) {
                                    sum += shortBuf.get(i + cIdx).toInt()
                                }
                                monoRing[monoCount++] = (sum / ch).toShort()
                                decodedPcmSamples++
                                i += ch

                                if (monoCount == 1024) {
                                    val songTimeMs = ((decodedPcmSamples * 1000L) / sampleRate.coerceAtLeast(8_000))
                                    val analysis = analyzer.analyzePcm16(
                                        pcm = monoRing,
                                        length = 1024,
                                        timestampMs = songTimeMs,
                                        sensitivity = sensitivity
                                    )
                                    // Record keyframes every ~24ms or whenever a beat/drop/buildup/vocal event fires
                                    if (songTimeMs - lastRecordedMs >= 24L ||
                                        analysis.beatDetected ||
                                        analysis.isDrop ||
                                        analysis.isBuildup ||
                                        analysis.vocalPulse >= 0.55f
                                    ) {
                                        frames += analysis
                                        lastRecordedMs = songTimeMs
                                    }
                                    if (songTimeMs - lastPublishMs >= 3_000L && frames.isNotEmpty()) {
                                        lastPublishMs = songTimeMs
                                        val globalBpm = frames.lastOrNull { it.estimatedBpm != null }?.estimatedBpm
                                        onPartialTimeline(
                                            AnalyzedAudioTimeline(
                                                trackKey = trackKey,
                                                matchedFileName = match.displayName,
                                                durationMs = durationMs,
                                                globalBpm = globalBpm,
                                                frames = frames.toList(),
                                                isComplete = false
                                            )
                                        )
                                    }
                                    monoCount = 0
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawEosOutput = true
                        }
                    }
                }
            }

            if (frames.isEmpty()) return null
            val finalBpm = frames.lastOrNull { it.estimatedBpm != null }?.estimatedBpm
            val complete = AnalyzedAudioTimeline(
                trackKey = trackKey,
                matchedFileName = match.displayName,
                durationMs = durationMs.coerceAtLeast(frames.last().timestampMs),
                globalBpm = finalBpm,
                frames = frames,
                isComplete = true
            )
            synchronized(cache) { cache[trackKey] = complete }
            onPartialTimeline(complete)
            return complete
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Pure-Kotlin offline timeline builder for deterministic Robolectric testing without hardware codecs.
     */
    fun buildTimelineFromPcmFrames(
        trackKey: String,
        matchedFileName: String,
        sampleRateHz: Int,
        sensitivity: BeatSensitivity,
        chunks: List<ShortArray>
    ): AnalyzedAudioTimeline {
        val analyzer = MusicAudioDspAnalyzer(fftSize = 1024, sampleRateHz = sampleRateHz)
        val frames = ArrayList<MusicAudioDspAnalyzer.FrameAnalysis>(chunks.size)
        var samples = 0L
        for (chunk in chunks) {
            samples += chunk.size
            val timeMs = (samples * 1000L) / sampleRateHz.coerceAtLeast(8_000)
            frames += analyzer.analyzePcm16(chunk, timestampMs = timeMs, sensitivity = sensitivity)
        }
        val finalBpm = frames.lastOrNull { it.estimatedBpm != null }?.estimatedBpm
        return AnalyzedAudioTimeline(
            trackKey = trackKey,
            matchedFileName = matchedFileName,
            durationMs = frames.lastOrNull()?.timestampMs ?: 0L,
            globalBpm = finalBpm,
            frames = frames,
            isComplete = true
        )
    }
}
