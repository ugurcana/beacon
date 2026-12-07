"""routes/device_art.py — GET /device-art/{token}: a cover for a cast device
that can't reach the media server itself (see core/device_art.py).

No login: a device has none. It serves only the covers Beacon handed to a
device, the same exposure as /stream/{session_id}."""

from fastapi import APIRouter
from fastapi.responses import Response

from core.device_art import cover_for

from .coverart import cover_image

router = APIRouter()


@router.api_route("/device-art/{token}", methods=["GET", "HEAD"])
async def device_art(token: str):
    found = cover_for(token)
    if found is None:
        return Response(status_code=404)
    return await cover_image(*found)
