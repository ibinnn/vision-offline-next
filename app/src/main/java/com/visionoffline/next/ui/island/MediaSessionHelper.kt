package com.visionoffline.next.ui.island

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Real-time MediaSession metadata & transport wrapper using official Android
 * [MediaController.Callback] APIs. Zero polling while idle or paused, and
 * never fabricates metadata.
 */
internal data class LiveMediaState(
    val title: String?,
    val artist: String?,
    val albumArt: Bitmap?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val positionUpdateElapsedMs: Long,
    val playbackSpeed: Float,
    val canSkipPrev: Boolean,
    val canSkipNext: Boolean,
    val canSeek: Boolean
) {
    /** Interpolates live playback position using monotonic elapsedRealtime(). */
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!isPlaying || positionUpdateElapsedMs <= 0L) {
            return positionMs.coerceIn(0L, if (durationMs > 0L) durationMs else Long.MAX_VALUE)
        }
        val elapsed = (nowElapsedMs - positionUpdateElapsedMs).coerceAtLeast(0L)
        val estimated = positionMs + (elapsed * playbackSpeed.coerceAtLeast(0f)).toLong()
        return if (durationMs > 0L) estimated.coerceIn(0L, durationMs) else estimated.coerceAtLeast(0L)
    }
}

internal class MediaSessionHelper(
    private val context: Context,
    private val onStateChanged: (LiveMediaState) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var attachedToken: MediaSession.Token? = null

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            emitCurrent()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            emitCurrent()
        }

        override fun onSessionDestroyed() {
            detach()
        }
    }

    fun attach(token: MediaSession.Token?) {
        if (token == null) {
            detach()
            return
        }
        if (attachedToken == token && controller != null) {
            emitCurrent()
            return
        }
        detach()
        val created = runCatching { MediaController(context, token) }.getOrNull() ?: return
        controller = created
        attachedToken = token
        runCatching { created.registerCallback(callback, handler) }
        emitCurrent()
    }

    fun detach() {
        controller?.let { ctrl ->
            runCatching { ctrl.unregisterCallback(callback) }
        }
        controller = null
        attachedToken = null
    }

    fun snapshot(): LiveMediaState? {
        val ctrl = controller ?: return null
        val metadata = runCatching { ctrl.metadata }.getOrNull()
        val playback = runCatching { ctrl.playbackState }.getOrNull()
        val state = playback?.state ?: PlaybackState.STATE_NONE
        val isPlaying = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
        val actions = playback?.actions ?: 0L

        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
        val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val scaledArt = rawArt?.let(::scaleArtSafely)
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L

        return LiveMediaState(
            title = title,
            artist = artist,
            albumArt = scaledArt,
            isPlaying = isPlaying,
            positionMs = playback?.position?.coerceAtLeast(0L) ?: 0L,
            durationMs = duration,
            positionUpdateElapsedMs = playback?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            playbackSpeed = if ((playback?.playbackSpeed ?: 0f) > 0f) playback!!.playbackSpeed else 1f,
            canSkipPrev = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            canSkipNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
            canSeek = (actions and PlaybackState.ACTION_SEEK_TO) != 0L
        )
    }

    fun togglePlayPause(): Boolean {
        val ctrl = controller ?: return false
        val state = runCatching { ctrl.playbackState?.state }.getOrNull()
        val controls = ctrl.transportControls
        return runCatching {
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                controls.pause()
            } else {
                controls.play()
            }
            true
        }.getOrDefault(false)
    }

    fun skipToPrevious(): Boolean {
        val ctrl = controller ?: return false
        return runCatching {
            ctrl.transportControls.skipToPrevious()
            true
        }.getOrDefault(false)
    }

    fun skipToNext(): Boolean {
        val ctrl = controller ?: return false
        return runCatching {
            ctrl.transportControls.skipToNext()
            true
        }.getOrDefault(false)
    }

    fun seekTo(positionMs: Long): Boolean {
        val ctrl = controller ?: return false
        return runCatching {
            ctrl.transportControls.seekTo(positionMs.coerceAtLeast(0L))
            true
        }.getOrDefault(false)
    }

    private fun emitCurrent() {
        val snap = snapshot() ?: return
        onStateChanged(snap)
    }

    private fun scaleArtSafely(bitmap: Bitmap): Bitmap {
        val maxPx = 192
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxPx && h <= maxPx) return bitmap
        val ratio = maxPx.toFloat() / maxOf(w, h).toFloat()
        return runCatching {
            Bitmap.createScaledBitmap(
                bitmap,
                (w * ratio).toInt().coerceAtLeast(1),
                (h * ratio).toInt().coerceAtLeast(1),
                true
            )
        }.getOrDefault(bitmap)
    }
}
