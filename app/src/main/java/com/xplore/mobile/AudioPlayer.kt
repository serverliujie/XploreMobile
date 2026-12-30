package com.xplore.mobile

import android.media.MediaPlayer

class AudioPlayer {
    private var mediaPlayer: MediaPlayer? = null
    /** 只有 onPrepared 之后才允许读取 duration/currentPosition/seek/start，否则原生层会报 error (-38, 0) */
    private var prepared = false
    var current: XEntry? = null
        private set
    var isPlaying: Boolean = false
        private set
    var streamUrl: String = ""
        private set

    /** 已准备好可以播放/暂停/拖动（未准备好时点播放按钮应重新加载） */
    val isReady: Boolean get() = prepared

    val positionMs: Int
        get() = if (prepared) try { mediaPlayer?.currentPosition ?: 0 } catch (_: Exception) { 0 } else 0
    val durationMs: Int
        get() = if (prepared) try { mediaPlayer?.duration ?: 0 } catch (_: Exception) { 0 } else 0

    fun play(entry: XEntry, url: String, onError: (String) -> Unit) {
        stop()
        current = entry
        streamUrl = url
        val mp = MediaPlayer()
        mediaPlayer = mp
        prepared = false
        try {
            mp.setDataSource(url)
            mp.setOnPreparedListener { player ->
                if (mediaPlayer !== player) return@setOnPreparedListener
                prepared = true
                isPlaying = true
                try { player.start() } catch (_: Exception) { isPlaying = false }
            }
            mp.setOnCompletionListener { player ->
                if (mediaPlayer === player) isPlaying = false
            }
            mp.setOnErrorListener { player, what, extra ->
                if (mediaPlayer === player) {
                    prepared = false
                    isPlaying = false
                    onError("播放失败 ($what/$extra)")
                }
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            prepared = false
            isPlaying = false
            onError(e.message ?: "播放失败")
        }
    }

    fun toggle() {
        val mp = mediaPlayer ?: return
        if (!prepared) return
        try {
            if (isPlaying) {
                mp.pause()
                isPlaying = false
            } else {
                mp.start()
                isPlaying = true
            }
        } catch (_: Exception) {
            isPlaying = false
        }
    }

    fun seek(percent: Int) {
        if (!prepared) return
        val mp = mediaPlayer ?: return
        try {
            val dur = mp.duration
            if (dur > 0) {
                mp.seekTo((dur.toLong() * percent / 100).toInt().coerceIn(0, dur))
            }
        } catch (_: Exception) {
        }
    }

    fun stop() {
        prepared = false
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        isPlaying = false
        current = null
        streamUrl = ""
    }
}
