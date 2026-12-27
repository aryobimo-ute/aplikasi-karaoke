"""WebSocket connection manager for TV App and Web Remote clients."""

import logging
from dataclasses import dataclass
from typing import Any
from fastapi import WebSocket

logger = logging.getLogger(__name__)


@dataclass
class ClientConnection:
    websocket: WebSocket
    client_type: str  # "tv" or "remote"


class WebSocketManager:
    """Manages active WebSocket connections and broadcasts events."""

    def __init__(self) -> None:
        self._connections: list[ClientConnection] = []

    async def connect(self, websocket: WebSocket, client_type: str = "remote") -> None:
        await websocket.accept()
        self._connections.append(ClientConnection(websocket=websocket, client_type=client_type))
        logger.info("WebSocket connected: client_type=%s (total=%d)", client_type, len(self._connections))

    def disconnect(self, websocket: WebSocket) -> None:
        self._connections = [c for c in self._connections if c.websocket is not websocket]
        logger.info("WebSocket disconnected (total=%d)", len(self._connections))

    async def send_personal(self, websocket: WebSocket, event: str, data: dict[str, Any]) -> None:
        await websocket.send_json({"event": event, "data": data})

    async def broadcast(self, event: str, data: dict[str, Any]) -> None:
        payload = {"event": event, "data": data}
        stale: list[WebSocket] = []
        for conn in list(self._connections):
            try:
                await conn.websocket.send_json(payload)
            except Exception as exc:
                logger.warning("Failed sending WS event %s: %s", event, exc)
                stale.append(conn.websocket)
        for ws in stale:
            self.disconnect(ws)

    @property
    def connection_count(self) -> int:
        return len(self._connections)


ws_manager = WebSocketManager()
