"""In-memory playback queue and state manager with WebSocket broadcasting."""

import asyncio
import time
import uuid
from typing import Optional

from app.models import (
    AudioMode,
    JobStatus,
    PlaybackState,
    PlayerControlRequest,
    QueueAddRequest,
    QueueItem,
    QueueStateResponse,
)
from app.services.cache_manager import cache_manager
from app.services.ws_manager import ws_manager


class QueueManager:
    """Tracks current song, upcoming queue, and playback state."""

    def __init__(self) -> None:
        self.current_song: Optional[QueueItem] = None
        self.queue: list[QueueItem] = []
        self.last_play_control_at: float = 0.0
        self.last_seek_control_at: float = 0.0
        self.last_settings_control_at: float = 0.0
        prefs = cache_manager.load_preferences()
        saved_mode = prefs.get("lyric_mode")
        lyric_mode = saved_mode if saved_mode in ("sweep", "sync", "full_scroll") else "sweep"
        saved_vocal = float(prefs.get("vocal_guide_volume", 0.0) or 0.0)
        self.playback: PlaybackState = PlaybackState(
            lyric_mode=lyric_mode,  # type: ignore[arg-type]
            vocal_guide_volume=max(0.0, min(1.0, saved_vocal)),
        )

    def get_state(self) -> QueueStateResponse:
        return QueueStateResponse(
            current_song=self.current_song,
            queue=self.queue,
            playback=self.playback,
        )

    async def add_song(self, req: QueueAddRequest) -> QueueItem:
        is_cached = cache_manager.is_cached(req.video_id)
        item = QueueItem(
            item_id=str(uuid.uuid4())[:8],
            video_id=req.video_id,
            title=req.title,
            artist=req.artist,
            thumbnail_url=req.thumbnail_url or f"https://i.ytimg.com/vi/{req.video_id}/hqdefault.jpg",
            duration_seconds=req.duration_seconds,
            requested_by=req.requested_by,
            is_cached=is_cached,
            job_status=JobStatus.READY if is_cached else JobStatus.QUEUED,
        )

        was_idle = self.current_song is None
        if was_idle:
            now = time.monotonic()
            self.last_play_control_at = now
            self.last_seek_control_at = now
            self.current_song = item
            meta = cache_manager.load_metadata(req.video_id) if is_cached else None
            self.playback.is_playing = True
            self.playback.position_ms = 0
            self.playback.duration_ms = max(0, req.duration_seconds * 1000)
            self.playback.lyric_offset_ms = meta.lyric_offset_ms if meta else 0
            self.playback.pitch_semitones = meta.pitch_semitones if meta else 0
            self.playback.lyrics_source = cache_manager.get_lyrics(req.video_id).source if is_cached else "none"
            self.playback.audio_mode = AudioMode.HD_AI if is_cached else AudioMode.INSTANT_FALLBACK
        elif req.play_next:
            self.queue.insert(0, item)
        else:
            self.queue.append(item)

        await self.broadcast_queue()
        if was_idle:
            await self.broadcast_playback()
        return item

    async def remove_song(self, item_id: str) -> bool:
        before = len(self.queue)
        self.queue = [item for item in self.queue if item.item_id != item_id]
        if len(self.queue) < before:
            await self.broadcast_queue()
            return True
        return False

    async def reorder_queue(self, item_ids: list[str]) -> list[QueueItem]:
        by_id = {item.item_id: item for item in self.queue}
        reordered = [by_id[i] for i in item_ids if i in by_id]
        remaining = [item for item in self.queue if item.item_id not in set(item_ids)]
        self.queue = reordered + remaining
        await self.broadcast_queue()
        return self.queue

    async def advance_next(self) -> Optional[QueueItem]:
        now = time.monotonic()
        self.last_play_control_at = now
        self.last_seek_control_at = now
        if self.queue:
            next_item = self.queue.pop(0)
            is_cached = cache_manager.is_cached(next_item.video_id)
            meta = cache_manager.load_metadata(next_item.video_id) if is_cached else None
            next_item.is_cached = is_cached
            if is_cached:
                next_item.job_status = JobStatus.READY
            self.current_song = next_item
            self.playback.is_playing = True
            self.playback.position_ms = 0
            self.playback.duration_ms = max(0, next_item.duration_seconds * 1000)
            self.playback.lyric_offset_ms = meta.lyric_offset_ms if meta else 0
            self.playback.pitch_semitones = meta.pitch_semitones if meta else 0
            self.playback.lyrics_source = cache_manager.get_lyrics(next_item.video_id).source if is_cached else "none"
            self.playback.audio_mode = AudioMode.HD_AI if is_cached else AudioMode.INSTANT_FALLBACK
        else:
            self.current_song = None
            self.playback.is_playing = False
            self.playback.position_ms = 0
            self.playback.duration_ms = 0
            self.playback.lyric_offset_ms = 0
            self.playback.pitch_semitones = 0
            self.playback.lyrics_source = "none"

        await self.broadcast_queue()
        await self.broadcast_playback()
        return self.current_song

    async def apply_control(self, cmd: PlayerControlRequest) -> PlaybackState:
        action = cmd.action
        now = time.monotonic()
        if action in ("play", "pause", "stop", "toggle", "restart", "next"):
            self.last_play_control_at = now
        if action in ("seek", "restart", "next"):
            self.last_seek_control_at = now
        if action in ("vocal_volume", "lyric_mode", "pitch", "lyric_offset"):
            self.last_settings_control_at = now

        if action == "play":
            self.playback.is_playing = True
        elif action == "pause":
            self.playback.is_playing = False
        elif action == "stop":
            self.playback.is_playing = False
            self.playback.position_ms = 0
        elif action == "toggle":
            self.playback.is_playing = not self.playback.is_playing
        elif action == "restart":
            self.playback.position_ms = 0
            self.playback.is_playing = True
        elif action == "seek" and cmd.value is not None:
            self.playback.position_ms = max(0, int(cmd.value))
        elif action == "pitch" and cmd.value is not None:
            self.playback.pitch_semitones = max(-6, min(6, int(cmd.value)))
            if self.current_song:
                await asyncio.to_thread(
                    cache_manager.update_song_settings,
                    self.current_song.video_id,
                    pitch_semitones=self.playback.pitch_semitones,
                )
        elif action == "vocal_volume" and cmd.value is not None:
            self.playback.vocal_guide_volume = max(0.0, min(1.0, float(cmd.value)))
            await asyncio.to_thread(
                cache_manager.save_preferences,
                lyric_mode=self.playback.lyric_mode,
                vocal_guide_volume=self.playback.vocal_guide_volume,
            )
        elif action == "lyric_offset" and cmd.value is not None:
            self.playback.lyric_offset_ms = max(-60000, min(60000, int(cmd.value)))
            if self.current_song:
                await asyncio.to_thread(
                    cache_manager.update_song_settings,
                    self.current_song.video_id,
                    lyric_offset_ms=self.playback.lyric_offset_ms,
                )
        elif action == "lyric_mode" and cmd.value in ("sweep", "sync", "full_scroll"):
            self.playback.lyric_mode = str(cmd.value)  # type: ignore[assignment]
            await asyncio.to_thread(
                cache_manager.save_preferences,
                lyric_mode=self.playback.lyric_mode,
                vocal_guide_volume=self.playback.vocal_guide_volume,
            )
        elif action == "next":
            await self.advance_next()
            await ws_manager.broadcast("player_command", cmd.model_dump())
            return self.playback

        await ws_manager.broadcast("player_command", cmd.model_dump())
        await self.broadcast_playback()
        return self.playback

    async def handle_cache_deleted(self, video_id: str) -> bool:
        """Stop/advance playback if the deleted song is playing and purge it from queue."""
        was_playing_deleted = (
            self.current_song is not None and self.current_song.video_id == video_id
        )
        before_len = len(self.queue)
        self.queue = [item for item in self.queue if item.video_id != video_id]
        queue_changed = len(self.queue) < before_len

        if was_playing_deleted:
            await ws_manager.broadcast("player_command", {"action": "stop", "value": None})
            if self.queue:
                await self.advance_next()
            else:
                self.current_song = None
                self.playback.is_playing = False
                self.playback.position_ms = 0
                self.playback.duration_ms = 0
                self.playback.lyric_offset_ms = 0
                self.playback.pitch_semitones = 0
                self.playback.lyrics_source = "none"
                await self.broadcast_queue()
                await self.broadcast_playback()
        elif queue_changed:
            await self.broadcast_queue()

        return was_playing_deleted

    async def mark_song_ready(self, video_id: str, lyrics_source: Optional[str] = None) -> None:
        changed = False
        if self.current_song and self.current_song.video_id == video_id:
            self.current_song.is_cached = True
            self.current_song.job_status = JobStatus.READY
            if lyrics_source:
                self.playback.lyrics_source = lyrics_source
            changed = True
        for item in self.queue:
            if item.video_id == video_id:
                item.is_cached = True
                item.job_status = JobStatus.READY
                changed = True
        if changed:
            await self.broadcast_queue()
            if lyrics_source and self.current_song and self.current_song.video_id == video_id:
                await self.broadcast_playback()

    async def broadcast_queue(self) -> None:
        await ws_manager.broadcast(
            "queue_updated",
            {
                "current_song": self.current_song.model_dump(mode="json") if self.current_song else None,
                "queue": [q.model_dump(mode="json") for q in self.queue],
            },
        )

    async def broadcast_playback(self) -> None:
        await ws_manager.broadcast("player_state_updated", self.playback.model_dump(mode="json"))


queue_manager = QueueManager()
