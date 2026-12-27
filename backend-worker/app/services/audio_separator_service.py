"""YouTube audio download (yt-dlp) and CUDA vocal separation (Demucs htdemucs)."""

import asyncio
import logging
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

from yt_dlp import YoutubeDL

from app.config import settings

logger = logging.getLogger(__name__)


def _sync_download_audio(video_id: str, target_dir: Path) -> Path:
    """Download best audio-only stream from YouTube to target_dir/source.<ext>."""
    target_dir.mkdir(parents=True, exist_ok=True)
    # Remove stale source files if any
    for old in target_dir.glob("source.*"):
        old.unlink(missing_ok=True)

    url = f"https://www.youtube.com/watch?v={video_id}"
    ydl_opts: dict[str, Any] = {
        "format": "bestaudio/best",
        "outtmpl": str(target_dir / "source.%(ext)s"),
        "noplaylist": True,
        "quiet": True,
        "no_warnings": True,
    }
    with YoutubeDL(ydl_opts) as ydl:
        info = ydl.extract_info(url, download=True)
        downloaded = Path(ydl.prepare_filename(info))

    if not downloaded.is_file():
        candidates = list(target_dir.glob("source.*"))
        if not candidates:
            raise FileNotFoundError(f"Audio hasil download tidak ditemukan untuk {video_id}")
        downloaded = candidates[0]

    return downloaded


async def download_youtube_audio(video_id: str, target_dir: Path) -> Path:
    """Asynchronously download audio from YouTube."""
    return await asyncio.to_thread(_sync_download_audio, video_id, target_dir)


def _has_cuda() -> bool:
    try:
        import torch  # type: ignore

        return bool(torch.cuda.is_available())
    except ImportError:
        return False


def _sync_separate_demucs(source_audio: Path, target_dir: Path) -> tuple[Path, Path]:
    """
    Separate source_audio into (instrumental_path, vocals_path) using Demucs in a subprocess.

    Running Demucs in a subprocess guarantees 100% CUDA VRAM release on exit,
    preventing OOM across consecutive songs on 4GB VRAM (RTX 3050).
    """
    tmp_out = target_dir / "_demucs_tmp"
    if tmp_out.exists():
        shutil.rmtree(tmp_out, ignore_errors=True)
    tmp_out.mkdir(parents=True, exist_ok=True)

    device = "cuda" if _has_cuda() else "cpu"
    model_name = settings.ai_model_engine or "htdemucs"

    cmd = [
        sys.executable,
        "-m",
        "demucs",
        "-n",
        model_name,
        "--two-stems=vocals",
        "--device",
        device,
        "--segment",
        "7",  # Keeps peak VRAM well within 4GB on RTX 3050
        "--mp3",
        "--mp3-bitrate",
        "192",
        "-o",
        str(tmp_out),
        str(source_audio),
    ]

    logger.info("Running Demucs (%s on %s) for %s", model_name, device, source_audio.name)
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        err_msg = (proc.stderr or proc.stdout or "Unknown Demucs error").strip()
        raise RuntimeError(f"Demucs gagal (exit {proc.returncode}): {err_msg[-500:]}")

    # Demucs output layout: <tmp_out>/<model_name>/<source_stem>/{vocals,no_vocals}.{mp3,wav}
    stem_dir = tmp_out / model_name / source_audio.stem
    vocals_src = next(stem_dir.glob("vocals.*"), None)
    inst_src = next(stem_dir.glob("no_vocals.*"), None)
    if not vocals_src or not inst_src:
        raise FileNotFoundError(f"Output stem Demucs tidak ditemukan di {stem_dir}")

    inst_dest = target_dir / f"instrumental{inst_src.suffix}"
    vocals_dest = target_dir / f"vocals{vocals_src.suffix}"

    inst_dest.unlink(missing_ok=True)
    vocals_dest.unlink(missing_ok=True)
    shutil.move(str(inst_src), str(inst_dest))
    shutil.move(str(vocals_src), str(vocals_dest))

    shutil.rmtree(tmp_out, ignore_errors=True)
    return inst_dest, vocals_dest


async def separate_vocals(source_audio: Path, target_dir: Path) -> tuple[Path, Path]:
    """Asynchronously separate vocals and instrumental stems."""
    return await asyncio.to_thread(_sync_separate_demucs, source_audio, target_dir)
