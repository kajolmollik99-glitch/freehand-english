"""Compact observation and text helpers for the phone (Shizuku / uiautomator path).

These are pure-Python helpers so they stay unit-testable without a device:

- `compact_dump`: a Shizuku/uiautomator hierarchy dump -> indexed interactive
  elements for a lightweight planner: `[id] class | text | content-desc |
  resource-id | clickable/editable/scrollable | center (x,y)`, with empty
  layout containers dropped and the node count capped.
- `resolve_app`: a human app name ("WhatsApp", "Settings", "Chrome") -> the
  exact installed package name, via package label lookup.
- `escape_input_text`: an `input text` argument for printable ASCII text, or
  None when the text needs the clipboard + paste fallback (Unicode, symbols,
  quotes).
"""

from __future__ import annotations

# Classes that are empty layout containers: drop them unless they carry text,
# a description, a resource id, or are themselves interactive. Plain View and
# generic ViewGroup shells add noise but never an action target.
_LAYOUT_CONTAINERS = (
    "framelayout",
    "linearlayout",
    "relativelayout",
    "constraintlayout",
    "viewgroup",
    "view",
    "layout",
    "spacerview",
    "guideline",
    "barrier",
    "percentframe",
    "percentlinear",
)
_INTERACTIVE_CLASSES = (
    "button",
    "imagebutton",
    "textview",
    "edittext",
    "textinput",
    "autocompletetextview",
    "checkbox",
    "switch",
    "radiobutton",
    "seekbar",
    "slider",
    "imageview",
    "listview",
    "recyclerview",
    "scrollview",
    "nestedscrollview",
    "webview",
    "spinner",
    "tabwidget",
)


def _clean(v) -> str:
    return "" if v is None else str(v).strip()


def _cls(node: dict) -> str:
    return _clean(node.get("class") or node.get("cls")).lower()


def _bounds(node: dict) -> list[int] | None:
    b = node.get("bounds") or node.get("bounding_box") or node.get("rect")
    if not isinstance(b, (list, tuple)) or len(b) < 4:
        return None
    try:
        return [int(b[0]), int(b[1]), int(b[2]), int(b[3])]
    except (TypeError, ValueError):
        return None


def _center(b: list[int]) -> tuple[int, int]:
    return ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)


def _skip(node: dict) -> bool:
    """Drop empty layout containers that cannot be acted on."""
    c = _cls(node)
    is_container = any(k in c for k in _LAYOUT_CONTAINERS)
    if is_container and not any(k in c for k in _INTERACTIVE_CLASSES):
        if not any(_clean(node.get(k)) for k in ("text", "content-desc", "contentDescription", "resource-id", "id")):
            flags = node.get("flags") or {}
            if not (bool(flags.get("clickable")) or bool(flags.get("editable")) or bool(flags.get("focused"))):
                return True
    return False


def compact_dump(nodes: list[dict], limit: int = 120) -> list[str]:
    """Compact a hierarchy dump into indexed interactive elements.

    Each node dict may carry `class`/`cls`, `text`, `content-desc` /
    `contentDescription`, `resource-id` / `id`, `bounds` / `bounding_box` as
    [left, top, right, bottom], and boolean `clickable`, `editable`,
    `scrollable`, `focused` flags.

    Returns lines like::

        [1] android.widget.Button | Send | | com.whatsapp:id/send | clickable | center (500, 840)

    Empty layout containers are dropped and the output is capped at `limit`
    nodes so a lightweight planner stays accurate and fast.
    """
    out: list[str] = []
    index = 0
    for node in nodes:
        if _skip(node):
            continue
        index += 1
        if index > limit:
            break
        c = _cls(node)
        flags: list[str] = []
        fl = node.get("flags") or {}
        if bool(fl.get("clickable")):
            flags.append("clickable")
        if bool(fl.get("editable")):
            flags.append("editable")
        if bool(fl.get("scrollable")):
            flags.append("scrollable")
        if not flags:
            if c in _INTERACTIVE_CLASSES:
                flags.append("interactive")
            elif any(_clean(node.get(k)) for k in ("text", "content-desc", "contentDescription")):
                flags.append("focusable")
        b = _bounds(node)
        cx, cy = _center(b) if b else (-1, -1)
        text = _clean(node.get("text") or node.get("content-desc") or node.get("contentDescription"))
        desc = _clean(node.get("content-desc") or node.get("contentDescription"))
        if text == desc:
            desc = ""
        rid = _clean(node.get("resource-id") or node.get("id"))
        out.append(
            f"[{index}] {c or 'unknown'} | {text} | {desc} | {rid} | "
            f"{'/'.join(flags) if flags else '-'} | center ({cx}, {cy})"
        )
    return out


def resolve_app(query: str, apps: list[tuple[str, str]]) -> str | None:
    """Resolve a human app name to the exact installed package name.

    `apps` is a list of `(label, package)` pairs read from the device's
    package manager (label lookup). Precedence:

    1. exact package name match (case-insensitive)
    2. exact label match (case-insensitive)
    3. label starts with the query
    4. package name starts with the query
    5. label contains the query / package contains the query

    Returns the single match, or None when there is no match or several
    equally good matches (the planner should then ask the user which one).
    """
    q = query.strip().lower()
    if not q:
        return None

    def score(label: str, pkg: str) -> int:
        low_label = label.lower()
        low_pkg = pkg.lower()
        if low_pkg == q:
            return 5
        if low_label == q:
            return 4
        if low_label.startswith(q):
            return 3
        if low_pkg.startswith(q):
            return 2
        if q in low_label or q in low_pkg:
            return 1
        return 0

    ranked = [(score(label, pkg), pkg) for label, pkg in apps]
    best = max(s for s, _ in ranked)
    if best <= 0:
        return None
    winners = [pkg for s, pkg in ranked if s == best]
    return winners[0] if len(winners) == 1 else None


def escape_input_text(text: str) -> str | None:
    """The argument for `input text <arg>` when the text is printable ASCII.

    Returns None when the text cannot go through `input text` (non-ASCII,
    Unicode, control characters, quotes): the caller must use the clipboard
    + paste fallback instead (ACTION_SET_TEXT / ACTION_PASTE / commitText).
    """
    if not text:
        return None
    for ch in text:
        code = ord(ch)
        if code < 32 or code > 126:
            return None
    # `input text` treats spaces as separators; encode them as %s, and the
    # shell layer quotes the whole argument.
    return text.replace(" ", "%s")


def needs_clipboard(text: str) -> bool:
    """True when `text` cannot be typed with `input text` and needs the
    clipboard + paste fallback."""
    return escape_input_text(text) is None
