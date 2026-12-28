# Building & Releasing MultiRoute

[English](BUILDING.md) | [简体中文](BUILDING_CN.md) | [← Back to README](README.md)

---

## Requirements

- **JDK**: 17
- **Android SDK**: Platform 37 (`compileSdk = 37`, `targetSdk = 36`, `minSdk = 30`)
- **Python 3**: Optional, for running release-note checks locally

---

## Build & Test Commands

```bash
# Debug / Release APK
./gradlew assembleDebug
./gradlew assembleRelease

# Unit tests (JVM only)
./gradlew testDebugUnitTest

# Release Lint check
./gradlew lintVitalRelease
```

Append `--offline` when dependencies are already cached:

```bash
./gradlew testDebugUnitTest assembleRelease --offline
```

- Output APK: `app/build/outputs/apk/release/app-release.apk`.
- R8 minification (`isMinifyEnabled = true`) is required for release builds; on `minSdk 30+`, uncompressed DEX without R8 increases APK size above 40 MB (vs. ~4 MB minified). Keep rules are defined in [`app/proguard-rules.pro`](app/proguard-rules.pro).

---

## Signing

Signing is optional for local builds:

1. Copy [`keystore.properties.example`](keystore.properties.example) to `keystore.properties` (gitignored) and fill in `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.
2. Without `keystore.properties` or the keystore file, `assembleRelease` emits a warning and falls back to debug signing so forks and contributors can build without secrets.

> Self-built APKs use your own certificate and cannot be installed directly over an official release; uninstall the official build first or sign with the same key.

---

## `tools/probe`

[`tools/probe`](tools/probe) is a standalone test app used during device checks to measure per-UID egress. It is not part of the LSPosed module and keeps package ID `com.multiroute.probe`.

---

## Versioning & Release Workflow

[`app/build.gradle.kts`](app/build.gradle.kts) derives version fields from Git history:

- **`versionName`**: Latest reachable git tag (`git describe --tags --abbrev=0`); appends `-local` when the working tree has uncommitted changes.
- **`versionCode`** uses `10000 + git rev-list --count HEAD` when a release tag points at the checked-out commit, including pre-releases. Later pushes to `master` do not change this value. Other builds add `10000` to the larger commit count of `origin/master` and `HEAD`, or to `1` without Git metadata.
- **`HOOK_BUILD_ID` & `HOTSPOT_HOOK_BUILD_ID`**: Embedded Git short SHA (`-dirty` when modified) and hotspot hook digest in `BuildConfig` so the app can detect when `system_server` still executes an older build.

Override `versionName` and `versionCode` for custom builds:

```bash
./gradlew assembleRelease -PmultiRouteVersionName=1.8.0-fork -PmultiRouteVersionCode=19999
```

### CI Releases

Official releases run in [`.github/workflows/release.yml`](.github/workflows/release.yml):

1. Add one `## vX.Y.Z - YYYY-MM-DD` section to [`CHANGELOG.md`](CHANGELOG.md) with `**中文**` followed by `**English**`. Use a dated heading and include both language sections with non-empty release notes. Leave [`xposed_update.json`](xposed_update.json) unchanged.
2. Run local script checks:
   ```bash
   python3 -m unittest discover -s .github/scripts -p 'test_*.py'
   python3 .github/scripts/release_notes.py X.Y.Z CHANGELOG.md /tmp/NOTES.md
   ```
3. Push an annotated tag named **`<versionCode>-<versionName>`** (for example `10173-1.8.0`).
4. The workflow signs the APK, verifies its certificate, size (up to 20 MB), version and tag, then publishes `MultiRoute-<versionCode>-<versionName>.apk` to GitHub Releases. Stable releases update `xposed_update.json` on the default branch automatically and mirror to `Xposed-Modules-Repo/io.github.linoleic.multiroute` when `LSPOSED_REPO_TOKEN` is configured.

For an alpha, beta, RC, or preview tag, keep `xposed_update.json` on the current stable version. Use the full pre-release version in the changelog heading and tag. The workflow publishes it as a pre-release on the main GitHub repository.
