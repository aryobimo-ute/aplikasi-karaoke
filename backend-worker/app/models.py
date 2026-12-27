"""Pydantic schemas aligned with docs/API_CONTRACT.md."""

from datetime import datetime, timezone
from enum import Enum
from typing import Any, Literal, Optional
from pydantic import BaseModel, Field


class JobStatus(str, Enum):
    NOT_CACHED = "not_cached"
    QUEUED = "queued"
    DOWNLOADING = "downloading"
    SEPARATING = "separating"
    TRANSCRIBING = "transcribing"
    READY = "ready"
    FAILED = "failed"


class AudioMode(str, Enum):
    HD_AI = "hd_ai"
    INSTANT_FALLBACK = "instant_fallback"


class HealthResponse(BaseModel):
    status: str = "ok"
    service: str = "karaoke-backend-worker"
    version: str
    cuda_available: bool
    gpu_name: Optional[str] = None
    active_job: Optional[str] = None
    queued_jobs: int = 0


class SearchResultItem(BaseModel):
    video_id: str
    title: str
    artist: str
    original_title: str
    channel: str
    duration_seconds: int = 0
    thumbnail_url: str
    is_cached: bool = False
    job_status: JobStatus = JobStatus.NOT_CACHED


class SearchResponse(BaseModel):
    query: str
    results: list[SearchResultItem]


class CachedSongItem(BaseModel):
    video_id: str
    title: str
    artist: str
    duration_seconds: int = 0
    thumbnail_url: str = ""
    has_vocals_stem: bool = False
    lyrics_source: str = "none"
    lyric_offset_ms: int = 0
    pitch_semitones: int = 0
    created_at: datetime = Field(default_factory=lambda: datetime.now(timezone.utc))


class CacheListResponse(BaseModel):
    items: list[CachedSongItem]


class SongStatusResponse(BaseModel):
    video_id: str
    status: JobStatus
    progress: int = 0
    message: str = ""
    is_cached: bool = False
    instrumental_url: Optional[str] = None
    vocals_url: Optional[str] = None
    lyrics_url: Optional[str] = None


class LyricWord(BaseModel):
    start_ms: int
    end_ms: int
    word: str


class LyricLine(BaseModel):
    start_ms: int
    end_ms: int
    text: str
    words: list[LyricWord] = Field(default_factory=list)


class LyricsResponse(BaseModel):
    video_id: str
    source: str = "none"
    synced: bool = False
    lines: list[LyricLine] = Field(default_factory=list)


class QueueAddRequest(BaseModel):
    video_id: str
    title: str
    artist: str = "Unknown Artist"
    thumbnail_url: str = ""
    duration_seconds: int = 0
    requested_by: str = "TV"
    play_next: bool = False


class QueueItem(BaseModel):
    item_id: str
    video_id: str
    title: str
    artist: str
    thumbnail_url: str = ""
    duration_seconds: int = 0
    requested_by: str = "TV"
    is_cached: bool = False
    job_status: JobStatus = JobStatus.NOT_CACHED
    added_at: datetime = Field(default_factory=lambda: datetime.now(timezone.utc))


LyricMode = Literal["sweep", "sync", "full_scroll"]


class PlaybackState(BaseModel):
    is_playing: bool = False
    position_ms: int = 0
    duration_ms: int = 0
    pitch_semitones: int = 0
    vocal_guide_volume: float = 0.0
    lyric_offset_ms: int = 0
    lyric_mode: LyricMode = "sweep"
    lyrics_source: str = "none"
    audio_mode: AudioMode = AudioMode.INSTANT_FALLBACK


class QueueStateResponse(BaseModel):
    current_song: Optional[QueueItem] = None
    queue: list[QueueItem] = Field(default_factory=list)
    playback: PlaybackState = Field(default_factory=PlaybackState)


class QueueReorderRequest(BaseModel):
    item_ids: list[str]


PlayerAction = Literal[
    "play",
    "pause",
    "stop",
    "toggle",
    "next",
    "restart",
    "seek",
    "pitch",
    "vocal_volume",
    "lyric_offset",
    "lyric_mode",
]


class PlayerControlRequest(BaseModel):
    action: PlayerAction
    value: Optional[float | int | str] = None


class WSMessage(BaseModel):
    event: str
    data: dict[str, Any] = Field(default_factory=dict)
