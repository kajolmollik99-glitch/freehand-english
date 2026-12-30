"""Tests for turn-limit propagation (freefall/config.py).

Any non-zero max_turns (from --max-turns, FREEFALL_MAX_TURNS or config.toml)
applies to every task mode, not just Drive.
"""

import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "python"))

from freefall.config import Config, ConfigError, load_config  # noqa: E402


def test_turn_limit_applies_to_every_mode():
    cfg = Config(max_turns=15)
    assert cfg.turns_for("drive") == 15
    assert cfg.turns_for("background") == 15
    assert cfg.turns_for("dry-run") == 15
    assert cfg.turns_for("guide") == 15


def test_defaults_drive_10_others_6():
    cfg = Config()
    assert cfg.max_turns == 0
    assert cfg.turns_for("drive") == 10
    assert cfg.turns_for("background") == 6
    assert cfg.turns_for("dry-run") == 6
    assert cfg.turns_for("guide") == 6


def test_env_var_turns_propagates(monkeypatch):
    monkeypatch.setenv("FREEFALL_MAX_TURNS", "20")
    cfg = load_config()
    assert cfg.max_turns == 20
    assert cfg.turns_for("drive") == 20
    assert cfg.turns_for("background") == 20


def test_negative_turns_rejected():
    try:
        load_config(overrides={"max_turns": -3})
    except ConfigError:
        return
    raise AssertionError("max_turns=-3 should raise ConfigError")


class _FakeDisplay:
    display_id = 1
    width_pt = 1080.0
    height_pt = 1920.0


class _FakeFrame:
    display = _FakeDisplay()
    width = 1080
    height = 1920
    t = 1.0
    meta = {}
    jpeg = b""


def test_build_context_includes_recent_steps():
    from freefall.brain.prompt import build_context
    ctx = build_context(
        task="open WhatsApp and text John saying hi",
        frame=_FakeFrame(),
        turn=2,
        max_turns=15,
        held="none",
        confirmed=[],
        feedback=[],
        steps=[
            '1. open "WhatsApp" -> ok (com.whatsapp)',
            '2. type #3 "<redacted>" -> error: no focused field',
        ],
    )
    assert "Task: open WhatsApp and text John saying hi" in ctx
    assert "Turn 2 of 15" in ctx
    assert "Recent steps:" in ctx
    assert '1. open "WhatsApp" -> ok (com.whatsapp)' in ctx
    assert '2. type #3 "<redacted>" -> error: no focused field' in ctx
