"""Sequential GPU AI Worker (1 job at a time for RTX 3050 4GB VRAM safety)."""

import asyncio
import gc
import logging
from dataclasses import dataclass
from typing import Optional

from app.config import settings
from app.models import CachedSongItem, JobStatus, LyricsResponse, SongStatusResponse
from app.services.audio_separator_service import download_youtube_audio, separate_vocals
from app.services.cache_manager import cache_manager
from app.services.lyrics_service import fetch_lrclib_lyrics, transcribe_with_whisper
from app.services.queue_manager import queue_manager
from app.services.ws_manager import ws_manager

logger = logging.getLogger(__name__)


@dataclass
class AIJobRequest:
    video_id: str
    title: str
    artist: str
    thumbnail_url: str = ""
    duration_seconds: int = 0


def detect_cuda_info() -> tuple[bool, Optional[str]]:
    """Return (cuda_available, gpu_name) without failing if PyTorch is not installed yet."""
    try:
        import torch  # type: ignore

        if torch.cuda.is_available():
            return True, torch.cuda.get_device_name(0)
        return False, None
    except ImportError:
        return False, None


class AIWorkerService:
    """Background worker that processes one YouTube track at a time."""

    def __init__(self) -> None:
        self._queue: asyncio.Queue[AIJobRequest] = asyncio.Queue()
        self._worker_task: Optional[asyncio.Task[None]] = None
        self._active_video_id: Optional[str] = None
        self._job_states: dict[str, SongStatusResponse] = {}

    def start(self) -> None:
        if self._worker_task is None or self._worker_task.done():
            self._worker_task = asyncio.create_task(self._worker_loop(), name="ai-gpu-worker")
            logger.info("AIWorkerService started (placeholder_mode=%s)", settings.use_placeholder_ai)

    async def stop(self) -> None:
        if self._worker_task and not self._worker_task.done():
            self._worker_task.cancel()
            try:
                await self._worker_task
            except asyncio.CancelledError:
                pass
            logger.info("AIWorkerService stopped")

    @property
    def active_video_id(self) -> Optional[str]:
        return self._active_video_id

    @property
    def queued_count(self) -> int:
        return self._queue.qsize()

    def get_status_map(self) -> dict[str, JobStatus]:
        return {vid: st.status for vid, st in self._job_states.items()}

    def get_song_status(self, video_id: str) -> SongStatusResponse:
        if cache_manager.is_cached(video_id):
            has_vocals = cache_manager.get_vocals_path(video_id) is not None
            return SongStatusResponse(
                video_id=video_id,
                status=JobStatus.READY,
                progress=100,
                message="HD AI Siap",
                is_cached=True,
                instrumental_url=f"/api/songs/{video_id}/stream/instrumental",
                vocals_url=f"/api/songs/{video_id}/stream/vocals" if has_vocals else None,
                lyrics_url=f"/api/songs/{video_id}/lyrics",
            )

        if video_id in self._job_states:
            return self._job_states[video_id]

        return SongStatusResponse(
            video_id=video_id,
            status=JobStatus.NOT_CACHED,
            progress=0,
            message="Belum ada di cache",
            is_cached=False,
        )

    async def enqueue(self, job: AIJobRequest) -> None:
        if cache_manager.is_cached(job.video_id):
            return
        existing = self._job_states.get(job.video_id)
        if existing and existing.status in (
            JobStatus.QUEUED,
            JobStatus.DOWNLOADING,
            JobStatus.SEPARATING,
            JobStatus.TRANSCRIBING,
        ):
            return

        status = SongStatusResponse(
            video_id=job.video_id,
            status=JobStatus.QUEUED,
            progress=0,
            message="Menunggu antrean GPU...",
            is_cached=False,
        )
        self._job_states[job.video_id] = status
        await self._queue.put(job)
        await ws_manager.broadcast("ai_job_progress", status.model_dump(mode="json"))

    async def _update_progress(self, video_id: str, status: JobStatus, progress: int, message: str) -> None:
        state = SongStatusResponse(
            video_id=video_id,
            status=status,
            progress=progress,
            message=message,
            is_cached=False,
        )
        self._job_states[video_id] = state
        await ws_manager.broadcast("ai_job_progress", state.model_dump(mode="json"))

    async def _worker_loop(self) -> None:
        while True:
            job = await self._queue.get()
            self._active_video_id = job.video_id
            try:
                if settings.use_placeholder_ai:
                    await self._run_placeholder_pipeline(job)
                else:
                    await self._run_real_gpu_pipeline(job)
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                logger.exception("AI job failed for video_id=%s", job.video_id)
                self._job_states[job.video_id] = SongStatusResponse(
                    video_id=job.video_id,
                    status=JobStatus.FAILED,
                    progress=0,
                    message=str(exc),
                    is_cached=False,
                )
                await ws_manager.broadcast(
                    "ai_job_failed",
                    {"video_id": job.video_id, "error": str(exc)},
                )
            finally:
                self._active_video_id = None
                self._cleanup_vram()
                self._queue.task_done()

    async def _run_placeholder_pipeline(self, job: AIJobRequest) -> None:
        """Simulates Smart Caching stages so TV & Web Remote can be tested before AI models are wired."""
        logger.info("[Placeholder AI] Starting simulated job for %s (%s)", job.title, job.video_id)
        await self._update_progress(job.video_id, JobStatus.DOWNLOADING, 20, "Mengunduh audio dari YouTube...")
        await asyncio.sleep(1.5)

        await self._update_progress(job.video_id, JobStatus.SEPARATING, 60, "Memisahkan vokal dengan AI (simulasi)...")
        await asyncio.sleep(2.0)

        await self._update_progress(job.video_id, JobStatus.TRANSCRIBING, 85, "Menyelaraskan lirik...")
        await asyncio.sleep(1.0)

        self._job_states[job.video_id] = SongStatusResponse(
            video_id=job.video_id,
            status=JobStatus.READY,
            progress=100,
            message="HD AI Siap (Placeholder Mode)",
            is_cached=False,
            lyrics_url=f"/api/songs/{job.video_id}/lyrics",
        )
        await queue_manager.mark_song_ready(job.video_id)
        await ws_manager.broadcast(
            "ai_job_completed",
            {
                "video_id": job.video_id,
                "title": job.title,
                "instrumental_url": f"/api/songs/{job.video_id}/stream/instrumental",
                "vocals_url": None,
                "lyrics_url": f"/api/songs/{job.video_id}/lyrics",
                "placeholder": True,
            },
        )
        logger.info("[Placeholder AI] Completed simulated job for %s", job.video_id)

    async def _run_real_gpu_pipeline(self, job: AIJobRequest) -> None:
        """
        Real GPU pipeline for RTX 3050 4GB VRAM:
        1. yt-dlp download audio-only into cache/<video_id>/
        2. Demucs (htdemucs --two-stems=vocals) on CUDA
        3. Fetch LRCLIB lyrics, fallback to faster-whisper on vocals stem
        4. Save metadata & lyrics, clean source audio, emit ai_job_completed
        """
        song_dir = cache_manager.song_dir(job.video_id)
        song_dir.mkdir(parents=True, exist_ok=True)
        source_audio = None

        try:
            logger.info("[Real AI] Starting job for %s (%s)", job.title, job.video_id)
            await self._update_progress(
                job.video_id,
                JobStatus.DOWNLOADING,
                15,
                "Mengunduh audio dari YouTube...",
            )
            source_audio = await download_youtube_audio(job.video_id, song_dir)

            await self._update_progress(
                job.video_id,
                JobStatus.SEPARATING,
                50,
                "Memisahkan vokal dengan AI (CUDA)...",
            )
            _inst_path, vocals_path = await separate_vocals(source_audio, song_dir)

            await self._update_progress(
                job.video_id,
                JobStatus.TRANSCRIBING,
                85,
                "Mengambil & menyelaraskan lirik...",
            )
            lyrics = await fetch_lrclib_lyrics(
                video_id=job.video_id,
                title=job.title,
                artist=job.artist,
                duration_seconds=job.duration_seconds,
            )
            if lyrics is None or not lyrics.lines:
                try:
                    lyrics = await transcribe_with_whisper(vocals_path, job.video_id)
                except Exception as whisper_exc:
                    logger.warning(
                        "faster-whisper fallback failed for %s: %s",
                        job.video_id,
                        whisper_exc,
                    )
                    lyrics = LyricsResponse(
                        video_id=job.video_id,
                        source="none",
                        synced=False,
                        lines=[],
                    )

            is_active = (
                queue_manager.current_song is not None
                and queue_manager.current_song.video_id == job.video_id
            )
            cache_manager.save_lyrics(lyrics)
            cache_manager.save_metadata(
                CachedSongItem(
                    video_id=job.video_id,
                    title=job.title,
                    artist=job.artist,
                    duration_seconds=job.duration_seconds,
                    thumbnail_url=job.thumbnail_url
                    or f"https://i.ytimg.com/vi/{job.video_id}/hqdefault.jpg",
                    has_vocals_stem=vocals_path.is_file(),
                    lyrics_source=lyrics.source,
                    lyric_offset_ms=queue_manager.playback.lyric_offset_ms if is_active else 0,
                    pitch_semitones=queue_manager.playback.pitch_semitones if is_active else 0,
                    created_at=cache_manager.now_utc(),
                )
            )

            self._job_states[job.video_id] = SongStatusResponse(
                video_id=job.video_id,
                status=JobStatus.READY,
                progress=100,
                message="HD AI Siap",
                is_cached=True,
                instrumental_url=f"/api/songs/{job.video_id}/stream/instrumental",
                vocals_url=f"/api/songs/{job.video_id}/stream/vocals"
                if vocals_path.is_file()
                else None,
                lyrics_url=f"/api/songs/{job.video_id}/lyrics",
            )
            await queue_manager.mark_song_ready(job.video_id, lyrics_source=lyrics.source)
            await ws_manager.broadcast(
                "ai_job_completed",
                {
                    "video_id": job.video_id,
                    "title": job.title,
                    "instrumental_url": f"/api/songs/{job.video_id}/stream/instrumental",
                    "vocals_url": f"/api/songs/{job.video_id}/stream/vocals"
                    if vocals_path.is_file()
                    else None,
                    "lyrics_url": f"/api/songs/{job.video_id}/lyrics",
                },
            )
            logger.info(
                "[Real AI] Completed job for %s (lyrics_source=%s)",
                job.video_id,
                lyrics.source,
            )
        finally:
            if source_audio and source_audio.is_file():
                source_audio.unlink(missing_ok=True)

    @staticmethod
    def _cleanup_vram() -> None:
        gc.collect()
        try:
            import torch  # type: ignore

            if torch.cuda.is_available():
                torch.cuda.empty_cache()
        except ImportError:
            pass


ai_worker = AIWorkerService()
