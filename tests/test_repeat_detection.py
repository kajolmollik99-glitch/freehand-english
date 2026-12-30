"""Tests for repeat-action detection in the planner loop (freefall/brain/loop.py)."""

import sys
from pathlib import Path
from unittest.mock import MagicMock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "python"))

from freefall.brain.loop import Brain, BrainConfig, RunResult  # noqa: E402
from freefall.commands import Command  # noqa: E402


def make_brain(platform=None, max_turns=10):
    messages = []

    def print_(m):
        messages.append(m)

    ring = MagicMock()
    ring.changes = 0
    brain = Brain(
        provider=MagicMock(),
        decider=MagicMock(),
        ring=ring,
        executor=MagicMock(),
        gate=MagicMock(),
        clock=MagicMock(),
        tasks=MagicMock(),
        killswitch=MagicMock(stopped=False),
        printer=print_,
        config=BrainConfig(max_turns=max_turns, dry_run=False),
    )
    brain.cfg.platform = platform
    brain._turn_actions = []
    brain._prev_actions = []
    brain._repeat_streak = 0
    brain._refused_streak = 0
    brain._no_change_turns = 0
    brain._repeat_blocked = []
    brain.feedback = []
    return brain, messages


def test_same_action_twice_without_change_injects_retry_hint():
    brain, _ = make_brain(platform="android")
    result = RunResult("max_turns")
    # Turn 1: one click, screen unchanged.
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    assert brain._repeat_streak == 0
    brain._prev_actions = list(brain._turn_actions)
    # Turn 2: same action, screen still unchanged.
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    assert brain._repeat_streak == 1
    hint = " | ".join(brain.feedback)
    assert "pick a different node" in hint
    assert "scroll" in hint
    assert "press back" in hint
    assert "ask the user" in hint


def test_screen_change_resets_repeat_streak():
    brain, _ = make_brain(platform="android")
    result = RunResult("max_turns")
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    brain._prev_actions = list(brain._turn_actions)
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    assert brain._repeat_streak == 1
    # The screen changed this turn: streak resets, no hint.
    brain.ring.changes = 1
    brain._prev_actions = list(brain._turn_actions)
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    assert brain._repeat_streak == 0


def test_third_repeat_is_blocked_and_stops():
    brain, _ = make_brain(platform="android")
    result = RunResult("max_turns")
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    brain._prev_actions = list(brain._turn_actions)
    brain._turn_actions = ["click 100 200"]
    brain._after_repeat(changes0=0, result=result)
    assert brain._repeat_streak == 1
    brain._prev_actions = list(brain._turn_actions)
    # Turn 3: the dispatcher skips the repeated line and blocks it.
    brain._turn_actions = ["click 100 200"]
    brain._repeat_blocked = ["click 100 200"]
    stopped = brain._after_repeat(changes0=0, result=result)
    assert stopped is True
    assert result.status == "stuck"
    assert "skipped a third attempt at the same actions" in result.error


def test_five_no_change_turns_stop():
    brain, _ = make_brain(platform="android")
    result = RunResult("max_turns")
    for _ in range(5):
        brain._turn_actions = ["click 100 200"]
        stopped = brain._after_repeat(changes0=0, result=result)
        brain._prev_actions = list(brain._turn_actions)
    assert stopped is True
    assert result.status == "stuck"
    assert "five turns in a row changed nothing on screen" in result.error


def test_repeats_guard_records_actions():
    brain, _ = make_brain()
    cmd = Command("click", {"x": 100, "y": 200}, "click 100 200", 1)
    assert brain._repeats(cmd) is False  # first turn, nothing to repeat
    brain._turn_actions = []
    brain._prev_actions = ["click 100 200"]
    brain._repeat_streak = 1
    assert brain._repeats(cmd) is True  # third copy of the same action


def test_record_step_history_redacts_text_and_trims():
    from freefall.act.executor import ExecResult
    brain, _ = make_brain(platform="android")
    brain._frontmost = lambda: ("WhatsApp", "com.whatsapp", "Message input")
    ok = ExecResult(Command("click", {"x": 100, "y": 200}, "click 100 200", 1))
    bad = ExecResult(Command('type "secret token"', {}, 'type "secret token"', 2), error="no focused field")
    brain._record_step(Command("click", {"x": 100, "y": 200}, "click 100 200", 1), ok)
    brain._record_step(Command("type", {"text": "secret token"}, 'type "secret token"', 2), bad)
    hist = brain.step_history()
    assert len(hist) == 2
    assert hist[0].startswith("1. click 100 200 -> ok (WhatsApp) focus=Message input")
    assert hist[1].startswith('2. type <field> "<redacted>" -> error: no focused field (WhatsApp)')
    assert "secret" not in " ".join(hist)
