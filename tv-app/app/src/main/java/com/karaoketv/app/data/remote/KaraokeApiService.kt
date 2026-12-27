package com.karaoketv.app.data.remote

import com.karaoketv.app.data.model.CacheListResponse
import com.karaoketv.app.data.model.HealthResponse
import com.karaoketv.app.data.model.LyricsResponse
import com.karaoketv.app.data.model.PlaybackState
import com.karaoketv.app.data.model.PlayerControlRequest
import com.karaoketv.app.data.model.QueueAddRequest
import com.karaoketv.app.data.model.QueueItem
import com.karaoketv.app.data.model.QueueStateResponse
import com.karaoketv.app.data.model.SearchResponse
import com.karaoketv.app.data.model.SongStatusResponse
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface KaraokeApiService {
    @GET("api/health")
    suspend fun getHealth(): HealthResponse

    @GET("api/search")
    suspend fun searchSongs(
        @Query("q") query: String,
        @Query("limit") limit: Int = 15
    ): SearchResponse

    @GET("api/cache")
    suspend fun listCache(): CacheListResponse

    @DELETE("api/cache/{videoId}")
    suspend fun deleteCache(@Path("videoId") videoId: String)

    @GET("api/songs/{videoId}/status")
    suspend fun getSongStatus(@Path("videoId") videoId: String): SongStatusResponse

    @GET("api/songs/{videoId}/lyrics")
    suspend fun getSongLyrics(
        @Path("videoId") videoId: String,
        @Query("title") title: String? = null,
        @Query("artist") artist: String? = null
    ): LyricsResponse

    @GET("api/queue")
    suspend fun getQueue(): QueueStateResponse

    @POST("api/queue")
    suspend fun addToQueue(@Body request: QueueAddRequest): QueueItem

    @DELETE("api/queue/{itemId}")
    suspend fun removeFromQueue(@Path("itemId") itemId: String)

    @POST("api/player/control")
    suspend fun controlPlayer(@Body command: PlayerControlRequest): PlaybackState
}
