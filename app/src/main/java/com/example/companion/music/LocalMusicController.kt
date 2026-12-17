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
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.data.PetPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LocalMusicTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val contentUri: Uri,
    val filePath: String?
)

data class LocalMusicState(
    val tracks: List<LocalMusicTrack> = emptyList(),
    val currentTrack: LocalMusicTrack? = null,
    val isPlaying: Boolean = false,
    val hasPermission: Boolean = true,
    val loading: Boolean = false
)

/**
 * Built-in local storage music scanner & instant player.
 * Queries MediaStore audio files and plays them directly while syncing beat choreography.
 */
internal class LocalMusicController(
    context: Context,
    private val danceEngine: DanceChoreographyEngine
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(LocalMusicState())
    val state: StateFlow<LocalMusicState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var syncJob: Job? = null

    fun hasAudioReadPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                return true
            }
            if (Environment.isExternalStorageManager()) return true
            return false
        }
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    fun refreshTracks() {
        val permitted = hasAudioReadPermission()
        if (!permitted) {
            _state.value = _state.value.copy(hasPermission = false, loading = false, tracks = emptyList())
            return
        }
        _state.value = _state.value.copy(hasPermission = true, loading = true)
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { queryLocalTracks() }
            _state.value = _state.value.copy(tracks = loaded, loading = false, hasPermission = true)
        }
    }

    fun playTrack(track: LocalMusicTrack) {
        releasePlayer()
        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setOnCompletionListener {
                playNext()
            }
            setOnErrorListener { _, _, _ ->
                stop()
                true
            }
        }
        val prepared = runCatching {
            mp.setDataSource(appContext, track.contentUri)
            mp.prepare()
            mp.start()
            true
        }.getOrDefault(false)

        if (!prepared) {
            runCatching { mp.release() }
            return
        }

        player = mp
        _state.value = _state.value.copy(currentTrack = track, isPlaying = true)
        pushDancePlayback(track, playing = true, posMs = 0L)
        startSyncLoop(track)
    }

    fun togglePlayPause() {
        val mp = player ?: return
        val track = _state.value.currentTrack ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                _state.value = _state.value.copy(isPlaying = false)
                pushDancePlayback(track, playing = false, posMs = mp.currentPosition.toLong())
            } else {
                mp.start()
                _state.value = _state.value.copy(isPlaying = true)
                pushDancePlayback(track, playing = true, posMs = mp.currentPosition.toLong())
            }
        }
    }

    fun playNext() {
        val tracks = _state.value.tracks
        if (tracks.isEmpty()) return
        val cur = _state.value.currentTrack
        val idx = if (cur == null) 0 else (tracks.indexOfFirst { it.id == cur.id } + 1) % tracks.size
        playTrack(tracks[idx])
    }

    fun stop() {
        releasePlayer()
        _state.value = _state.value.copy(isPlaying = false, currentTrack = null)
        danceEngine.onPlaybackStateUpdated(
            isPlaying = false,
            speed = 1f,
            positionMs = 0L,
            track = null,
            sourcePkg = appContext.packageName,
            usingMediaSession = true
        )
    }

    private fun releasePlayer() {
        syncJob?.cancel()
        syncJob = null
        player?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        player = null
    }

    private fun startSyncLoop(track: LocalMusicTrack) {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive) {
                val mp = player ?: break
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                if (playing) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                    pushDancePlayback(track, playing = true, posMs = pos)
                }
                delay(1_200L)
            }
        }
    }

    private fun pushDancePlayback(track: LocalMusicTrack, playing: Boolean, posMs: Long) {
        if (!PetPreferences.settings.value.companion.mediaDanceEnabled) return
        val query = LocalTrackQuery(
            title = track.title,
            artist = track.artist.takeIf { it.isNotBlank() },
            album = null,
            durationMs = track.durationMs,
            mediaUri = track.filePath ?: track.contentUri.toString(),
            sourcePackage = appContext.packageName
        )
        danceEngine.onPlaybackStateUpdated(
            isPlaying = playing,
            speed = 1f,
            positionMs = posMs,
            track = "${track.title} — ${track.artist}",
            sourcePkg = appContext.packageName,
            usingMediaSession = true,
            trackQuery = query,
            positionElapsedRealtimeMs = SystemClock.elapsedRealtime()
        )
    }

    @Suppress("DEPRECATION")
    private fun queryLocalTracks(): List<LocalMusicTrack> {
        val list = ArrayList<LocalMusicTrack>(64)
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 15000"
        runCatching {
            appContext.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                while (c.moveToNext() && list.size < 400) {
                    val id = c.getLong(idCol)
                    val title = c.getString(titleCol)?.trim().orEmpty().ifEmpty { "Track $id" }
                    val rawArtist = c.getString(artistCol)?.trim().orEmpty()
                    val artist = if (rawArtist.isEmpty() || rawArtist == "<unknown>") "Local Audio" else rawArtist
                    val dur = c.getLong(durCol).coerceAtLeast(0L)
                    val path = if (dataCol >= 0) c.getString(dataCol) else null
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    list.add(LocalMusicTrack(id, title, artist, dur, uri, path))
                }
            }
        }
        return list
    }
}
