package com.karaoketv.app.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.karaoketv.app.AppContainer
import com.karaoketv.app.data.model.CachedSongItem
import com.karaoketv.app.data.model.LyricLine
import com.karaoketv.app.data.model.PlaybackState
import com.karaoketv.app.data.model.QueueAddRequest
import com.karaoketv.app.data.model.QueueItem
import com.karaoketv.app.data.model.SearchResultItem
import com.karaoketv.app.data.model.SongStatusResponse
import com.karaoketv.app.data.remote.LyricDisplayMode
import com.karaoketv.app.data.remote.ServerAddress
import com.karaoketv.app.data.remote.WsEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class TvScreen {
    HOME,
    NOW_PLAYING
}

data class TvUiState(
    val activeScreen: TvScreen = TvScreen.HOME,
    val serverAddress: ServerAddress = ServerAddress(),
    val isServerConnected: Boolean = false,
    val serverBanner: String = "Menghubungkan ke server...",
    val currentSong: QueueItem? = null,
    val queue: List<QueueItem> = emptyList(),
    val cachedSongs: List<CachedSongItem> = emptyList(),
    val searchResults: List<SearchResultItem> = emptyList(),
    val isSearching: Boolean = false,
    val searchError: String? = null,
    val lyrics: List<LyricLine> = emptyList(),
    val lyricsSource: String = "none",
    val lyricMode: LyricDisplayMode = LyricDisplayMode.SWEEP,
    val durationMs: Long = 0L,
    val lyricOffsetMs: Long = 0L,
    val playback: PlaybackState = PlaybackState(),
    val aiJobs: Map<String, SongStatusResponse> = emptyMap(),
    val statusMessage: String? = null
)

class MainViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val repo = container.repository
    private val wsClient = container.webSocketClient
    private val configManager = container.serverConfigManager
    private val player = container.audioPlayer

    private val _uiState = MutableStateFlow(
        TvUiState(
            serverAddress = configManager.address.value,
            lyricMode = configManager.lyricMode.value
        )
    )
    val uiState: StateFlow<TvUiState> = _uiState.asStateFlow()

    // Kept separate from TvUiState so 100ms ticks don't recompose heavy background blur
    private val _positionMs = MutableStateFlow(0L)
    val positionMsFlow: StateFlow<Long> = _positionMs.asStateFlow()

    private var activePlayingItemId: String? = null
    private var lastEndedItemId: String? = null
    private var lastPlaybackControlAtMs: Long = 0L
    private var lastLocalCommand: Triple<String, Float?, Long>? = null

    init {
        player.setVocalGuideVolume(configManager.vocalGuideVolume.value)
        player.setOnTrackEndedListener {
            val endedItem = _uiState.value.currentSong ?: return@setOnTrackEndedListener
            if (lastEndedItemId == endedItem.itemId) return@setOnTrackEndedListener
            lastEndedItemId = endedItem.itemId
            viewModelScope.launch {
                val res = repo.controlPlayer("next")
                if (res.isFailure) {
                    // Offline fallback when server is unreachable: stop cleanly and return Home
                    player.stop()
                    activePlayingItemId = null
                    _positionMs.value = 0L
                    _uiState.update {
                        it.copy(
                            activeScreen = TvScreen.HOME,
                            currentSong = null,
                            durationMs = 0L
                        )
                    }
                }
            }
        }

        observeServerAddress()
        observeLyricModePreference()
        observeWebSocketConnection()
        observeWebSocketEvents()
        observePlayerState()
        startPositionSyncLoop()
        startPlaybackReportLoop()
    }

    private fun observeServerAddress() {
        viewModelScope.launch {
            configManager.address.collect { addr ->
                _uiState.update { it.copy(serverAddress = addr) }
                wsClient.connect(addr.wsUrl)
                refreshFromServer()
            }
        }
    }

    private fun observeLyricModePreference() {
        viewModelScope.launch {
            configManager.lyricMode.collect { mode ->
                _uiState.update { it.copy(lyricMode = mode) }
            }
        }
    }

    private fun observeWebSocketConnection() {
        viewModelScope.launch {
            wsClient.isConnected.collect { connected ->
                _uiState.update {
                    it.copy(
                        isServerConnected = connected,
                        serverBanner = if (connected) {
                            "Terhubung • ${it.serverAddress.host}:${it.serverAddress.port}"
                        } else {
                            "Offline • ${it.serverAddress.host}:${it.serverAddress.port}"
                        }
                    )
                }
                if (connected) {
                    refreshFromServer()
                    val savedMode = configManager.lyricMode.value
                    if (savedMode != LyricDisplayMode.SWEEP) {
                        repo.controlPlayer("lyric_mode", savedMode.apiValue)
                    }
                    val savedVocal = configManager.vocalGuideVolume.value
                    if (savedVocal > 0f) {
                        repo.controlPlayer("vocal_volume", savedVocal)
                    }
                }
            }
        }
    }

    private fun observeWebSocketEvents() {
        viewModelScope.launch {
            wsClient.events.collect { event ->
                when (event) {
                    is WsEvent.StateSync -> {
                        val effectiveMode = if (configManager.lyricMode.value != LyricDisplayMode.SWEEP) {
                            configManager.lyricMode.value
                        } else {
                            LyricDisplayMode.fromApiValue(event.state.playback.lyricMode)
                        }
                        val effectiveVocal = if (configManager.vocalGuideVolume.value > 0f) {
                            configManager.vocalGuideVolume.value
                        } else {
                            event.state.playback.vocalGuideVolume
                        }
                        _uiState.update {
                            it.copy(
                                currentSong = event.state.currentSong,
                                queue = event.state.queue,
                                lyricOffsetMs = event.state.playback.lyricOffsetMs,
                                lyricMode = effectiveMode,
                                playback = event.state.playback.copy(
                                    lyricMode = effectiveMode.apiValue,
                                    vocalGuideVolume = effectiveVocal
                                )
                            )
                        }
                        player.setPitch(event.state.playback.pitchSemitones)
                        player.setVocalGuideVolume(effectiveVocal)
                        syncPlayerWithSong(event.state.currentSong)
                    }

                    is WsEvent.QueueUpdated -> {
                        _uiState.update {
                            it.copy(
                                currentSong = event.state.currentSong,
                                queue = event.state.queue
                            )
                        }
                        syncPlayerWithSong(event.state.currentSong)
                    }

                    is WsEvent.PlayerStateUpdated -> {
                        val incomingMode = LyricDisplayMode.fromApiValue(event.playback.lyricMode)
                        configManager.updateLyricMode(incomingMode)
                        configManager.updateVocalGuideVolume(event.playback.vocalGuideVolume)
                        _uiState.update {
                            it.copy(
                                lyricOffsetMs = event.playback.lyricOffsetMs,
                                lyricMode = incomingMode,
                                playback = event.playback
                            )
                        }
                        player.setPitch(event.playback.pitchSemitones)
                        player.setVocalGuideVolume(event.playback.vocalGuideVolume)
                    }

                    is WsEvent.PlayerCommand -> {
                        val numeric = (event.command.value as? Number)?.toFloat()
                        val recent = lastLocalCommand
                        val isEcho = recent != null &&
                            recent.first == event.command.action &&
                            recent.second == numeric &&
                            (SystemClock.elapsedRealtime() - recent.third) < 1500L
                        if (!isEcho) {
                            lastPlaybackControlAtMs = SystemClock.elapsedRealtime()
                            handleRemoteCommand(event.command.action, event.command.value)
                            if (event.command.action in listOf("play", "pause", "toggle", "stop", "restart")) {
                                wsClient.sendPlaybackReport(
                                    currentItemId = _uiState.value.currentSong?.itemId,
                                    isPlaying = player.isDesiredPlaying,
                                    positionMs = player.currentPositionMs(),
                                    durationMs = _uiState.value.durationMs,
                                    audioMode = if (player.isHdAiMode.value) "hd_ai" else "instant_fallback",
                                    lyricsSource = _uiState.value.lyricsSource,
                                    lyricMode = _uiState.value.lyricMode.apiValue
                                )
                            }
                        }
                    }

                    is WsEvent.AiJobProgress -> {
                        _uiState.update { state ->
                            state.copy(
                                aiJobs = state.aiJobs + (event.status.videoId to event.status),
                                statusMessage = "${event.status.message} (${event.status.progress}%)"
                            )
                        }
                    }

                    is WsEvent.AiJobCompleted -> {
                        _uiState.update { state ->
                            state.copy(
                                aiJobs = state.aiJobs - event.data.videoId,
                                statusMessage = "HD AI Siap: ${event.data.title}"
                            )
                        }
                        refreshCacheOnly()
                        val current = _uiState.value.currentSong
                        if (current != null && current.videoId == event.data.videoId) {
                            val pos = player.currentPositionMs()
                            player.playUrl(
                                url = repo.buildInstrumentalStreamUrl(current.videoId),
                                isHdAi = true,
                                vocalsUrl = repo.buildVocalsStreamUrl(current.videoId),
                                startPositionMs = pos
                            )
                            fetchLyricsForSong(current)
                        }
                    }

                    is WsEvent.AiJobFailed -> {
                        _uiState.update { state ->
                            state.copy(
                                aiJobs = state.aiJobs - event.videoId,
                                statusMessage = "Gagal memproses AI: ${event.error}"
                            )
                        }
                    }

                    is WsEvent.CacheUpdated -> {
                        val deletedId = event.deletedVideoId
                        if (deletedId != null && _uiState.value.currentSong?.videoId == deletedId) {
                            player.stop()
                            activePlayingItemId = null
                            _positionMs.value = 0L
                            if (_uiState.value.queue.isEmpty()) {
                                _uiState.update {
                                    it.copy(
                                        activeScreen = TvScreen.HOME,
                                        currentSong = null,
                                        lyrics = emptyList(),
                                        durationMs = 0L,
                                        statusMessage = "Lagu dihapus dari Library HD AI"
                                    )
                                }
                            }
                        }
                        refreshCacheOnly()
                    }
                }
            }
        }
    }

    private fun observePlayerState() {
        viewModelScope.launch {
            player.isPlaying.collect { playing ->
                _uiState.update { state ->
                    state.copy(playback = state.playback.copy(isPlaying = playing))
                }
            }
        }
        viewModelScope.launch {
            player.pitchSemitones.collect { pitch ->
                _uiState.update { state ->
                    state.copy(playback = state.playback.copy(pitchSemitones = pitch))
                }
            }
        }
        viewModelScope.launch {
            player.vocalGuideVolume.collect { vol ->
                _uiState.update { state ->
                    state.copy(playback = state.playback.copy(vocalGuideVolume = vol))
                }
            }
        }
    }

    private fun startPositionSyncLoop() {
        viewModelScope.launch {
            while (isActive) {
                val playerDur = player.durationMs()
                val fallbackDur = (_uiState.value.currentSong?.durationSeconds ?: 0) * 1000L
                val resolvedDur = if (playerDur > 0L) playerDur else fallbackDur
                if (player.isDesiredPlaying) {
                    _positionMs.value = player.currentPositionMs()
                }
                if (_uiState.value.durationMs != resolvedDur) {
                    _uiState.update { it.copy(durationMs = resolvedDur) }
                }
                delay(100)
            }
        }
    }

    private fun startPlaybackReportLoop() {
        viewModelScope.launch {
            while (isActive) {
                delay(1500)
                player.syncVocalsIfDrifted()
                val recentlyControlled = (SystemClock.elapsedRealtime() - lastPlaybackControlAtMs) < 1200L
                if (wsClient.isConnected.value && _uiState.value.currentSong != null && !recentlyControlled) {
                    val dur = player.durationMs().takeIf { it > 0L } ?: _uiState.value.durationMs
                    wsClient.sendPlaybackReport(
                        currentItemId = _uiState.value.currentSong?.itemId,
                        isPlaying = player.isDesiredPlaying,
                        positionMs = player.currentPositionMs(),
                        durationMs = dur,
                        audioMode = if (player.isHdAiMode.value) "hd_ai" else "instant_fallback",
                        lyricsSource = _uiState.value.lyricsSource,
                        lyricMode = _uiState.value.lyricMode.apiValue
                    )
                }
            }
        }
    }

    private fun syncPlayerWithSong(song: QueueItem?) {
        if (song == null) {
            activePlayingItemId = null
            player.stop()
            _positionMs.value = 0L
            _uiState.update {
                it.copy(
                    activeScreen = if (it.activeScreen == TvScreen.NOW_PLAYING) TvScreen.HOME else it.activeScreen,
                    lyrics = emptyList(),
                    lyricsSource = "none",
                    durationMs = 0L,
                    lyricOffsetMs = 0L
                )
            }
            return
        }
        if (activePlayingItemId == song.itemId) return
        activePlayingItemId = song.itemId
        lastEndedItemId = null
        _positionMs.value = 0L

        fetchLyricsForSong(song)

        if (song.isCached) {
            player.playUrl(
                url = repo.buildInstrumentalStreamUrl(song.videoId),
                isHdAi = true,
                vocalsUrl = repo.buildVocalsStreamUrl(song.videoId)
            )
            _uiState.update {
                it.copy(statusMessage = "Memutar HD AI: ${song.title}")
            }
        } else {
            _uiState.update {
                it.copy(statusMessage = "Menunggu AI / Instant Fallback: ${song.title}")
            }
        }
    }

    private fun fetchLyricsForSong(song: QueueItem) {
        viewModelScope.launch {
            repo.getLyrics(song.videoId, song.title, song.artist)
                .onSuccess { res ->
                    if (_uiState.value.currentSong?.videoId == song.videoId) {
                        _uiState.update {
                            it.copy(lyrics = res.lines, lyricsSource = res.source)
                        }
                        wsClient.sendPlaybackReport(
                            currentItemId = song.itemId,
                            isPlaying = player.isPlaying.value,
                            positionMs = player.currentPositionMs(),
                            durationMs = _uiState.value.durationMs,
                            audioMode = if (player.isHdAiMode.value) "hd_ai" else "instant_fallback",
                            lyricsSource = res.source,
                            lyricMode = _uiState.value.lyricMode.apiValue
                        )
                    }
                }
                .onFailure {
                    if (_uiState.value.currentSong?.videoId == song.videoId) {
                        _uiState.update { it.copy(lyrics = emptyList(), lyricsSource = "none") }
                    }
                }
        }
    }

    private fun handleRemoteCommand(action: String, rawValue: Any?) {
        val numericValue = (rawValue as? Number)?.toFloat()
        when (action) {
            "play" -> player.play()
            "pause" -> player.pause()
            "stop" -> {
                player.stop()
                _positionMs.value = 0L
                _uiState.update { it.copy(durationMs = 0L) }
            }
            "toggle" -> player.togglePlayPause()
            "restart" -> {
                player.restart()
                _positionMs.value = 0L
            }
            "seek" -> if (numericValue != null) {
                val target = numericValue.toLong().coerceAtLeast(0L)
                player.seekTo(target)
                _positionMs.value = target
            }
            "pitch" -> if (numericValue != null) player.setPitch(numericValue.toInt())
            "vocal_volume", "vocal_guide" -> if (numericValue != null) {
                val clamped = numericValue.coerceIn(0f, 1f)
                configManager.updateVocalGuideVolume(clamped)
                player.setVocalGuideVolume(clamped)
            }
            "lyric_offset" -> if (numericValue != null) {
                val clamped = numericValue.toLong().coerceIn(-60_000L, 60_000L)
                _uiState.update { it.copy(lyricOffsetMs = clamped) }
            }
            "lyric_mode" -> {
                val modeStr = rawValue as? String
                if (modeStr != null) {
                    configManager.updateLyricMode(LyricDisplayMode.fromApiValue(modeStr))
                }
            }
        }
    }

    fun openNowPlaying() {
        _uiState.update { it.copy(activeScreen = TvScreen.NOW_PLAYING) }
    }

    fun navigateHome() {
        _uiState.update { it.copy(activeScreen = TvScreen.HOME) }
    }

    fun updateServerAddress(host: String, port: Int) {
        configManager.updateAddress(host, port)
    }

    fun refreshFromServer() {
        viewModelScope.launch {
            repo.getQueue().onSuccess { qState ->
                _uiState.update {
                    it.copy(
                        currentSong = qState.currentSong,
                        queue = qState.queue,
                        lyricOffsetMs = qState.playback.lyricOffsetMs,
                        playback = qState.playback
                    )
                }
                player.setPitch(qState.playback.pitchSemitones)
                syncPlayerWithSong(qState.currentSong)
            }
            refreshCacheOnly()
        }
    }

    private fun refreshCacheOnly() {
        viewModelScope.launch {
            repo.listCache().onSuccess { items ->
                _uiState.update { it.copy(cachedSongs = items) }
            }
        }
    }

    fun searchYouTube(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, searchError = null) }
            repo.searchSongs(trimmed)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(isSearching = false, searchResults = results)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            searchError = err.message ?: "Gagal mencari lagu di server"
                        )
                    }
                }
        }
    }

    fun playCachedSong(item: CachedSongItem) {
        viewModelScope.launch {
            val shouldOpenPlayer = _uiState.value.currentSong == null
            repo.addToQueue(
                QueueAddRequest(
                    videoId = item.videoId,
                    title = item.title,
                    artist = item.artist,
                    thumbnailUrl = item.thumbnailUrl,
                    durationSeconds = item.durationSeconds,
                    requestedBy = "TV"
                )
            )
            if (shouldOpenPlayer) {
                openNowPlaying()
            }
        }
    }

    fun addSearchResultToQueue(item: SearchResultItem) {
        viewModelScope.launch {
            val shouldOpenPlayer = _uiState.value.currentSong == null
            repo.addToQueue(
                QueueAddRequest(
                    videoId = item.videoId,
                    title = item.title,
                    artist = item.artist,
                    thumbnailUrl = item.thumbnailUrl,
                    durationSeconds = item.durationSeconds,
                    requestedBy = "TV"
                )
            )
            _uiState.update { it.copy(statusMessage = "Ditambahkan ke antrean: ${item.title}") }
            if (shouldOpenPlayer) {
                openNowPlaying()
            }
        }
    }

    fun deleteCachedSong(videoId: String) {
        viewModelScope.launch {
            if (_uiState.value.currentSong?.videoId == videoId) {
                player.stop()
                activePlayingItemId = null
            }
            repo.deleteCache(videoId)
                .onSuccess {
                    _uiState.update { it.copy(statusMessage = "Lagu dihapus dari Library HD AI") }
                    refreshFromServer()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = "Gagal menghapus cache: ${err.message}") }
                }
        }
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val next = (_uiState.value.lyricOffsetMs + deltaMs).coerceIn(-60_000L, 60_000L)
        sendControl("lyric_offset", next.toFloat())
    }

    fun resetLyricOffset() {
        sendControl("lyric_offset", 0f)
    }

    fun setLyricMode(mode: LyricDisplayMode) {
        configManager.updateLyricMode(mode)
        wsClient.sendPlaybackReport(
            currentItemId = _uiState.value.currentSong?.itemId,
            isPlaying = player.isPlaying.value,
            positionMs = player.currentPositionMs(),
            durationMs = _uiState.value.durationMs,
            audioMode = if (player.isHdAiMode.value) "hd_ai" else "instant_fallback",
            lyricsSource = _uiState.value.lyricsSource,
            lyricMode = mode.apiValue
        )
        viewModelScope.launch {
            repo.controlPlayer("lyric_mode", mode.apiValue)
        }
    }

    fun seekRelative(deltaMs: Long) {
        val dur = player.durationMs().takeIf { it > 0L } ?: _uiState.value.durationMs
        val raw = player.currentPositionMs() + deltaMs
        val target = if (dur > 0L) raw.coerceIn(0L, dur) else raw.coerceAtLeast(0L)
        sendControl("seek", target.toFloat())
    }

    fun sendControl(action: String, value: Float? = null) {
        val resolvedAction = if (action == "toggle") {
            if (player.isDesiredPlaying) "pause" else "play"
        } else {
            action
        }
        lastPlaybackControlAtMs = SystemClock.elapsedRealtime()
        lastLocalCommand = Triple(resolvedAction, value, lastPlaybackControlAtMs)
        handleRemoteCommand(resolvedAction, value)
        val dur = player.durationMs().takeIf { it > 0L } ?: _uiState.value.durationMs
        wsClient.sendPlaybackReport(
            currentItemId = _uiState.value.currentSong?.itemId,
            isPlaying = player.isDesiredPlaying,
            positionMs = player.currentPositionMs(),
            durationMs = dur,
            audioMode = if (player.isHdAiMode.value) "hd_ai" else "instant_fallback",
            lyricsSource = _uiState.value.lyricsSource,
            lyricMode = _uiState.value.lyricMode.apiValue
        )
        viewModelScope.launch {
            repo.controlPlayer(resolvedAction, value)
        }
    }

    override fun onCleared() {
        super.onCleared()
        wsClient.disconnect()
        player.release()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(container) as T
        }
    }
}
