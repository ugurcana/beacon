"""core/remote.py — Remote Control state: lets a phone on the LAN control
this Beacon instance's own local playback (as opposed to core/session.py's
casting sessions, which control a Sonos/Chromecast/AirPlay/DLNA target).

A single global RemoteState, not one per SessionState — Beacon's Electron app
has exactly one renderer/window regardless of which media-server account is
logged into it, so tying this to the per-login session model would add
complexity for no benefit.

Two separate credentials, on purpose:
- `password` is the actual bearer credential (secrets.token_urlsafe — long,
  meant to travel inside a QR-code URL, never typed by hand).
- `pin` is a short, human-typeable code that's exchanged for `password` via
  POST /remote/login (routes/remote.py) and is never itself accepted as a
  bearer credential.
Both are regenerated every time the feature is enabled, and neither is ever
logged — unlike core/auth.py's CONNECT_TOKEN (a local-machine secret, safe to
log once at startup), this one gets typed into an untrusted phone on the LAN.

The password+pin are persisted to `remote_control.json` under the data
directory (0600), so a pairing survives a desktop app restart, a sleep/wake
and a connect restart — a phone stays paired until the feature is turned off
or the code is regenerated. Only a renderer that holds CONNECT_TOKEN can read
the password back (GET /remote/status), which is the same trust level the
enable call itself already has.
"""

import asyncio
import json
import logging
import os
import secrets
import time

from .paths import data_dir
from .state import EventBus

logger = logging.getLogger("connect.remote")

# A killed/crashed renderer (or a `connect` dev process outlived by an
# Electron restart) stops sending /remote/keepalive. The pairing is *not*
# revoked for that — it is persisted (see the module docstring) and a phone
# reconnects to it when the window comes back. What this timeout still
# decides is that the cached playback snapshot is no longer fresh: it is
# dropped so phones do not show a frozen "playing" state nobody is updating.
KEEPALIVE_TIMEOUT = 90
REAP_INTERVAL = 15

# Where the pairing lives between runs. One file, owned by this process's
# account, rewritten on enable/regenerate and removed on turn-off.
_STATE_FILE = "remote_control.json"

# Rate limiting for /remote/login (PIN brute force) — a 6-digit PIN is only
# safe against brute force if attempts are throttled. 5 tries per window,
# window doubles on repeated lockouts (capped) rather than resetting, so a
# sustained attack keeps getting slower rather than getting a fresh budget
# every 60s.
LOGIN_ATTEMPT_LIMIT = 5
LOGIN_WINDOW_SECONDS = 60
LOGIN_LOCKOUT_MAX_SECONDS = 15 * 60


class RemoteState:
    def __init__(self):
        self.enabled: bool = False
        self.password: str | None = None
        self.pin: str | None = None
        # True only while GET /remote/agent-events has a live subscriber —
        # lets /remote/command and the query-relay endpoints fail fast
        # (503) instead of waiting out their own timeout when nothing is
        # listening on the renderer side at all.
        self.renderer_connected: bool = False
        # Open GET /remote/agent-events connections. Usually one, but two
        # overlap in practice: a quick reconnect (the new one lands before
        # the old has unwound) and, in the web build, a party taken over by
        # another tab (both relay until the old one notices). Counted rather
        # than remembering only the newest, so whichever closes first
        # leaves renderer_connected true while the other is still live.
        self.renderer_connections: int = 0
        self.last_keepalive: float = 0.0
        self.snapshot: dict = {}
        # When the snapshot arrived: its position was right then (see
        # routes/player_desktop.py).
        self.snapshot_at: float = 0.0
        self.event_bus = EventBus()  # -> phone GET /remote/events
        self.command_bus = EventBus()  # -> renderer GET /remote/agent-events
        self._pending: dict[str, asyncio.Future] = {}
        # ip -> failed-attempt timestamps within the current/most recent window,
        # plus how many consecutive lockouts that ip has triggered (for the
        # doubling backoff).
        self._attempts: dict[str, list[float]] = {}
        self._lockout_until: dict[str, float] = {}
        self._lockout_strikes: dict[str, int] = {}

    def enable(self) -> tuple[str, str]:
        """(Re)generates password+pin and marks the feature enabled. Called
        both for a fresh enable and for the Settings dialog's "regenerate"
        action — either way, any phone paired with the previous password is
        immediately locked out (see disable()'s wake-up of open connections,
        which this doesn't need to repeat since the old password simply stops
        comparing equal). Persisted, so the pairing survives a restart."""
        self.password = secrets.token_urlsafe(24)
        self.pin = f"{secrets.randbelow(10**6):06d}"
        self.enabled = True
        self.snapshot = {}
        self.last_keepalive = time.time()
        self._save()
        return self.password, self.pin

    def disable(self) -> None:
        """Clears credentials/state and wakes every blocked SSE loop and
        pending query Future so they fail fast instead of hanging until
        their own timeout — see routes/remote.py's generator()/_query().

        This is the explicit turn-off (the dialog's "Turn off" button) and
        nothing else — the renderer no longer calls it on quit (App.vue),
        so the persisted pairing is removed right here. Quitting the app
        leaves the file in place, which is what keeps a phone paired across
        a restart.

        Leaves renderer_connected alone: with a device key allowed to steer
        playback the renderer keeps its relay open after the phones are
        switched off, and when it does close it, agent_events() clears the
        flag itself."""
        self.enabled = False
        self.password = None
        self.pin = None
        self.snapshot = {}
        for future in self._pending.values():
            if not future.done():
                future.cancel()
        self._pending.clear()
        self._forget()

    # ── Persistence ──────────────────────────────────────────────────────

    def restore(self) -> bool:
        """Loads a pairing left behind by a previous run, if any. Returns
        whether one was found; called once at startup (main.py's lifespan).

        A file that cannot be read is treated as "no pairing", not as a
        reason to fail the backend: the worst case is one code typed in
        again."""
        try:
            with open(self._path(), encoding="utf-8") as f:
                saved = json.load(f)
        except FileNotFoundError:
            return False
        except (OSError, ValueError) as e:
            logger.warning(f"[remote] Could not read the saved pairing: {e}")
            return False
        password = saved.get("password") if isinstance(saved, dict) else None
        pin = saved.get("pin") if isinstance(saved, dict) else None
        if not (isinstance(password, str) and password and isinstance(pin, str) and pin):
            logger.warning("[remote] Ignoring a saved pairing of the wrong shape")
            return False
        self.password = password
        self.pin = pin
        self.enabled = True
        self.snapshot = {}
        # Fresh for the staleness clock: nothing has gone quiet yet, and the
        # renderer's first keepalive lands within its own interval.
        self.last_keepalive = time.time()
        return True

    def _path(self) -> str:
        return os.path.join(data_dir(), _STATE_FILE)

    def _save(self) -> None:
        """Writes the pairing mode 0600. Same reasoning as core/api_keys.py:
        connect has to read it back unattended on every start, so it cannot
        be encrypted with anything that isn't sitting next to it anyway. The
        mode keeps it from the other accounts on a shared machine."""
        path = self._path()
        tmp = f"{path}.tmp"
        try:
            os.makedirs(data_dir(), exist_ok=True)
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump({"password": self.password, "pin": self.pin}, f)
                f.flush()
                os.fsync(f.fileno())
            os.replace(tmp, path)
        except OSError as e:
            # Not fatal: the pairing still works for this run, it just won't
            # survive a restart, which is the old behaviour.
            logger.warning(f"[remote] Could not save the pairing: {e}")

    def _forget(self) -> None:
        try:
            os.remove(self._path())
        except FileNotFoundError:
            pass
        except OSError as e:
            logger.warning(f"[remote] Could not remove the saved pairing: {e}")

    @property
    def phone_count(self) -> int:
        return self.event_bus.subscriber_count

    def touch_keepalive(self) -> None:
        self.last_keepalive = time.time()

    def is_stale(self) -> bool:
        return self.enabled and time.time() - self.last_keepalive > KEEPALIVE_TIMEOUT

    def drop_stale_snapshot(self) -> None:
        """The renderer has gone quiet, so whatever we are holding is frozen
        at the moment it went away. Cleared so a phone shows "not connected"
        rather than a track that appears to be playing but cannot be
        controlled. The pairing itself, and this window's ability to answer
        again when it comes back, are untouched."""
        self.snapshot = {}

    # ── Login rate limiting ──────────────────────────────────────────────

    def is_locked_out(self, ip: str) -> bool:
        until = self._lockout_until.get(ip)
        return until is not None and time.time() < until

    def record_failed_attempt(self, ip: str) -> None:
        now = time.time()
        attempts = [t for t in self._attempts.get(ip, []) if now - t < LOGIN_WINDOW_SECONDS]
        attempts.append(now)
        self._attempts[ip] = attempts
        if len(attempts) >= LOGIN_ATTEMPT_LIMIT:
            strikes = self._lockout_strikes.get(ip, 0) + 1
            self._lockout_strikes[ip] = strikes
            window = min(LOGIN_WINDOW_SECONDS * (2 ** (strikes - 1)), LOGIN_LOCKOUT_MAX_SECONDS)
            self._lockout_until[ip] = now + window
            self._attempts[ip] = []

    def clear_attempts(self, ip: str) -> None:
        self._attempts.pop(ip, None)
        self._lockout_until.pop(ip, None)
        self._lockout_strikes.pop(ip, None)

    # ── Command/query relay ─────────────────────────────────────────────

    def new_pending(self, request_id: str) -> asyncio.Future:
        future: asyncio.Future = asyncio.get_event_loop().create_future()
        self._pending[request_id] = future
        return future

    def resolve_pending(self, request_id: str, data: dict) -> bool:
        future = self._pending.pop(request_id, None)
        if future is None or future.done():
            return False
        future.set_result(data)
        return True

    def drop_pending(self, request_id: str) -> None:
        self._pending.pop(request_id, None)


remote = RemoteState()


async def reap_stale_remote() -> None:
    """Background task (see main.py's lifespan). The renderer has stopped
    pinging /remote/keepalive — a crashed/force-killed renderer, or the dev
    case where `connect` outlives an Electron restart.

    It does *not* revoke the pairing: that is persisted (see the module
    docstring) and is what lets the phone stay paired across a desktop
    restart or a sleep/wake. All that is dropped is the cached playback
    snapshot, so a phone is not served a frozen "playing" state that no
    renderer is behind; /remote/command already answers 503 while no
    renderer is listening, and a returning renderer re-seeds the snapshot
    on its first keepalive."""
    while True:
        await asyncio.sleep(REAP_INTERVAL)
        if remote.is_stale():
            remote.drop_stale_snapshot()
