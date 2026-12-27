"""Utilities for cleaning YouTube video titles into clean song & artist metadata."""

import re

# Common YouTube noise patterns (case-insensitive)
_NOISE_PATTERNS = [
    r"\(\s*official\s*(music\s*)?video\s*\)",
    r"\[\s*official\s*(music\s*)?video\s*\]",
    r"\(\s*official\s*lyric\s*video\s*\)",
    r"\[\s*official\s*lyric\s*video\s*\]",
    r"\(\s*official\s*audio\s*\)",
    r"\[\s*official\s*audio\s*\]",
    r"\(\s*lyric\s*video\s*\)",
    r"\[\s*lyric\s*video\s*\]",
    r"\(\s*lyrics?\s*\)",
    r"\[\s*lyrics?\s*\]",
    r"\(\s*lirik(\s+lagu)?\s*\)",
    r"\[\s*lirik(\s+lagu)?\s*\]",
    r"\(\s*audio\s*\)",
    r"\[\s*audio\s*\]",
    r"\(\s*karaoke\s*\)",
    r"\[\s*karaoke\s*\]",
    r"\(\s*cover\s*\)",
    r"\[\s*cover\s*\]",
    r"\(\s*m/?v\s*\)",
    r"\[\s*m/?v\s*\]",
    r"\(\s*music\s*video\s*\)",
    r"\[\s*music\s*video\s*\]",
    r"\(\s*live(\s+at\s+[^)]+)?\s*\)",
    r"\[\s*4k\s*\]|\(\s*4k\s*\)",
    r"\[\s*hd\s*\]|\(\s*hd\s*\)",
    r"\b(official\s+(music\s+)?video|official\s+audio|lyric\s+video)\b",
]

_COMPILED_NOISE = [re.compile(p, re.IGNORECASE) for p in _NOISE_PATTERNS]
_MULTI_SPACE = re.compile(r"\s{2,}")
_TRAILING_SEPARATORS = re.compile(r"[\s\-|•:]+$")


def clean_youtube_title(raw_title: str, fallback_channel: str = "Unknown Artist") -> tuple[str, str]:
    """
    Remove YouTube suffixes like '(Official Video)' and extract (title, artist).

    Returns:
        Tuple of (clean_title, artist).
    """
    cleaned = raw_title.strip()
    for pattern in _COMPILED_NOISE:
        cleaned = pattern.sub("", cleaned)

    cleaned = _MULTI_SPACE.sub(" ", cleaned).strip()
    cleaned = _TRAILING_SEPARATORS.sub("", cleaned).strip()

    # Strip trailing taglines after '~', '|', or '//'
    cleaned = re.split(r"\s*[~|]\s*|\s*//\s*", cleaned, maxsplit=1)[0].strip()

    # Try splitting "Artist - Song Title" (ignore extra lyric snippets after a second ' - ')
    if " - " in cleaned:
        parts = [p.strip() for p in cleaned.split(" - ") if p.strip()]
        if len(parts) >= 2:
            left, right = parts[0], parts[1]
            # If right part looks like a long lyric snippet (> 5 words) and there are only 2 parts,
            # keep left as clean title and use channel as artist
            if len(parts) == 2 and len(right.split()) > 5:
                cleaned = left
            else:
                return right, left

    clean_channel = re.sub(r"\s*-\s*Topic$", "", fallback_channel, flags=re.IGNORECASE).strip()
    clean_channel = re.sub(r"\s*VEVO$", "", clean_channel, flags=re.IGNORECASE).strip()
    return cleaned or raw_title.strip(), clean_channel or "Unknown Artist"
