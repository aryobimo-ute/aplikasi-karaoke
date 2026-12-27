"""Local disk cache manager for processed HD AI karaoke tracks."""

import json
import logging
import shutil
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Optional

from app.config import settings
from app.models import CachedSongItem, LyricsResponse

logger = logging.getLogger(__name__)
AUDIO_EXTENSIONS = (".m4a", ".mp3", ".wav", ".opus")


class CacheManager:
    """Manages `cache/<video_id>/` directories and metadata."""

    def __init__(self, cache_dir: Optional[Path] = None) -> None:
        self.cache_dir = cache_dir or settings.cache_dir
        self.cache_dir.mkdir(parents=True, exist_ok=True)

    def song_dir(self, video_id: str) -> Path:
        # Sanitize video_id to prevent path traversal
        safe_id = "".join(ch for ch in video_id if ch.isalnum() or ch in ("-", "_"))
        return self.cache_dir / safe_id

    def meta_path(self, video_id: str) -> Path:
        return self.song_dir(video_id) / "meta.json"

    def preferences_path(self) -> Path:
        return self.cache_dir / "preferences.json"

    def load_preferences(self) -> dict[str, object]:
        path = self.preferences_path()
        if not path.is_file():
            return {}
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            return data if isinstance(data, dict) else {}
        except Exception:
            return {}

    def save_preferences(self, lyric_mode: str, vocal_guide_volume: float) -> None:
        self.cache_dir.mkdir(parents=True, exist_ok=True)
        payload = {
            "lyric_mode": lyric_mode,
            "vocal_guide_volume": max(0.0, min(1.0, float(vocal_guide_volume))),
        }
        self.preferences_path().write_text(json.dumps(payload, indent=2), encoding="utf-8")

    def lyrics_path(self, video_id: str) -> Path:
        return self.song_dir(video_id) / "lyrics.json"

    def get_instrumental_path(self, video_id: str) -> Optional[Path]:
        folder = self.song_dir(video_id)
        for ext in AUDIO_EXTENSIONS:
            candidate = folder / f"instrumental{ext}"
            if candidate.is_file():
                return candidate
        return None

    def get_vocals_path(self, video_id: str) -> Optional[Path]:
        folder = self.song_dir(video_id)
        for ext in AUDIO_EXTENSIONS:
            candidate = folder / f"vocals{ext}"
            if candidate.is_file():
                return candidate
        return None

    def is_cached(self, video_id: str) -> bool:
        return self.meta_path(video_id).is_file() and self.get_instrumental_path(video_id) is not None

    def save_metadata(self, item: CachedSongItem) -> None:
        folder = self.song_dir(item.video_id)
        folder.mkdir(parents=True, exist_ok=True)
        self.meta_path(item.video_id).write_text(
            item.model_dump_json(indent=2),
            encoding="utf-8",
        )

    def load_metadata(self, video_id: str) -> Optional[CachedSongItem]:
        path = self.meta_path(video_id)
        if not path.is_file():
            return None
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            return CachedSongItem(**data)
        except Exception:
            return None

    def update_song_settings(
        self,
        video_id: str,
        lyric_offset_ms: Optional[int] = None,
        pitch_semitones: Optional[int] = None,
    ) -> None:
        meta = self.load_metadata(video_id)
        if meta is None:
            return
        if lyric_offset_ms is not None:
            meta.lyric_offset_ms = max(-60000, min(60000, int(lyric_offset_ms)))
        if pitch_semitones is not None:
            meta.pitch_semitones = max(-6, min(6, int(pitch_semitones)))
        self.save_metadata(meta)

    def list_cached_songs(self) -> list[CachedSongItem]:
        items: list[CachedSongItem] = []
        if not self.cache_dir.exists():
            return items

        for entry in self.cache_dir.iterdir():
            if not entry.is_dir():
                continue
            video_id = entry.name
            if not self.is_cached(video_id):
                continue
            meta = self.load_metadata(video_id)
            if meta is not None:
                meta.has_vocals_stem = self.get_vocals_path(video_id) is not None
                items.append(meta)

        items.sort(key=lambda x: x.created_at, reverse=True)
        return items

    def get_lyrics(self, video_id: str) -> LyricsResponse:
        path = self.lyrics_path(video_id)
        if path.is_file():
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
                return LyricsResponse(**data)
            except Exception:
                pass
        return LyricsResponse(video_id=video_id, source="none", synced=False, lines=[])

    def save_lyrics(self, lyrics: LyricsResponse) -> None:
        folder = self.song_dir(lyrics.video_id)
        folder.mkdir(parents=True, exist_ok=True)
        self.lyrics_path(lyrics.video_id).write_text(
            lyrics.model_dump_json(indent=2),
            encoding="utf-8",
        )

    def delete_cache(self, video_id: str) -> bool:
        folder = self.song_dir(video_id)
        if not folder.exists() or not folder.is_dir():
            return False

        # Remove metadata & lyrics first so the song disappears from cache listings immediately
        for small_file in (self.meta_path(video_id), self.lyrics_path(video_id)):
            try:
                small_file.unlink(missing_ok=True)
            except OSError:
                pass

        for attempt in range(4):
            try:
                shutil.rmtree(folder)
                return True
            except PermissionError:
                if attempt < 3:
                    time.sleep(0.25)
                else:
                    logger.warning("Partial cache cleanup for %s due to active file lock", video_id)
                    shutil.rmtree(folder, ignore_errors=True)
                    return True
            except OSError as exc:
                logger.warning("Error deleting cache %s: %s", video_id, exc)
                shutil.rmtree(folder, ignore_errors=True)
                return True
        return True

    @staticmethod
    def now_utc() -> datetime:
        return datetime.now(timezone.utc)


cache_manager = CacheManager()
