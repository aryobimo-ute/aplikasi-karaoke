package com.karaoketv.app.data.remote

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LyricDisplayMode(val apiValue: String, val label: String) {
    SWEEP("sweep", "Sweep"),
    SYNC("sync", "Sync"),
    FULL_SCROLL("full_scroll", "Full Scroll");

    companion object {
        fun fromApiValue(value: String?): LyricDisplayMode =
            entries.firstOrNull { it.apiValue.equals(value, ignoreCase = true) } ?: SWEEP
    }
}

data class ServerAddress(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT
) {
    val baseUrl: String get() = "http://$host:$port/"
    val wsUrl: String get() = "ws://$host:$port/ws?client_type=tv"

    companion object {
        const val DEFAULT_HOST = "192.168.1.10"
        const val DEFAULT_PORT = 8000
    }
}

class ServerConfigManager(context: Context) {
    private val prefs = context.getSharedPreferences("karaoke_server_prefs", Context.MODE_PRIVATE)

    private val _address = MutableStateFlow(loadSavedAddress())
    val address: StateFlow<ServerAddress> = _address.asStateFlow()

    private val _lyricMode = MutableStateFlow(loadSavedLyricMode())
    val lyricMode: StateFlow<LyricDisplayMode> = _lyricMode.asStateFlow()

    private val _vocalGuideVolume = MutableStateFlow(loadSavedVocalGuideVolume())
    val vocalGuideVolume: StateFlow<Float> = _vocalGuideVolume.asStateFlow()

    private fun loadSavedAddress(): ServerAddress {
        val host = prefs.getString(KEY_HOST, ServerAddress.DEFAULT_HOST) ?: ServerAddress.DEFAULT_HOST
        val port = prefs.getInt(KEY_PORT, ServerAddress.DEFAULT_PORT)
        return ServerAddress(host = host, port = port)
    }

    private fun loadSavedLyricMode(): LyricDisplayMode {
        return LyricDisplayMode.fromApiValue(
            prefs.getString(KEY_LYRIC_MODE, LyricDisplayMode.SWEEP.apiValue)
        )
    }

    private fun loadSavedVocalGuideVolume(): Float {
        return prefs.getFloat(KEY_VOCAL_GUIDE_VOLUME, 0f).coerceIn(0f, 1f)
    }

    fun updateAddress(host: String, port: Int) {
        val cleanHost = host.trim().ifEmpty { ServerAddress.DEFAULT_HOST }
        val validPort = port.coerceIn(1, 65535)
        prefs.edit()
            .putString(KEY_HOST, cleanHost)
            .putInt(KEY_PORT, validPort)
            .apply()
        _address.value = ServerAddress(host = cleanHost, port = validPort)
    }

    fun updateLyricMode(mode: LyricDisplayMode) {
        if (_lyricMode.value == mode) return
        prefs.edit()
            .putString(KEY_LYRIC_MODE, mode.apiValue)
            .apply()
        _lyricMode.value = mode
    }

    fun updateVocalGuideVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        if (_vocalGuideVolume.value == clamped) return
        prefs.edit()
            .putFloat(KEY_VOCAL_GUIDE_VOLUME, clamped)
            .apply()
        _vocalGuideVolume.value = clamped
    }

    companion object {
        private const val KEY_HOST = "server_host"
        private const val KEY_PORT = "server_port"
        private const val KEY_LYRIC_MODE = "lyric_display_mode"
        private const val KEY_VOCAL_GUIDE_VOLUME = "vocal_guide_volume"
    }
}
