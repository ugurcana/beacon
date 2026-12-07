"""Tests for core/device_art.py and routes/device_art.py — cover art a cast
device fetches from Beacon instead of from the media server, which it may
not be able to reach."""

from unittest.mock import AsyncMock, MagicMock

import pytest
from fastapi.testclient import TestClient

import routes.coverart as coverart_module
from core import device_art
from core.local_address import get_local_ip
from core.state import PORT
from main import app
from media import SubsonicClient


@pytest.fixture(autouse=True)
def _empty():
    device_art.reset()
    coverart_module._reset_cache()
    yield
    device_art.reset()
    coverart_module._reset_cache()


def _subsonic() -> SubsonicClient:
    return SubsonicClient("https://music.vpn-only.example", credential="u=me&t=secret&s=salt")


def _image_client(captured: list[str]):
    response = MagicMock()
    response.headers = {"content-type": "image/jpeg"}
    response.content = b"cover-bytes"
    response.status_code = 200

    async def get(url, **kwargs):
        captured.append(url)
        return response

    client = MagicMock()
    client.get = AsyncMock(side_effect=get)
    return client


def test_a_device_gets_a_link_to_beacon_not_to_the_media_server():
    url = device_art.device_art_url(_subsonic(), "al-1")

    assert url.startswith(f"http://{get_local_ip()}:{PORT}/device-art/")
    # Neither the server, its credentials nor the cover's id leave Beacon.
    assert "vpn-only" not in url
    assert "secret" not in url
    assert "al-1" not in url


def test_the_same_cover_keeps_the_same_link():
    media = _subsonic()
    assert device_art.device_art_url(media, "al-1") == device_art.device_art_url(media, "al-1")
    assert device_art.device_art_url(media, "al-1") != device_art.device_art_url(media, "al-2")


def test_a_track_without_a_cover_has_no_link():
    assert device_art.device_art_url(_subsonic(), "") is None
    assert device_art.device_art_url(_subsonic(), None) is None


def test_a_device_fetches_the_cover_without_logging_in(monkeypatch):
    fetched: list[str] = []
    monkeypatch.setattr(coverart_module, "_get_subsonic_client", lambda: _image_client(fetched))
    url = device_art.device_art_url(_subsonic(), "al-1")
    path = url.split(f":{PORT}", 1)[1]

    # No X-Connect-Token: a speaker has none.
    with TestClient(app) as device:
        response = device.get(path)

    assert response.status_code == 200
    assert response.headers["content-type"] == "image/jpeg"
    assert response.content == b"cover-bytes"
    assert len(fetched) == 1
    assert fetched[0].startswith("https://music.vpn-only.example/rest/getCoverArt.view")
    assert "id=al-1" in fetched[0]


def test_a_link_beacon_never_handed_out_is_not_found():
    with TestClient(app) as device:
        assert device.get("/device-art/0123456789abcdef0123456789abcdef").status_code == 404


def test_the_oldest_links_are_forgotten(monkeypatch):
    monkeypatch.setattr(device_art, "_MAX_ENTRIES", 2)
    media = _subsonic()
    first = device_art.device_art_url(media, "al-1").rsplit("/", 1)[1]
    device_art.device_art_url(media, "al-2")
    device_art.device_art_url(media, "al-3")

    assert device_art.cover_for(first) is None
