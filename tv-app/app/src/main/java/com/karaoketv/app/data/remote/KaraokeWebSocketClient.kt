package com.karaoketv.app.data.remote

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.karaoketv.app.data.model.AiJobCompletedData
import com.karaoketv.app.data.model.PlaybackState
import com.karaoketv.app.data.model.PlayerControlRequest
import com.karaoketv.app.data.model.QueueStateResponse
import com.karaoketv.app.data.model.SongStatusResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

sealed class WsEvent {
    data class StateSync(val state: QueueStateResponse) : WsEvent()
    data class QueueUpdated(val state: QueueStateResponse) : WsEvent()
    data class PlayerStateUpdated(val playback: PlaybackState) : WsEvent()
    data class PlayerCommand(val command: PlayerControlRequest) : WsEvent()
    data class AiJobProgress(val status: SongStatusResponse) : WsEvent()
    data class AiJobCompleted(val data: AiJobCompletedData) : WsEvent()
    data class AiJobFailed(val videoId: String, val error: String) : WsEvent()
    data class CacheUpdated(val deletedVideoId: String? = null) : WsEvent()
}

class KaraokeWebSocketClient(
    private val scope: CoroutineScope,
    private val gson: Gson = Gson()
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .build()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _events = MutableSharedFlow<WsEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<WsEvent> = _events.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var currentUrl: String? = null
    private var reconnectJob: Job? = null
    private var intentionallyClosed = false

    fun connect(wsUrl: String) {
        if (currentUrl == wsUrl && webSocket != null && _isConnected.value) return
        disconnect(intentional = false)
        intentionallyClosed = false
        currentUrl = wsUrl
        openSocket(wsUrl)
    }

    fun disconnect(intentional: Boolean = true) {
        intentionallyClosed = intentional
        reconnectJob?.cancel()
        reconnectJob = null
        webSocket?.close(1000, "Client closing")
        webSocket = null
        _isConnected.value = false
    }

    fun sendPlaybackReport(
        currentItemId: String?,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        audioMode: String,
        lyricsSource: String = "none",
        lyricMode: String = "sweep"
    ) {
        val ws = webSocket ?: return
        val payload = mapOf(
            "event" to "tv_playback_report",
            "data" to mapOf(
                "current_item_id" to currentItemId,
                "is_playing" to isPlaying,
                "position_ms" to positionMs,
                "duration_ms" to durationMs,
                "audio_mode" to audioMode,
                "lyrics_source" to lyricsSource,
                "lyric_mode" to lyricMode
            )
        )
        ws.send(gson.toJson(payload))
    }

    private fun openSocket(wsUrl: String) {
        val request = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket connected to $wsUrl")
                _isConnected.value = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                parseAndEmit(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                _isConnected.value = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _isConnected.value = false
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "WebSocket error: ${t.message}")
                _isConnected.value = false
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (intentionallyClosed) return
        val url = currentUrl ?: return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(3000)
            if (!intentionallyClosed && !_isConnected.value) {
                openSocket(url)
            }
        }
    }

    private fun parseAndEmit(raw: String) {
        try {
            val root = gson.fromJson(raw, JsonObject::class.java) ?: return
            val eventName = root.get("event")?.asString ?: return
            val dataEl = root.get("data") ?: JsonObject()

            val parsed: WsEvent? = when (eventName) {
                "state_sync" -> WsEvent.StateSync(
                    gson.fromJson(dataEl, QueueStateResponse::class.java)
                )
                "queue_updated" -> WsEvent.QueueUpdated(
                    gson.fromJson(dataEl, QueueStateResponse::class.java)
                )
                "player_state_updated" -> WsEvent.PlayerStateUpdated(
                    gson.fromJson(dataEl, PlaybackState::class.java)
                )
                "player_command" -> WsEvent.PlayerCommand(
                    gson.fromJson(dataEl, PlayerControlRequest::class.java)
                )
                "ai_job_progress" -> WsEvent.AiJobProgress(
                    gson.fromJson(dataEl, SongStatusResponse::class.java)
                )
                "ai_job_completed" -> WsEvent.AiJobCompleted(
                    gson.fromJson(dataEl, AiJobCompletedData::class.java)
                )
                "ai_job_failed" -> {
                    val obj = dataEl.asJsonObject
                    WsEvent.AiJobFailed(
                        videoId = obj.get("video_id")?.asString ?: "",
                        error = obj.get("error")?.asString ?: "Unknown error"
                    )
                }
                "cache_updated" -> {
                    val deletedId = dataEl.asJsonObject.get("deleted_video_id")?.asString
                    WsEvent.CacheUpdated(deletedVideoId = deletedId)
                }
                else -> null
            }

            if (parsed != null) {
                _events.tryEmit(parsed)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing WS message: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "KaraokeWS"
    }
}
