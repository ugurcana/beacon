"""Pausing radio is stopping it — for the station's own server too.

A station is live: there is nothing to resume, so a pause that leaves the
stream connected keeps Beacon fetching the station (and the station serving
it) for as long as the app sits there. The station's own server cannot tell
that from somebody listening, which is exactly what a listener who pressed
pause does not expect — see routes/playback.py's /pause.

Songs are deliberately not covered here: a paused track is a paused track,
and its own pause/resume lives in test_playback.py.
"""

from unittest.mock import AsyncMock, patch

from delivery import ChromecastDelivery, SonosDelivery
from media import SubsonicClient, Track


class FakeRelay:
    """What /resume touches on a relay it restarted — see test_playback_radio_relay.py's
    own FakeRelay for the fuller stand-in."""

    def __init__(self, url, content_type, on_title_change=None, **kwargs):
        self.url = url
        self.source_content_type = content_type
        self.device_content_type = "audio/mpeg"
        self.max_bitrate_kbps = kwargs.get("max_bitrate_kbps")
        self.preferred_format = kwargs.get("preferred_format")
        self.connected = True

    async def start(self):
        pass

    async def stop(self):
        pass


def _casting_radio(default_session, *, relayed=True, delivery=None):
    default_session.media = SubsonicClient("http://nav")
    st = default_session.state
    st.is_streaming = True
    st.radio_info = {
        "title": "Chill FM",
        "url": "http://stream.example/live",
        "content_type": "audio/mpeg",
        "relayed": relayed,
    }
    st.active_delivery = delivery or ChromecastDelivery("TV")
    return st


def test_pausing_a_cast_station_ends_its_relay(client, default_session):
    """The whole point: nothing connected to the station while paused. The
    station itself stays what the session reports, so the app keeps showing
    it — and pressing play knows what to start again."""
    st = _casting_radio(default_session)

    with (
        patch.object(ChromecastDelivery, "pause", new=AsyncMock()),
        patch.object(type(default_session), "stop_radio_relay", new=AsyncMock()) as stop_relay,
    ):
        r = client.post("/pause")

    assert r.json()["paused"] is True
    stop_relay.assert_awaited_once()
    assert st.radio_info is not None
    assert st.radio_info["url"] == "http://stream.example/live"
    assert st.clock.is_paused is True


def test_pausing_a_song_leaves_radio_alone(client, default_session):
    """A queued track has no relay to end — the song's own pause/resume is
    completely unchanged."""
    default_session.media = SubsonicClient("http://nav")
    st = default_session.state
    st.is_streaming = True
    st.current_track = Track("1", "Song", "Artist", 180, "")
    st.active_delivery = ChromecastDelivery("TV")

    with (
        patch.object(ChromecastDelivery, "pause", new=AsyncMock()),
        patch.object(type(default_session), "stop_radio_relay", new=AsyncMock()) as stop_relay,
    ):
        r = client.post("/pause")

    assert r.json()["paused"] is True
    stop_relay.assert_not_awaited()


def test_resuming_restarts_the_relay_before_dispatching_the_device(client, default_session):
    """Play reconnects live: a fresh relay, then the device pointed at it.
    The station's own URL must not be dispatched any more — that is the URL
    the station refused, or would refuse, and it is not where a relayed
    station's device listens."""
    st = _casting_radio(default_session)
    st.clock.pause(0.0)

    events = []

    with (
        patch.object(ChromecastDelivery, "play", new=AsyncMock()) as play,
        patch.object(type(default_session), "start_radio_relay", new=AsyncMock()) as start_relay,
        patch("core.cast_position.apply_position_offset", new=AsyncMock()),
        patch("core.cast_position.resync_position_periodically", new=AsyncMock()),
    ):
        start_relay.side_effect = lambda *a, **k: (
            events.append("relay"),
            FakeRelay(*a, **k),
        )[1]
        play.side_effect = lambda *a, **k: events.append("dispatch")
        r = client.post("/resume")

    assert r.status_code == 200
    start_relay.assert_awaited_once()
    # The relay is what makes a valid dispatch URL exist, so it has to come
    # first — see _restart_radio_relay().
    assert events[:2] == ["relay", "dispatch"]
    assert start_relay.await_args.args[0] == "http://stream.example/live"


def test_resuming_replays_the_cast_quality_the_station_was_started_with(client, default_session):
    """The relay /pause ended was started under the listener's ceiling and
    format. A fresh one started without them would hand the device a station
    nobody chose — and the setting is otherwise only read by /play-url."""
    st = _casting_radio(default_session)
    st.clock.pause(0.0)
    default_session.radio_relay_settings = (96, "aac")

    with (
        patch.object(ChromecastDelivery, "play", new=AsyncMock()),
        patch.object(type(default_session), "start_radio_relay", new=AsyncMock()) as start_relay,
        patch("core.cast_position.apply_position_offset", new=AsyncMock()),
        patch("core.cast_position.resync_position_periodically", new=AsyncMock()),
    ):
        start_relay.side_effect = lambda *a, **k: FakeRelay(*a, **k)
        client.post("/resume")

    assert start_relay.await_args.kwargs == {
        "max_bitrate_kbps": 96,
        "preferred_format": "aac",
    }


def test_resuming_leaves_a_relay_that_is_still_there_alone(client, default_session):
    """A device that paused its own transport (a Sonos auto-pausing seconds
    into its dispatch) never lost its relay — /pause never ran. Replacing it
    there would reconnect the station for nothing (see
    SessionState._radio_relay_orphaned())."""
    st = _casting_radio(default_session)
    st.clock.pause(0.0)
    existing = FakeRelay("http://stream.example/live", "audio/mpeg", None)
    default_session.radio_relay = existing

    with (
        patch.object(SonosDelivery, "play", new=AsyncMock()),
        patch.object(type(default_session), "start_radio_relay", new=AsyncMock()) as start_relay,
        patch("core.cast_position.apply_position_offset", new=AsyncMock()),
        patch("core.cast_position.resync_position_periodically", new=AsyncMock()),
    ):
        client.post("/resume")

    start_relay.assert_not_awaited()


def test_resuming_a_direct_station_starts_no_relay(client, default_session):
    """Direct-to-device casting never had a relay to end, so there is nothing
    to start again — the device goes straight back to the station."""
    st = _casting_radio(default_session, relayed=False)
    st.clock.pause(0.0)

    with (
        patch.object(ChromecastDelivery, "play", new=AsyncMock()) as play,
        patch.object(type(default_session), "start_radio_relay", new=AsyncMock()) as start_relay,
        patch("core.cast_position.apply_position_offset", new=AsyncMock()),
        patch("core.cast_position.resync_position_periodically", new=AsyncMock()),
    ):
        client.post("/resume")

    start_relay.assert_not_awaited()
    play.assert_awaited_once()
    assert play.await_args.args[0] == "http://stream.example/live"
