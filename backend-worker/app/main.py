"""FastAPI entry point for KaraokeTV Hybrid Backend Worker."""

import logging
import time
from contextlib import asynccontextmanager
from typing import AsyncIterator

from fastapi import FastAPI, Query, WebSocket, WebSocketDisconnect
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from app.config import settings
from app.models import PlayerControlRequest
from app.routers.api import router as api_router
from app.services.ai_worker import ai_worker
from app.services.queue_manager import queue_manager
from app.services.ws_manager import ws_manager

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s | %(levelname)s | %(name)s | %(message)s",
)
logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(_app: FastAPI) -> AsyncIterator[None]:
    ai_worker.start()
    yield
    await ai_worker.stop()


app = FastAPI(
    title=settings.app_name,
    version=settings.app_version,
    lifespan=lifespan,
)

# Allow LAN clients (Android TV & Web Remote browsers)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(api_router)


@app.websocket("/ws")
async def websocket_endpoint(
    websocket: WebSocket,
    client_type: str = Query("remote"),
) -> None:
    await ws_manager.connect(websocket, client_type=client_type)
    try:
        # Send current queue & playback state immediately on connect
        await ws_manager.send_personal(
            websocket,
            "state_sync",
            queue_manager.get_state().model_dump(mode="json"),
        )

        while True:
            payload = await websocket.receive_json()
            event = payload.get("event")
            data = payload.get("data") or {}

            if event == "player_command":
                cmd = PlayerControlRequest(**data)
                await queue_manager.apply_control(cmd)
            elif event == "tv_playback_report":
                # Avoid letting stale TV reports overwrite just-issued remote commands
                now = time.monotonic()
                recently_played = (now - queue_manager.last_play_control_at) < 1.2
                recently_sought = (now - queue_manager.last_seek_control_at) < 1.5
                recently_configured = (now - queue_manager.last_settings_control_at) < 1.5

                if "is_playing" in data and not recently_played:
                    queue_manager.playback.is_playing = bool(data["is_playing"])
                if "position_ms" in data and not recently_sought:
                    queue_manager.playback.position_ms = max(0, int(data["position_ms"]))
                if "duration_ms" in data:
                    queue_manager.playback.duration_ms = max(0, int(data["duration_ms"]))
                if "lyrics_source" in data and data["lyrics_source"]:
                    queue_manager.playback.lyrics_source = str(data["lyrics_source"])
                if data.get("lyric_mode") in ("sweep", "sync", "full_scroll") and not recently_configured:
                    queue_manager.playback.lyric_mode = data["lyric_mode"]
                if "vocal_guide_volume" in data and data["vocal_guide_volume"] is not None and not recently_configured:
                    queue_manager.playback.vocal_guide_volume = max(0.0, min(1.0, float(data["vocal_guide_volume"])))
                await queue_manager.broadcast_playback()
            else:
                logger.debug("Unhandled WS event from %s: %s", client_type, event)
    except WebSocketDisconnect:
        ws_manager.disconnect(websocket)
    except Exception as exc:
        logger.warning("WebSocket error (%s): %s", client_type, exc)
        ws_manager.disconnect(websocket)


@app.get("/", include_in_schema=False)
async def serve_web_remote_root():
    index_file = settings.web_remote_dir / "index.html"
    if index_file.is_file():
        return FileResponse(
            index_file,
            headers={"Cache-Control": "no-store, no-cache, must-revalidate, max-age=0"},
        )
    return JSONResponse(
        {
            "message": "KaraokeTV Backend Worker aktif. Web Remote belum tersedia.",
            "docs": "/docs",
        }
    )


if settings.web_remote_dir.exists():
    class NoCacheStaticFiles(StaticFiles):
        async def get_response(self, path: str, scope):
            response = await super().get_response(path, scope)
            response.headers["Cache-Control"] = "no-store, no-cache, must-revalidate, max-age=0"
            return response

    app.mount(
        "/remote-assets",
        NoCacheStaticFiles(directory=str(settings.web_remote_dir)),
        name="web-remote-assets",
    )
