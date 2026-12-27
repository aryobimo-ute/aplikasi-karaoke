"""Application configuration loaded from environment variables."""

from pathlib import Path
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime settings for the KaraokeTV backend worker."""

    app_name: str = "KaraokeTV Hybrid Backend Worker"
    app_version: str = "0.1.0"
    host: str = "0.0.0.0"
    port: int = 8000
    debug: bool = True

    base_dir: Path = Path(__file__).resolve().parent.parent
    cache_dir: Path = Path(__file__).resolve().parent.parent / "cache"
    web_remote_dir: Path = Path(__file__).resolve().parent.parent.parent / "web-remote"

    # AI / GPU settings
    use_placeholder_ai: bool = False
    ai_model_engine: str = "htdemucs"
    whisper_model_size: str = "small"
    whisper_compute_type: str = "int8"
    whisper_language: str = "auto"

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )


settings = Settings()
settings.cache_dir.mkdir(parents=True, exist_ok=True)
