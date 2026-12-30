# Working agreement for major app changes

This file captures the workflow that has worked for non-trivial changes in this
repo (e.g. the multi-step Android agent update and the 0.3.1 / 0.3.2 releases).
Follow it for every future major change or release.

## 1. Branch and scope

- Do work on a feature branch (for example
  `feat/multi-step-android-agent`), never commit directly to `main` while
  iterating. `main` is the release/fork history on the public GitHub remote
  `origin` (`https://github.com/kajolmollik99-glitch/freehand-english.git`).
- Keep changes additive and consistent with existing project structure; update
  the repo's own Python, Kotlin, and test files together when behavior spans
  both sides (the brain is Python in `app/src/main/python/freefall/`, the client
  is Kotlin in `app/src/main/java/run/freefall/android/`).
- Leave the outer workspace repo untouched; run git commands inside
  `freehand-english/`.

## 2. Validate before committing

- Python syntax:
  `python3 -m py_compile app/src/main/python/freefall/*.py app/src/main/python/freefall/**/*.py tests/*.py`
- Unit tests (needs `pytest pillow==11.0.0 websockets==15.0.1 httpx==0.29.0`,
  the same deps Chaquopy bundles):
  `python3 -m pytest tests/ -q`
- YAML sanity for workflow edits:
  `python3 -c "import yaml; yaml.safe_load(open('.github/workflows/build-debug-apk.yml'))"`
- If a local JDK/Android SDK is unavailable, rely on the GitHub Actions workflow
  to compile the APK and check its run before calling it done.

## 3. Changelog and version bump

- Every update bumps the patch version by `0.0.1` and adds/extends a dated
  section in `CHANGELOG.md`.
- **Keep app version and repo version identical**:
  - `app/build.gradle.kts`: `versionName` and `versionCode` (increment code by 1)
  - `app/src/main/python/freefall/__init__.py`: `__version__`
  - `CHANGELOG.md` section heading
  - Git tag/release: `vX.Y.Z-en` for app version `X.Y.Z`
- Example: 0.3.0 → 0.3.1 → 0.3.2 with tags `v0.3.1-en`, `v0.3.2-en`.

## 4. CI workflow (`.github/workflows/build-debug-apk.yml`)

- Triggers on pushes to `main` and `feat/multi-step-android-agent`, plus
  `workflow_dispatch`.
- Steps: checkout → Temurin JDK 21 → Python 3.13 → `android-actions/setup-android@v3`
  (`packages: platform-tools`, licenses accepted) → manual `sdkmanager` install
  of `platforms;android-34`, `build-tools;34.0.0`, `ndk;27.2.12479018` →
  `local.properties` → `gradle/actions/setup-gradle@v4` → symlink Python 3.13
  for Chaquopy → Python checks/tests → debug APK build → upload artifact.
- Gotchas already fixed; do not regress them:
  - `android-actions/setup-android@v3` default packages include legacy `tools`,
    which no longer exists; pass `packages: platform-tools`.
  - `gradle.properties` pins a macOS `org.gradle.java.home`; pass
    `-Dorg.gradle.java.home="$JAVA_HOME"` to `./gradlew`.
  - pytest needs pillow/websockets/httpx installed in CI.
- The legacy `build-freehand.yml` is manual-only (`workflow_dispatch`) to avoid
  duplicate builds.
- Artifact name: `freehand-english-debug-apk`, path
  `app/build/outputs/apk/debug/*.apk`, `if-no-files-found: error`.

## 5. Merge and release

1. Push the feature branch and confirm both CI runs are green.
2. Merge into `main` (fast-forward when linear) and push `origin main`.
3. Wait for the `build-debug-apk.yml` run on `main` to succeed.
4. Download the artifact with GitHub CLI (already authenticated on this device):
   `gh run download <run-id> -R kajolmollik99-glitch/freehand-english -n freehand-english-debug-apk -D <dir>`
5. Update/create the GitHub release `vX.Y.Z-en` (tag target `main`) with:
   - APK asset `app-debug.apk` (`gh release upload ... --clobber` when replacing)
   - Release notes combining a short header (app version, versionCode, commit,
     APK details, upstream credit to adra2n/freefall-android) and the matching
     `CHANGELOG.md` section(s).
6. Verify the release asset is uploaded and the workflow run is green, then
   report exact commit hash, run/release links, and APK SHA-256.
