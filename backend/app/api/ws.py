from __future__ import annotations

import jwt
from fastapi import APIRouter, Query, WebSocket, WebSocketDisconnect

from app.core.security import decode_access_token
from app.models.entities import UserRole
from app.services.ws_manager import ws_manager

router = APIRouter(tags=["websocket"])


@router.websocket("/ws/live")
async def live_stream(websocket: WebSocket, token: str = Query(...)):
    try:
        payload = decode_access_token(token)
    except jwt.InvalidTokenError:
        await websocket.close(code=4401)
        return

    if payload.get("role") != UserRole.ADMIN.value:
        await websocket.close(code=4403)
        return

    org_id = payload["org_id"]
    await ws_manager.connect(org_id, websocket)
    try:
        while True:
            # Keep-alive / client ping loop
            await websocket.receive_text()
    except WebSocketDisconnect:
        await ws_manager.disconnect(org_id, websocket)
    except Exception:
        await ws_manager.disconnect(org_id, websocket)
