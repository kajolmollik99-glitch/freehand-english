"""Tests for the session brain's Android foreground hooks (freefall/server/dispatch.py)."""

import asyncio
import sys
from pathlib import Path
from unittest.mock import MagicMock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "python"))

from freefall.brain.loop import BrainConfig  # noqa: E402
from freefall.server.dispatch import SessionBrain  # noqa: E402


class FakeClock:
    def __init__(self, t: float = 0.0):
        self.t = t

    def now(self) -> float:
        return self.t


def make_session_brain(clock=None, state=None):
    s = MagicMock()
    default = {"frontmost_app": "WhatsApp", "frontmost_bundle": "com.whatsapp",
               "ax_focus": {"role": "textfield", "title": "Message input"}}
    s.state = default if state is None else state
    executor = MagicMock()
    executor.s = s
    if clock is None:
        clock = FakeClock(100.0)
    return SessionBrain(
        provider=MagicMock(),
        decider=MagicMock(),
        ring=MagicMock(),
        executor=executor,
        gate=MagicMock(),
        clock=clock,
        tasks=MagicMock(),
        killswitch=MagicMock(stopped=False),
        printer=lambda _: None,
        config=BrainConfig(dry_run=False),
    ), s, clock


def test_frontmost_reads_client_state():
    brain, _, _ = make_session_brain()
    app, pkg, focus = brain._frontmost()
    assert app == "WhatsApp"
    assert pkg == "com.whatsapp"
    assert focus == "Message input"


def test_frontmost_missing_state_is_none():
    brain, _, _ = make_session_brain(state={})
    assert brain._frontmost() == (None, None, None)


def advance_clock(clock, s, states, idx):
    clock.t += 0.2
    s.state = states[min(idx[0], len(states) - 1)]
    idx[0] += 1


async def fake_sleep(delay, clock, s, states, idx):
    advance_clock(clock, s, states, idx)


def test_settle_foreground_returns_when_stable():
    brain, s, clock = make_session_brain()
    # Foreground never changes: two reads agree, stability threshold passes.
    states = [dict(s.state)]
    idx = [0]
    orig_sleep = asyncio.sleep

    async def fake_sleep(delay):
        advance_clock(clock, s, states, idx)

    asyncio.sleep = fake_sleep
    try:
        asyncio.run(brain._settle_foreground())
    finally:
        asyncio.sleep = orig_sleep
    assert s.state["frontmost_bundle"] == "com.whatsapp"


def test_settle_foreground_waits_for_switch():
    brain, s, clock = make_session_brain()
    states = [
        {"frontmost_app": "Launcher", "frontmost_bundle": "com.android.launcher", "ax_focus": {}},
        {"frontmost_app": "Launcher", "frontmost_bundle": "com.android.launcher", "ax_focus": {}},
        {"frontmost_app": "WhatsApp", "frontmost_bundle": "com.whatsapp", "ax_focus": {}},
        {"frontmost_app": "WhatsApp", "frontmost_bundle": "com.whatsapp", "ax_focus": {}},
    ]
    idx = [0]
    orig_sleep = asyncio.sleep

    async def fake_sleep(delay):
        advance_clock(clock, s, states, idx)

    asyncio.sleep = fake_sleep
    try:
        asyncio.run(brain._settle_foreground())
    finally:
        asyncio.sleep = orig_sleep
    # It observed the switch and settled on WhatsApp.
    assert s.state["frontmost_bundle"] == "com.whatsapp"

