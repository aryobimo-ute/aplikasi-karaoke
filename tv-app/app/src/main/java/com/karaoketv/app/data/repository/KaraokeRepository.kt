package com.karaoketv.app.data.repository

import com.karaoketv.app.data.model.CachedSongItem
import com.karaoketv.app.data.model.HealthResponse
import com.karaoketv.app.data.model.LyricsResponse
import com.karaoketv.app.data.model.PlayerControlRequest
import com.karaoketv.app.data.model.QueueAddRequest
import com.karaoketv.app.data.model.QueueItem
import com.karaoketv.app.data.model.QueueStateResponse
import com.karaoketv.app.data.model.SearchResultItem
import com.karaoketv.app.data.remote.KaraokeApiService
import com.karaoketv.app.data.remote.ServerAddress
import com.karaoketv.app.data.remote.ServerConfigManager
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class KaraokeRepository(
    private val configManager: ServerConfigManager
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedBaseUrl: String? = null

    @Volatile
    private var cachedService: KaraokeApiService? = null

    private fun api(): KaraokeApiService {
        val baseUrl = configManager.address.value.baseUrl
        val existing = cachedService
        if (existing != null && cachedBaseUrl == baseUrl) {
            return existing
        }
        val service = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(httpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KaraokeApiService::class.java)
        cachedBaseUrl = baseUrl
        cachedService = service
        return service
    }

    fun currentAddress(): ServerAddress = configManager.address.value

    fun buildInstrumentalStreamUrl(videoId: String): String {
        val base = configManager.address.value.baseUrl.trimEnd('/')
        return "$base/api/songs/$videoId/stream/instrumental"
    }

    fun buildVocalsStreamUrl(videoId: String): String {
        val base = configManager.address.value.baseUrl.trimEnd('/')
        return "$base/api/songs/$videoId/stream/vocals"
    }

    suspend fun getHealth(): Result<HealthResponse> = runCatching { api().getHealth() }

    suspend fun searchSongs(query: String): Result<List<SearchResultItem>> =
        runCatching { api().searchSongs(query).results }

    suspend fun listCache(): Result<List<CachedSongItem>> =
        runCatching { api().listCache().items }

    suspend fun deleteCache(videoId: String): Result<Unit> =
        runCatching { api().deleteCache(videoId) }

    suspend fun getQueue(): Result<QueueStateResponse> =
        runCatching { api().getQueue() }

    suspend fun addToQueue(request: QueueAddRequest): Result<QueueItem> =
        runCatching { api().addToQueue(request) }

    suspend fun getLyrics(videoId: String, title: String?, artist: String?): Result<LyricsResponse> =
        runCatching { api().getSongLyrics(videoId, title, artist) }

    suspend fun controlPlayer(action: String, value: Any? = null) =
        runCatching { api().controlPlayer(PlayerControlRequest(action = action, value = value)) }
}
