"""YouTube search service powered by yt-dlp (metadata only, no download)."""

import asyncio
import logging
from typing import Any

from yt_dlp import YoutubeDL

from app.models import JobStatus, SearchResultItem
from app.services.cache_manager import cache_manager
from app.utils.text_cleaner import clean_youtube_title

logger = logging.getLogger(__name__)


def _sync_search_youtube(query: str, limit: int) -> list[dict[str, Any]]:
    ydl_opts: dict[str, Any] = {
        "quiet": True,
        "no_warnings": True,
        "extract_flat": True,
        "skip_download": True,
        "default_search": f"ytsearch{limit}",
    }
    with YoutubeDL(ydl_opts) as ydl:
        info = ydl.extract_info(f"ytsearch{limit}:{query}", download=False)
        return list(info.get("entries") or []) if info else []


async def search_youtube(
    query: str,
    limit: int = 15,
    job_status_lookup: dict[str, JobStatus] | None = None,
) -> list[SearchResultItem]:
    """Search YouTube asynchronously and return cleaned metadata items."""
    try:
        entries = await asyncio.to_thread(_sync_search_youtube, query, limit)
    except Exception as exc:
        logger.error("YouTube search failed for query=%r: %s", query, exc)
        raise

    results: list[SearchResultItem] = []
    for entry in entries:
        video_id = entry.get("id")
        if not video_id:
            continue
        raw_title = entry.get("title") or "Untitled"
        channel = entry.get("channel") or entry.get("uploader") or "Unknown Artist"
        clean_title, artist = clean_youtube_title(raw_title, fallback_channel=channel)

        thumbnails = entry.get("thumbnails") or []
        thumb_url = (
            thumbnails[-1].get("url")
            if thumbnails and isinstance(thumbnails[-1], dict)
            else f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"
        )

        is_cached = cache_manager.is_cached(video_id)
        status = JobStatus.READY if is_cached else JobStatus.NOT_CACHED
        if not is_cached and job_status_lookup and video_id in job_status_lookup:
            status = job_status_lookup[video_id]

        results.append(
            SearchResultItem(
                video_id=video_id,
                title=clean_title,
                artist=artist,
                original_title=raw_title,
                channel=channel,
                duration_seconds=int(entry.get("duration") or 0),
                thumbnail_url=thumb_url,
                is_cached=is_cached,
                job_status=status,
            )
        )
    return results
