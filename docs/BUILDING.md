# Building, testing and releasing Likha

Likha is built and verified in **GitHub Actions** — every push, pull request and tag runs the same
pipeline. Nothing in the app requires a desktop SDK; the cloud workflow produces the installable
APKs and publishes GitHub Releases.

## Toolchain

| Tool | Version |
|---|---|
| JDK | 17 (Temurin) |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| Gradle | 8.11.1 (wrapper) |
| compileSdk / targetSdk | 35 |
| minSdk | 24 (Android 7.0) |
| Build tools | 35.0.0 |
| NDK | 27.2.12479018 |
| CMake | 3.22.1 |
| Material Components | 1.12.0 |

## GitHub Actions pipeline

Workflow: [`.github/workflows/android-ci.yml`](../.github/workflows/android-ci.yml)

**Triggers:** pushes to `main`, pull requests to `main`, `workflow_dispatch`, and tags matching
`v*`.

### `build` job — Lint, test and build APK

1. Checkout, JDK 17, Gradle setup (with Gradle cache).
2. Cache + install Android SDK packages (`platforms;android-35`, `build-tools;35.0.0`,
   `platform-tools`, `ndk;27.2.12479018`, `cmake;3.22.1`).
3. Read `versionName` from `app/build.gradle.kts`; on `v*` tags, fail if the tag does not equal
   `v<versionName>`.
4. `./gradlew lintDebug`
5. `./gradlew testDebugUnitTest`
6. `./gradlew assembleDebug`
7. On `v*` tags only: `./gradlew :app:assembleRelease`
8. Upload artifacts:
   - `app-debug-apk` — debug APK + metadata (30 days; uploaded even if a build step fails)
   - `app-release-apk` — community-signed release APK (tags only, 90 days)
   - `ci-reports` — lint reports, unit test results, build logs (14 days, always)

### `release` job — Publish tagged release APK

Runs only for `v*` tags after `build` succeeds, with `contents: write` permission:

1. Downloads `app-release-apk` and `app-debug-apk`.
2. Copies them to `dist/Likha-<tag>.apk` (release-signed, offered as the in-app update) and
   `dist/Likha-<tag>-debug.apk` (debug-signed), and writes `dist/SHA256SUMS.txt`.
3. If `docs/release-notes/<tag>.md` exists it is used as the release body (this is what the
   in-app update sheet displays). Otherwise GitHub's generated release notes are used.
4. Creates the GitHub Release `Likha <tag>` with the two APKs and the checksum file.

## Running the build yourself

You only need this if you are working on the project with a local Android SDK; CI remains the source
of truth.

```bash
# Lint + JVM unit tests + debug APK
./gradlew lintDebug testDebugUnitTest assembleDebug

# Signed release APK (uses the public community keystore, see below)
./gradlew :app:assembleRelease
```

Outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`
- `runner/build/outputs/apk/debug/runner-debug.apk` (also bundled into `:app` assets as
  `assets/runner/likha-runner.apk` by the `bundleRunnerApk` task)

Gradle project files: root `build.gradle.kts`, `settings.gradle.kts`, module `build.gradle.kts`
files. Android SDK path can be supplied through `ANDROID_HOME`/`ANDROID_SDK_ROOT` or
`local.properties` (`sdk.dir=...`, ignored by git).

## Tests

| Module | Test class | Coverage |
|---|---|---|
| `:core-workspace` | `WorkspaceCoreTest` | path normalization/traversal guards, local store CRUD, line-range reads, zip import/export + zip-slip rejection, templates, reserved names, snapshot restore, plugin manifest validation/scanning |
| `:core-workspace` | `PluginRegistryDocsTest` | keeps `docs/examples/plugins/hello-plugin` valid, scan-clean and checks the id/folder mismatch error |
| `:core-terminal` | `TerminalParsingTest` | ANSI parsing, filter parsing and logcat line parsing |
| `:core-mcp` | `McpServerTest` | bearer auth, initialize/tools/list, mode gating, write/patch/snapshot/audit, traversal + allowed-root confinement, scaffold/search/move/delete, SSE + JSON-RPC errors, Full-mode gating |
| `:app` | `UpdateCheckerTest` | numeric version comparison and GitHub Release JSON parsing (never offers debug APKs) |
| `:app` | `LocalizationParityTest` | Tagalog/English key parity, placeholder parity and no CJK text across `:app`, `:runner`, `:core-mcp` |

## Signing

- **App release (and runner release):** signed with the public **Likha community key** bundled at
  `app/src/main/assets/keystore/likha-community.p12` (PKCS12, alias `likha`, store/key password
  `likha-community`). The same key is used by `:core-builder`'s `ApkBuilder` for on-device project
  builds and by the CI `assembleRelease` step, so release APKs from any version can install over
  each other and the in-app updater can hand off directly to the package installer.
- **Debug builds:** signed with the runner's ephemeral debug key. Debug APKs are for testing only and
  are never offered as in-app updates.
- **Public by design:** this keystore is not a secret. Do not use it for a Play Store listing or as
  proof of identity. For your own distribution, replace the `signingConfigs.create("community")`
  blocks in `app/build.gradle.kts` and `runner/build.gradle.kts`, the asset, and the constants in
  `ApkBuilder.kt` with your own keystore and passwords.

## Publishing a release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` (and keep `runner`'s version in
   sync if desired).
2. Add `docs/release-notes/vX.Y.Z.md` with `##` sections (`What's new`, `Ano ang bago`, `Fixes`,
   `Notes`). Bullets, bold and inline code are rendered nicely by the in-app update sheet.
3. Update the README roadmap/status if needed and commit.
4. Push to `main` and wait for the green `Android CI` run.
5. Tag and push:

   ```bash
   git tag -a v1.0.0 -m "Likha v1.0.0"
   git push origin v1.0.0
   ```

   The build job fails fast if the tag does not match `v<versionName>`.
6. Watch the tag run: `build` must pass and `release` must publish the GitHub Release.
7. Verify the release assets:
   - `Likha-v1.0.0.apk` (release-signed — this is what the in-app updater downloads)
   - `Likha-v1.0.0-debug.apk`
   - `SHA256SUMS.txt`
8. Smoke test the updater: install an older release-signed APK, open Likha, and confirm the
   animated update sheet appears (or use **Settings → Check for updates**).

## App update endpoint

The in-app updater calls `GET https://api.github.com/repos/gabcodes19-qpp/likha-ide/releases/latest`
and selects the APK asset whose filename does **not** contain `debug`. It compares the tag's numeric
version against `BuildConfig.VERSION_NAME`. Automatic checks are throttled to once per 12 hours and
can be disabled in **Settings → Updates**; manual checks are always available there. Unauthenticated
GitHub API calls are limited to 60/hour per IP, which is far above the app's 12-hour cadence.

## Troubleshooting CI

- **Tag/version mismatch:** make the tag `v` + `versionName` (for example `v1.0.0`).
- **Community keystore errors:** confirm `app/src/main/assets/keystore/likha-community.p12` is
  present, alias `likha`, password `likha-community`.
- **Lint failure:** download the `ci-reports` artifact and open
  `app/build/reports/lint-results-debug.html`.
- **Unit test failure:** `ci-reports` contains `**/build/reports/tests/testDebugUnitTest/` and
  `**/build/test-results/`.
- **Missing runner asset:** `bundleRunnerApk` builds `:runner:assembleDebug` and copies it to
  `app/build/generated/runnerAssets/runner/likha-runner.apk`; check the `:runner` task output in the
  build log.
