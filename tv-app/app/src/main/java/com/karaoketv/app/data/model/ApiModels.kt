package com.karaoketv.app.data.model

import com.google.gson.annotations.SerializedName

data class HealthResponse(
    val status: String,
    val service: String,
    val version: String,
    @SerializedName("cuda_available") val cudaAvailable: Boolean,
    @SerializedName("gpu_name") val gpuName: String?,
    @SerializedName("active_job") val activeJob: String?,
    @SerializedName("queued_jobs") val queuedJobs: Int
)

data class SearchResultItem(
    @SerializedName("video_id") val videoId: String,
    val title: String,
    val artist: String,
    @SerializedName("original_title") val originalTitle: String,
    val channel: String,
    @SerializedName("duration_seconds") val durationSeconds: Int,
    @SerializedName("thumbnail_url") val thumbnailUrl: String,
    @SerializedName("is_cached") val isCached: Boolean,
    @SerializedName("job_status") val jobStatus: String
)

data class SearchResponse(
    val query: String,
    val results: List<SearchResultItem>
)

data class CachedSongItem(
    @SerializedName("video_id") val videoId: String,
    val title: String,
    val artist: String,
    @SerializedName("duration_seconds") val durationSeconds: Int,
    @SerializedName("thumbnail_url") val thumbnailUrl: String,
    @SerializedName("has_vocals_stem") val hasVocalsStem: Boolean,
    @SerializedName("lyrics_source") val lyricsSource: String,
    @SerializedName("created_at") val createdAt: String
)

data class CacheListResponse(
    val items: List<CachedSongItem>
)

data class SongStatusResponse(
    @SerializedName("video_id") val videoId: String,
    val status: String,
    val progress: Int,
    val message: String,
    @SerializedName("is_cached") val isCached: Boolean,
    @SerializedName("instrumental_url") val instrumentalUrl: String?,
    @SerializedName("vocals_url") val vocalsUrl: String?,
    @SerializedName("lyrics_url") val lyricsUrl: String?
)

data class LyricWord(
    @SerializedName("start_ms") val startMs: Int,
    @SerializedName("end_ms") val endMs: Int,
    val word: String
)

data class LyricLine(
    @SerializedName("start_ms") val startMs: Int,
    @SerializedName("end_ms") val endMs: Int,
    val text: String,
    val words: List<LyricWord> = emptyList()
)

data class LyricsResponse(
    @SerializedName("video_id") val videoId: String,
    val source: String,
    val synced: Boolean,
    val lines: List<LyricLine>
)

data class QueueAddRequest(
    @SerializedName("video_id") val videoId: String,
    val title: String,
    val artist: String,
    @SerializedName("thumbnail_url") val thumbnailUrl: String = "",
    @SerializedName("duration_seconds") val durationSeconds: Int = 0,
    @SerializedName("requested_by") val requestedBy: String = "TV",
    @SerializedName("play_next") val playNext: Boolean = false
)

data class QueueItem(
    @SerializedName("item_id") val itemId: String,
    @SerializedName("video_id") val videoId: String,
    val title: String,
    val artist: String,
    @SerializedName("thumbnail_url") val thumbnailUrl: String,
    @SerializedName("duration_seconds") val durationSeconds: Int,
    @SerializedName("requested_by") val requestedBy: String,
    @SerializedName("is_cached") val isCached: Boolean,
    @SerializedName("job_status") val jobStatus: String
)

data class PlaybackState(
    @SerializedName("is_playing") val isPlaying: Boolean = false,
    @SerializedName("position_ms") val positionMs: Long = 0L,
    @SerializedName("duration_ms") val durationMs: Long = 0L,
    @SerializedName("pitch_semitones") val pitchSemitones: Int = 0,
    @SerializedName("vocal_guide_volume") val vocalGuideVolume: Float = 0f,
    @SerializedName("lyric_offset_ms") val lyricOffsetMs: Long = 0L,
    @SerializedName("lyric_mode") val lyricMode: String = "sweep",
    @SerializedName("lyrics_source") val lyricsSource: String = "none",
    @SerializedName("audio_mode") val audioMode: String = "instant_fallback"
)

data class QueueStateResponse(
    @SerializedName("current_song") val currentSong: QueueItem? = null,
    val queue: List<QueueItem> = emptyList(),
    val playback: PlaybackState = PlaybackState()
)

data class PlayerControlRequest(
    val action: String,
    val value: Any? = null
)

data class AiJobCompletedData(
    @SerializedName("video_id") val videoId: String,
    val title: String,
    @SerializedName("instrumental_url") val instrumentalUrl: String?,
    @SerializedName("vocals_url") val vocalsUrl: String?,
    @SerializedName("lyrics_url") val lyricsUrl: String?
)
