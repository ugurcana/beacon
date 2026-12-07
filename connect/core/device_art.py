"""core/device_art.py — cover art a cast device can actually reach.

A device used to be handed the media server's own cover URL
(MediaClient.get_cover_art_url(internal=True)) to fetch itself. That only
works when the device can resolve and reach the media server. One that is
reached over a VPN, or by a name only this machine's resolver knows, still
plays, because the audio comes from Beacon's /stream, but it shows no art. A
Chromecast also resolves through Google's DNS whatever the router says.

So a device gets a link to Beacon instead, on the same address its stream
comes from, and Beacon serves the cover through routes/coverart.py's
cover_image(), cache included (routes/device_art.py). The link carries an
opaque token rather than the cover's id or the media server's URL. Only a
cover Beacon handed to a device can be fetched this way, so the route needs
no login.
"""

import hashlib
import secrets
import threading
from collections import OrderedDict

from media import MediaClient

# Enough for every device's current and next cover several times over. The
# oldest token is dropped first; a device still showing that cover has
# already fetched it.
_MAX_ENTRIES = 256

# Per process, so a token can't be worked out from a cover id.
_SALT = secrets.token_bytes(16)

_covers: OrderedDict[str, tuple[MediaClient, str]] = OrderedDict()
_lock = threading.Lock()


def device_art_url(media: MediaClient, cover_art_id: str | None) -> str | None:
    """A link to `cover_art_id` on Beacon's default address. Each delivery
    moves it into its device's network with for_device(), as it does the
    stream URL."""
    if not cover_art_id:
        return None
    # Imported here: core.state imports the delivery package.
    from core.local_address import get_local_ip
    from core.state import PORT

    # Same cover, same link, so a device that caches images by URL can.
    token = hashlib.sha256(_SALT + f"{id(media)}:{cover_art_id}".encode()).hexdigest()[:32]
    with _lock:
        _covers[token] = (media, cover_art_id)
        _covers.move_to_end(token)
        while len(_covers) > _MAX_ENTRIES:
            _covers.popitem(last=False)
    return f"http://{get_local_ip()}:{PORT}/device-art/{token}"


def cover_for(token: str) -> tuple[MediaClient, str] | None:
    with _lock:
        return _covers.get(token)


def reset() -> None:
    with _lock:
        _covers.clear()
