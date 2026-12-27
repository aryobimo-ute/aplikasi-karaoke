"""REST API endpoints matching docs/API_CONTRACT.md."""

from fastapi import APIRouter, HTTPException, Query, status
from fastapi.responses import FileResponse
import asyncio

from app.config import settings
from app.models import (
    CacheListResponse,
    HealthResponse,
    LyricsResponse,
    PlaybackState,
    PlayerControlRequest,
    QueueAddRequest,
    QueueItem,
    QueueReorderRequest,
    QueueStateResponse,
    SearchResponse,
    SongStatusResponse,
)
from app.services.ai_worker import AIJobRequest, ai_worker, detect_cuda_info
from app.services.cache_manager import cache_manager
from app.services.lyrics_service import fetch_lrclib_lyrics
from app.services.queue_manager import queue_manager
from app.services.ws_manager import ws_manager
from app.services.youtube_service import search_youtube

router = APIRouter(prefix="/api", tags=["karaoke"])


@router.get("/health", response_model=HealthResponse)
async def get_health() -> HealthResponse:
    cuda_available, gpu_name = detect_cuda_info()
    return HealthResponse(
        status="ok",
        service="karaoke-backend-worker",
        version=settings.app_version,
        cuda_available=cuda_available,
        gpu_name=gpu_name,
        active_job=ai_worker.active_video_id,
        queued_jobs=ai_worker.queued_count,
    )


@router.get("/search", response_model=SearchResponse)
async def search_songs(
    q: str = Query(..., min_length=1, description="Kata kunci pencarian YouTube"),
    limit: int = Query(15, ge=1, le=30),
) -> SearchResponse:
    try:
        results = await search_youtube(
            query=q,
            limit=limit,
            job_status_lookup=ai_worker.get_status_map(),
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Gagal mencari di YouTube: {exc}",
        ) from exc
    return SearchResponse(query=q, results=results)


@router.get("/cache", response_model=CacheListResponse)
async def list_cache() -> CacheListResponse:
    return CacheListResponse(items=cache_manager.list_cached_songs())


@router.delete("/cache/{video_id}", status_code=status.HTTP_200_OK)
async def delete_cache_item(video_id: str) -> dict[str, bool | str]:
    folder = cache_manager.song_dir(video_id)
    if not folder.exists():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Cache tidak ditemukan")

    was_playing = await queue_manager.handle_cache_deleted(video_id)
    await ws_manager.broadcast("cache_updated", {"deleted_video_id": video_id})

    # Give TV ExoPlayer a brief moment to close open HTTP stream handles on Windows
    if was_playing:
        await asyncio.sleep(0.45)

    deleted = await asyncio.to_thread(cache_manager.delete_cache, video_id)
    if not deleted:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Cache tidak ditemukan")
    return {"deleted": True, "video_id": video_id}


@router.get("/songs/{video_id}/status", response_model=SongStatusResponse)
async def get_song_status(video_id: str) -> SongStatusResponse:
    return ai_worker.get_song_status(video_id)


@router.get("/songs/{video_id}/stream/instrumental")
async def stream_instrumental(video_id: str) -> FileResponse:
    path = cache_manager.get_instrumental_path(video_id)
    if path is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="File instrumental HD AI belum tersedia di cache",
        )
    return FileResponse(path=path, filename=path.name)


@router.get("/songs/{video_id}/stream/vocals")
async def stream_vocals(video_id: str) -> FileResponse:
    path = cache_manager.get_vocals_path(video_id)
    if path is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Stem vokal tidak tersedia di cache",
        )
    return FileResponse(path=path, filename=path.name)


@router.get("/songs/{video_id}/lyrics", response_model=LyricsResponse)
async def get_song_lyrics(
    video_id: str,
    title: str | None = Query(None, description="Opsional: judul lagu untuk lookup LRCLIB instan"),
    artist: str | None = Query(None, description="Opsional: nama artis untuk lookup LRCLIB instan"),
) -> LyricsResponse:
    cached = cache_manager.get_lyrics(video_id)
    if cached.lines:
        return cached

    lookup_title = title
    lookup_artist = artist or ""
    duration = 0

    if not lookup_title:
        if queue_manager.current_song and queue_manager.current_song.video_id == video_id:
            lookup_title = queue_manager.current_song.title
            lookup_artist = queue_manager.current_song.artist
            duration = queue_manager.current_song.duration_seconds
        else:
            for item in queue_manager.queue:
                if item.video_id == video_id:
                    lookup_title = item.title
                    lookup_artist = item.artist
                    duration = item.duration_seconds
                    break

    if lookup_title:
        live_lyrics = await fetch_lrclib_lyrics(
            video_id=video_id,
            title=lookup_title,
            artist=lookup_artist,
            duration_seconds=duration,
        )
        if live_lyrics and live_lyrics.lines:
            return live_lyrics

    return cached


@router.get("/queue", response_model=QueueStateResponse)
async def get_queue() -> QueueStateResponse:
    return queue_manager.get_state()


@router.post("/queue", response_model=QueueItem, status_code=status.HTTP_201_CREATED)
async def add_to_queue(req: QueueAddRequest) -> QueueItem:
    item = await queue_manager.add_song(req)
    if not item.is_cached:
        await ai_worker.enqueue(
            AIJobRequest(
                video_id=req.video_id,
                title=req.title,
                artist=req.artist,
                thumbnail_url=req.thumbnail_url,
                duration_seconds=req.duration_seconds,
            )
        )
    return item


@router.delete("/queue/{item_id}")
async def remove_from_queue(item_id: str) -> dict[str, bool | str]:
    removed = await queue_manager.remove_song(item_id)
    if not removed:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Item antrean tidak ditemukan")
    return {"removed": True, "item_id": item_id}


@router.post("/queue/reorder", response_model=list[QueueItem])
async def reorder_queue(req: QueueReorderRequest) -> list[QueueItem]:
    return await queue_manager.reorder_queue(req.item_ids)


@router.post("/player/control", response_model=PlaybackState)
async def control_player(cmd: PlayerControlRequest) -> PlaybackState:
    return await queue_manager.apply_control(cmd)
