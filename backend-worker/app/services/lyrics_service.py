"""Lyrics retrieval via LRCLIB public API with faster-whisper fallback."""

import asyncio
import gc
import logging
import re
from pathlib import Path
from typing import Optional

import httpx

from app.config import settings
from app.models import LyricLine, LyricsResponse, LyricWord

logger = logging.getLogger(__name__)

_LRC_TIME_RE = re.compile(r"\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?\]")
_LRCLIB_HEADERS = {"User-Agent": "KaraokeTV-Hybrid/0.1.0 (local-lan-karaoke)"}


def parse_lrc(lrc_text: str) -> list[LyricLine]:
    """Parse LRC timestamped text into sorted LyricLine objects."""
    raw_entries: list[tuple[int, str]] = []

    for raw_line in lrc_text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        matches = list(_LRC_TIME_RE.finditer(line))
        if not matches:
            continue
        text = _LRC_TIME_RE.sub("", line).strip()
        if not text:
            continue

        for match in matches:
            minutes = int(match.group(1))
            seconds = int(match.group(2))
            frac_str = match.group(3) or "0"
            # Normalize centiseconds (.xx) or milliseconds (.xxx) to ms
            if len(frac_str) == 1:
                ms = int(frac_str) * 100
            elif len(frac_str) == 2:
                ms = int(frac_str) * 10
            else:
                ms = int(frac_str[:3])

            start_ms = (minutes * 60 + seconds) * 1000 + ms
            raw_entries.append((start_ms, text))

    raw_entries.sort(key=lambda item: item[0])

    lines: list[LyricLine] = []
    for idx, (start_ms, text) in enumerate(raw_entries):
        if idx + 1 < len(raw_entries):
            end_ms = max(start_ms + 500, raw_entries[idx + 1][0])
        else:
            end_ms = start_ms + 4000
        lines.append(LyricLine(start_ms=start_ms, end_ms=end_ms, text=text, words=[]))
    return lines


def _tokenize(text: str) -> set[str]:
    return set(re.findall(r"[a-z0-9]+", (text or "").lower()))


def _token_similarity(a: set[str], b: set[str]) -> float:
    if not a or not b:
        return 0.0
    inter = len(a & b)
    if inter == 0:
        return 0.0
    return (inter / len(a) + inter / len(b)) / 2.0


def _score_lrclib_candidate(
    candidate: dict,
    title: str,
    artist: str,
    duration_seconds: int,
) -> float:
    """
    Score an LRCLIB search candidate by validating track/artist match in both
    normal (title, artist) and swapped (artist, title) orientations.
    Returns -1.0 if candidate does not sufficiently match the requested song.
    """
    if not isinstance(candidate, dict) or not candidate.get("syncedLyrics"):
        return -1.0

    cand_track_tokens = _tokenize(candidate.get("trackName") or candidate.get("name") or "")
    cand_artist_tokens = _tokenize(candidate.get("artistName") or "")
    if not cand_track_tokens:
        return -1.0

    title_tokens = _tokenize(title)
    clean_artist = "" if artist.strip().lower() == "unknown artist" else artist
    artist_tokens = _tokenize(clean_artist)

    # Normal orientation: title -> trackName, artist -> artistName
    t_sim_norm = _token_similarity(title_tokens, cand_track_tokens)
    a_sim_norm = _token_similarity(artist_tokens, cand_artist_tokens) if artist_tokens else 0.0

    # Swapped orientation (in case YouTube title had "Song - Artist" instead of "Artist - Song")
    t_sim_swap = _token_similarity(artist_tokens, cand_track_tokens) if artist_tokens else 0.0
    a_sim_swap = _token_similarity(title_tokens, cand_artist_tokens)

    if (t_sim_swap * 2.0 + a_sim_swap) > (t_sim_norm * 2.0 + a_sim_norm):
        best_title_sim, best_artist_sim = t_sim_swap, a_sim_swap
    else:
        best_title_sim, best_artist_sim = t_sim_norm, a_sim_norm

    # Reject unrelated songs (e.g., matching only on artist name or duration)
    if best_title_sim < 0.5:
        return -1.0
    if artist_tokens and best_artist_sim == 0.0 and best_title_sim < 0.8:
        return -1.0

    score = best_title_sim * 3.0 + best_artist_sim * 1.5
    if duration_seconds > 0 and candidate.get("duration"):
        diff = abs(int(candidate["duration"]) - duration_seconds)
        score -= min(diff, 60) / 60.0 * 0.5
    return score


def _pick_best_lrclib_candidate(
    candidates: list[dict],
    title: str,
    artist: str,
    duration_seconds: int,
) -> Optional[str]:
    best_score = -1.0
    best_synced: Optional[str] = None
    for cand in candidates:
        score = _score_lrclib_candidate(cand, title, artist, duration_seconds)
        if score > best_score:
            best_score = score
            best_synced = cand.get("syncedLyrics")
    return best_synced


async def fetch_lrclib_lyrics(
    video_id: str,
    title: str,
    artist: str,
    duration_seconds: int = 0,
) -> Optional[LyricsResponse]:
    """Query LRCLIB public API for synced .lrc lyrics (normal + swapped artist/title)."""
    try:
        async with httpx.AsyncClient(timeout=10.0, headers=_LRCLIB_HEADERS) as client:
            clean_artist = "" if artist.strip().lower() == "unknown artist" else artist.strip()
            get_attempts: list[tuple[str, str]] = [(title.strip(), clean_artist)]
            if clean_artist:
                get_attempts.append((clean_artist, title.strip()))

            for track_q, artist_q in get_attempts:
                if not track_q:
                    continue
                params: dict[str, str | int] = {"track_name": track_q, "artist_name": artist_q}
                if duration_seconds > 0:
                    params["duration"] = duration_seconds
                resp = await client.get("https://lrclib.net/api/get", params=params)
                if resp.status_code == 200:
                    data = resp.json()
                    synced = data.get("syncedLyrics")
                    if synced:
                        lines = parse_lrc(synced)
                        if lines:
                            return LyricsResponse(
                                video_id=video_id,
                                source="lrclib",
                                synced=True,
                                lines=lines,
                            )

            # Fallback search: try artist+title, title+artist, title only, and artist only (swapped)
            search_queries = [
                f"{clean_artist} {title}".strip(),
                f"{title} {clean_artist}".strip(),
                title.strip(),
                clean_artist,
            ]
            seen: set[str] = set()
            all_candidates: list[dict] = []
            for search_q in search_queries:
                if not search_q or search_q in seen:
                    continue
                seen.add(search_q)
                search_resp = await client.get("https://lrclib.net/api/search", params={"q": search_q})
                if search_resp.status_code == 200:
                    candidates = search_resp.json()
                    if isinstance(candidates, list):
                        all_candidates.extend(candidates)

            best_synced = _pick_best_lrclib_candidate(
                all_candidates, title=title, artist=artist, duration_seconds=duration_seconds
            )
            if best_synced:
                lines = parse_lrc(best_synced)
                if lines:
                    return LyricsResponse(
                        video_id=video_id,
                        source="lrclib",
                        synced=True,
                        lines=lines,
                    )
    except Exception as exc:
        logger.warning("LRCLIB lookup failed for %s - %s: %s", artist, title, exc)

    return None


def _is_hallucinated_text(text: str) -> bool:
    """Filter out non-Latin/Pinyin script hallucinations or repetitive looping artifacts."""
    if not text:
        return True
    # Reject CJK / Cyrillic / Arabic / Korean / Thai / Pinyin tone-marked characters
    if re.search(
        r"[\u0400-\u04FF\u0600-\u06FF\u0E00-\u0E7F\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF"
        r"\u0100-\u024F\u1E00-\u1EFF]",
        text,
    ):
        return True
    words = text.lower().split()
    if len(words) >= 3 and len(set(words)) == 1:
        return True
    return False


def _sync_whisper_transcribe(vocals_path: Path, video_id: str) -> LyricsResponse:
    """Run faster-whisper synchronously on separated vocals stem."""
    try:
        from faster_whisper import WhisperModel  # type: ignore
    except ImportError as exc:
        raise RuntimeError("faster-whisper belum terinstall. Jalankan pip install faster-whisper") from exc

    use_cuda = False
    try:
        import torch  # type: ignore

        use_cuda = torch.cuda.is_available()
    except ImportError:
        pass

    device = "cuda" if use_cuda else "cpu"
    compute_type = settings.whisper_compute_type if use_cuda else "int8"
    lang_cfg = (settings.whisper_language or "").strip().lower()
    language = None if not lang_cfg or lang_cfg == "auto" else lang_cfg

    logger.info(
        "Running faster-whisper (%s, device=%s, compute=%s, lang=%s) on %s",
        settings.whisper_model_size,
        device,
        compute_type,
        language or "auto",
        vocals_path.name,
    )

    model = WhisperModel(
        settings.whisper_model_size,
        device=device,
        compute_type=compute_type,
    )
    try:
        segments, _info = model.transcribe(
            str(vocals_path),
            language=language,
            word_timestamps=True,
            vad_filter=True,
            condition_on_previous_text=False,
            no_speech_threshold=0.6,
            compression_ratio_threshold=2.4,
            log_prob_threshold=-1.0,
        )
        lines: list[LyricLine] = []
        for seg in segments:
            text = (seg.text or "").strip()
            if _is_hallucinated_text(text):
                continue
            words: list[LyricWord] = []
            if seg.words:
                for w in seg.words:
                    w_text = (w.word or "").strip()
                    if w_text:
                        words.append(
                            LyricWord(
                                start_ms=int(w.start * 1000),
                                end_ms=int(w.end * 1000),
                                word=w_text,
                            )
                        )
            lines.append(
                LyricLine(
                    start_ms=int(seg.start * 1000),
                    end_ms=int(seg.end * 1000),
                    text=text,
                    words=words,
                )
            )
        return LyricsResponse(
            video_id=video_id,
            source="faster-whisper",
            synced=len(lines) > 0,
            lines=lines,
        )
    finally:
        del model
        gc.collect()
        try:
            import torch  # type: ignore

            if torch.cuda.is_available():
                torch.cuda.empty_cache()
        except ImportError:
            pass


async def transcribe_with_whisper(vocals_path: Path, video_id: str) -> LyricsResponse:
    """Async wrapper for faster-whisper transcription."""
    return await asyncio.to_thread(_sync_whisper_transcribe, vocals_path, video_id)
