"""Tests for the compact observation and text helpers (freefall/ui_dump.py)."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "python"))

from freefall import ui_dump  # noqa: E402


def _node(cls, text="", desc="", rid="", bounds=(0, 0, 100, 100), flags=None):
    return {"class": cls, "text": text, "content-desc": desc, "resource-id": rid,
            "bounds": list(bounds), "flags": flags or {}}


def test_compact_dump_drops_empty_layout_containers():
    nodes = [
        _node("android.widget.FrameLayout"),
        _node("android.widget.LinearLayout"),
        _node("android.widget.Button", text="Send", rid="com.whatsapp:id/send",
              bounds=(500, 800, 600, 880), flags={"clickable": True}),
        _node("android.widget.EditText", bounds=(100, 400, 900, 500), flags={"editable": True}),
    ]
    lines = ui_dump.compact_dump(nodes)
    assert len(lines) == 2
    assert lines[0] == ("[1] android.widget.button | Send |  | com.whatsapp:id/send | "
                        "clickable | center (550, 840)")
    assert lines[1] == ("[2] android.widget.edittext |  |  |  | editable | center (500, 450)")


def test_compact_dump_keeps_containers_with_content():
    nodes = [_node("android.widget.LinearLayout", text="Welcome", bounds=(0, 0, 100, 50))]
    lines = ui_dump.compact_dump(nodes)
    assert "[1] android.widget.linearlayout | Welcome |  |  | focusable | center (50, 25)" in lines


def test_compact_dump_caps_node_count():
    nodes = [_node("android.widget.Button", text=f"b{i}", bounds=(i, i, i + 10, i + 10),
                   flags={"clickable": True}) for i in range(250)]
    lines = ui_dump.compact_dump(nodes, limit=10)
    assert len(lines) == 10
    assert lines[0] == "[1] android.widget.button | b0 |  |  | clickable | center (5, 5)"
    assert lines[-1] == "[10] android.widget.button | b9 |  |  | clickable | center (14, 14)"


def test_compact_dump_content_desc_and_scrollable():
    # content-desc with no text shows in the text column.
    nodes = [_node("android.widget.RecyclerView", desc="Chat list", bounds=(0, 0, 1080, 1500),
                   flags={"scrollable": True})]
    lines = ui_dump.compact_dump(nodes)
    assert lines == ["[1] android.widget.recyclerview | Chat list |  |  | scrollable | center (540, 750)"]
    # text and content-desc both present: each in its column.
    nodes = [_node("android.widget.Button", text="Send", desc="Send message", bounds=(500, 800, 600, 880),
                   flags={"clickable": True})]
    lines = ui_dump.compact_dump(nodes)
    assert lines == ['[1] android.widget.button | Send | Send message |  | clickable | center (550, 840)']


def test_resolve_app_exact_label_and_package():
    apps = [("WhatsApp", "com.whatsapp"), ("Settings", "com.android.settings")]
    assert ui_dump.resolve_app("WhatsApp", apps) == "com.whatsapp"
    assert ui_dump.resolve_app("settings", apps) == "com.android.settings"
    assert ui_dump.resolve_app("com.whatsapp", apps) == "com.whatsapp"
    assert ui_dump.resolve_app("WHATSAPP", apps) == "com.whatsapp"


def test_resolve_app_prefix_and_substring():
    apps = [("WhatsApp", "com.whatsapp"), ("WhatsApp Business", "com.whatsapp.w4b")]
    # ambiguous prefix -> None
    assert ui_dump.resolve_app("wh", apps) is None
    assert ui_dump.resolve_app("", apps) is None
    assert ui_dump.resolve_app("nothing", apps) is None


def test_escape_input_text_ascii_and_unicode():
    assert ui_dump.escape_input_text("hello world") == "hello%sworld"
    assert ui_dump.escape_input_text('say "hi"') == 'say%s"hi"'
    assert ui_dump.escape_input_text("héllo") is None
    assert ui_dump.escape_input_text("tabs\tand\nnewlines") is None
    assert ui_dump.escape_input_text("") is None
    assert ui_dump.needs_clipboard("héllo") is True
    assert ui_dump.needs_clipboard("hello world") is False
