from __future__ import annotations

import asyncio
from collections import defaultdict
from typing import Any

from fastapi import WebSocket


class TenantWebSocketManager:
    """Broadcasts real-time location/alert events scoped strictly to each tenant org."""

    def __init__(self) -> None:
        self._connections: dict[str, set[WebSocket]] = defaultdict(set)
        self._lock = asyncio.Lock()

    async def connect(self, org_id: str, websocket: WebSocket) -> None:
        await websocket.accept()
        async with self._lock:
            self._connections[org_id].add(websocket)

    async def disconnect(self, org_id: str, websocket: WebSocket) -> None:
        async with self._lock:
            peers = self._connections.get(org_id)
            if peers:
                peers.discard(websocket)
                if not peers:
                    self._connections.pop(org_id, None)

    async def broadcast(self, org_id: str, payload: dict[str, Any]) -> None:
        async with self._lock:
            peers = list(self._connections.get(org_id, set()))
        dead: list[WebSocket] = []
        for ws in peers:
            try:
                await ws.send_json(payload)
            except Exception:
                dead.append(ws)
        for ws in dead:
            await self.disconnect(org_id, ws)


ws_manager = TenantWebSocketManager()
