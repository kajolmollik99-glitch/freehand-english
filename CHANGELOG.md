# Changelog

All notable changes to this Android port. Dates are in UTC.

## 0.3.6 — 2026-12-31

Version bump: 0.3.5 → 0.3.6 (`versionCode` 8 → 9, `freefall.__version__` → 0.3.6).

### Fix: inherited privacy, transport, focus, AX scheduling, and cleanup bugs

- **H-1 (privacy blocklist fail-open)**: seed initial foreground package, make blocklist checks fail closed, gate `ax.query` on blocked apps, and scrub blocked-app metadata from client state.
- **H-2 (transport)**: require `wss://` for non-loopback brain URLs and restrict cleartext traffic to loopback hosts via `network_security_config.xml`.
- **H-3 (focus)**: focus the resolved target element before typing in all modes, not only Drive.
- **M-1 (AX scheduling)**: run `answerAxQuery` on a dedicated `freefall-ax` worker thread so `drainQueue` cannot starve `ax.query`.
- **M-2 (open matching)**: replace substring app-name matching in `Executor.open` with exact package/label matching.
- **M-3 (build portability)**: remove hardcoded macOS `org.gradle.java.home` from `gradle.properties`.
- **L-1 (cleanup)**: shut down OkHttp dispatcher and evict connection pool in `BrainClient.close()`.
- **L-2 (routine recovery)**: pass `session.platform` into `recoverable()` for Android Drive routines.

## 0.3.5 — 2026-12-31

Version bump: 0.3.4 → 0.3.5 (`versionCode` 7 → 8, `freefall.__version__` → 0.3.5).

### Fix: composite element precondition blocked multi-step tasks

- **Exact `stale_target` error code**: `Executor` emitted `stale_target: element drifted`; the Python dispatcher matches `stale_target` exactly, so the mismatch fell through to the kill switch ("command failed or denied") and stopped the task on the first element press. Restored the plain `stale_target` code and made the dispatcher tolerate `stale_target:*` suffixes.
- **Tolerant live-bounds match**: `verifyElementAtPoint()` previously compared cached bounds against the single *smallest* node at the tap point (often a child/icon inside the cached element), producing false "drifted" rejections on unchanged screens. It now takes the best IoU across all visible nodes in the active window, and skips verification when no accessibility root is available or the package is unknown, instead of blocking legitimate presses.

## 0.3.4 — 2026-12-31

Version bump: 0.3.3 → 0.3.4 (`versionCode` 6 → 7, `freefall.__version__` → 0.3.4).

### Android event-driven verification & composite element precondition

- **Event-driven post-action verification**: `FreefallAccessibilityService` now arms a one-shot `awaitAccessibilityEvent()` waiter *before* dispatching input, listening for `TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`, `TYPE_WINDOWS_CHANGED`, and `TYPE_VIEW_FOCUSED`. Verification exits early when the screen reacts instead of waiting the full fixed settle timeout. `FreefallService` implements the new `onAccessibilityEventVerified()` listener callback.
- **Composite element precondition**: before every `#N` element press/focus/type dispatch, `Executor` verifies the live UI still matches the cached element (package name + bounds IoU ≥ 0.7). A dialog, keyboard, toast, or animation shifting the hierarchy mid-turn now aborts as `stale_target: element drifted` instead of clicking a moved or wrong target.

No changes to app architecture, prompt templates, output JSON schemas, tool definitions, safety decider behavior (local), coordinate math, screenshot dimensions, session logs, UI layout, settings keys, or `FREEFALL_*` environment variables.

## 0.3.3 — 2026-12-30

### Step-to-step latency optimizations

- **Faster JPEG encoding**: screenshots are already encoded RGBA/P→RGB at quality=70 with exact dimensions preserved (no resize), keeping coordinate mapping intact.
- **Persistent httpx client**: one pooled `httpx.AsyncClient` per base URL/event loop with HTTP/2 (guarded: falls back to HTTP/1.1 when `h2` is not installed) and keep-alive limits (`max_keepalive_connections=8`, `max_connections=16`), reused across planner turns instead of one client per request. `OpenAIResponses` now uses the shared client.
- **In-memory image pruning**: the outgoing planner message list is built in memory without mutating stored history; only the latest 2 turns keep image blocks, older ones replaced with a `[prior screenshot omitted]` note while all text stays intact.
- **Adaptive capped settle**: replaced flat post-action sleep with 0.25s initial wait, then 32×32 grayscale thumbnails compared every 0.12s; breaks early on two consecutive matches within a small mean pixel diff threshold, or when `max_wait` (default 1.2s) expires. Emits `settle_ms` per turn.
- **Per-turn timing line**: each turn logs `turn=<n> settle_ms=<..> capture_ms=<..> encode_ms=<..> upload_ttfb_ms=<..>` via the existing telemetry logger.
- **TLS pre-warm**: fires a non-blocking HEAD (short timeout, errors ignored) to the planner host when task/STT input starts.
- **Fast-path commands**: `"go home"`, `"go back"`, `"scroll down"`, `"scroll up"`, `"volume up"`, `"volume down"` map directly to existing local Android actions before the planner loop; everything else falls through normally.
- **Lower Gemini thinking budget**: `default_thinking()` already passes the lowest supported thinking config per model (`thinkingBudget: 0` for Gemini 2 Flash, `thinkingLevel: minimal` for 3.x Flash, `thinkingLevel: low` for Gemini 4); unsupported providers ignore it.

No changes to app architecture, prompt templates, output JSON schemas, tool definitions, safety decider behavior (local), coordinate math, screenshot dimensions, session logs, UI layout, settings keys, or `FREEFALL_*` environment variables.

## 0.3.2 — 2026-12-30

Version sync: 0.3.1 → 0.3.2 (`versionCode` 4 → 5, `freefall.__version__` → 0.3.2).

Aligns the app version with the repository release tag `v0.3.2-en`. From now
on the app version, git tag, and changelog version stay the same number
(tag `vX.Y.Z-en` for app version `X.Y.Z`). No functional changes beyond 0.3.1;
includes all 0.3.1 changes below.

## 0.3.1 — 2026-12-30

Version bump: 0.3.0 → 0.3.1 (`versionCode` 3 → 4, `freefall.__version__` → 0.3.1).

### Versioning policy

Starting with 0.3.1, every future update bumps the patch version by 0.0.1
(0.3.1 → 0.3.2 → 0.3.3 …) and adds an entry to this changelog.

### Multi-step agent reliability

- **Cross-turn step history**: the planner now receives a compact `Recent steps:`
  list (step number, action, result/error, foreground package/activity) so
  multi-step flows such as "open WhatsApp, search a contact, type and send"
  keep context between turns. Typed text is redacted; history is capped at
  40 steps stored and 12 shown in the prompt.
- **Foreground/UI settling**: after each action the session polls the
  foreground window/activity (up to ~2.5s) before the next observation, avoiding
  actions on a stale screen.
- **Repeat-action detection**: repeating the same action with no UI change now
  injects an explicit English retry hint (try a different node, scroll, press
  Back, or ask the user).
- **English Android planner prompt**: rewritten with an explicit multi-step
  procedure (launch app → open search → type query → verify exact contact/item →
  focus input → enter draft → verify draft). Remaining non-pattern user-facing
  messages were translated to English.
- **Consistent turn limits**: a non-zero Android `Max turns per task`
  (`FREEFALL_MAX_TURNS`, `--max-turns`) now applies to every task mode, not
  only Drive (defaults remain Drive 10 / others 6).
- **Ambiguous `open` hint**: opening an app name that matches multiple packages
  now returns an explicit hint instead of guessing.
- **Safety unchanged**: the local decider still pauses for confirmation before
  irreversible actions (send message/email, call, delete, pay) and when
  multiple contacts match.

### Non-cast observation helpers (implemented, pending wiring)

- Added `freefall/ui_dump.py`: compacts a Shizuku UI dump into indexed
  interactive elements (class, text, content-desc, resource-id,
  clickable/editable/scrollable, center), drops empty containers and caps node
  count; resolves human app names to packages; escapes `input text` arguments
  and detects when clipboard+paste is needed.
- Added Kotlin `PrivilegedShell.compactDumpUi()` and `clickable`/`scrollable`
  fields on `UiNode`.
- Note: these helpers are unit-tested but not yet called from the live
  observation/execution path.

### Tests

- Added a pytest suite (22 tests) covering UI dump compaction, app-name
  resolution, text escaping, turn-limit propagation, repeat-action detection,
  and `SessionBrain` step history.

### Build & CI

- Added `.github/workflows/build-debug-apk.yml`: builds the debug APK on pushes
  to `feat/multi-step-android-agent` and `workflow_dispatch`; runs Python syntax
  checks + pytest first, then `./gradlew :app:assembleDebug --stacktrace`; uploads
  `app/build/outputs/apk/debug/*.apk` as `freehand-english-debug-apk`.
- Workflow uses Temurin JDK 21, Python 3.13, Android SDK platform 34,
  build-tools 34.0.0, NDK 27.2.12479018, and Gradle caching.
- Overrides the macOS `org.gradle.java.home` path pinned in `gradle.properties`
  on Linux runners.
- Note: the pre-existing `build-freehand.yml` still runs on every push as well.
