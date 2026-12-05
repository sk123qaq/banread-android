---
name: worker-execution
description: Shared execution discipline for all coding workers (Antigravity Hydrogen and pi DeepSeek-V4.1-Flash). Enforces spec compliance, seam-based TDD, hard verification gates, and the 2-strike circuit breaker.
---

# Worker Execution Discipline

## 1. Contract & Scope Lock
- Read the assigned Spec and slice completely before editing any file.
- Edit ONLY files listed in the Spec's File Manifest. Do not "clean up" unrelated code.
- If the Spec contradicts existing code or tests, **STOP immediately** and report the contradiction to `poteto` instead of guessing.

## 2. Red-Green Loop at Pre-Agreed Seams (Matt TDD)
- Write tests ONLY at the public **Test Seams** agreed in the Spec. Test observable behavior, never private helper internals.
- Work in small vertical increments: write 1 failing test (Red) → write minimal code to pass (Green) → run typecheck and targeted tests immediately.
- Never write all tests blindly up front or batch verification to the very end.

## 3. Zero-Tolerance Anti-Bypass Rules
- NEVER delete, comment out, `skip`, or weaken existing test assertions to force green builds.
- NEVER swallow errors (`catch {}` / `except: pass`) or hardcode test fixtures in production code.

## 4. Strict 2-Strike Circuit Breaker
- Track consecutive failures on the **same** failing test, lint, or compiler error:
  - **Failure 1**: Diagnose root cause from stderr, apply a targeted fix, re-run verification.
  - **Failure 2**: **STOP IMMEDIATELY.** Do not try a 3rd speculative fix.
- Return a concise **Escalation Handoff Packet** containing:
  1. `git diff --stat` and core failing hunks;
  2. Exact failing command + last ≤ 60 lines of stderr;
  3. Both failed hypotheses and why each failed;
  4. Suspected root cause or missing context.

## 5. Completion Proof
Before reporting done, run ALL Hard Verification Gate commands in order and paste the exact command + exit status + summary line in your final response.

## 6. Android Build Environment
- Build and test with `JAVA_HOME=$HOME/.local/share/jdks/temurin-21`. The default `java` on this host is JDK 25 and AGP 8.7.3 rejects it: a too-new default does not mean the repo cannot be compiled.
- The Android SDK comes from `ANDROID_HOME`, `ANDROID_SDK_ROOT`, or a git-ignored `local.properties` (`sdk.dir=/home/shike/Android/Sdk`). Modules use `compileSdk = 35` and `build-tools 35.0.0`.
- `settings.gradle.kts` fails configuration when `CI=true` and no valid SDK is found instead of silently including `:core-model` only. Do not work around that guard by unsetting `CI`; point `ANDROID_HOME` / `ANDROID_SDK_ROOT` (or `local.properties`) at a real SDK.
- CI also requires Node 20 (`ReaderEngineContractTest` and `ReaderPerformanceContractsTest` shell out to `node`).

## 7. Completion Gates for Android, JS, and TLA+ Modules
- Any change touching an Android module or `:app` must pass the full Gradle gate matching `.github/workflows/ci.yml`:
  `JAVA_HOME=$HOME/.local/share/jdks/temurin-21 ANDROID_HOME=$HOME/Android/Sdk ./gradlew :core-model:test testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug`
  (add `:app:assembleRelease -Pbanread.allowUnsignedRelease=true` when touching ProGuard/R8, manifests, or release packaging).
- A `compileDebugKotlin`-only run is not a completion proof, and a green `:core-model:test` says nothing about the Android modules.
- Any change touching WebView / viz JS assets must pass syntax checks:
  `node --check module-reader/src/main/assets/reader/reader_bridge.js`
  `node --check module-viz/src/main/assets/viz/mobile_viz_host.js`
- Any change touching `DefaultReaderEngine.kt` session lifecycle or `ReflowReaderViewModel` / `PdfReaderViewModel` / `BookDetailViewModel` session entry points must follow `verify-reader-session` and pass `./formal/reader-session/run-tlc.sh`.

## 8. High-Frequency Traps & Multi-Device Safety (from real rework)
- **WebView ↔ Compose viewport**: 1 CSS px = 1 dp. The page measures in CSS px, which already map 1:1 to dp, so never pass that value through `toDp()` (it divides by density a second time). Symptom: sheet ratio and page scale off by the device density.
- **Coroutine flow executors**: catch broadly but rethrow cancellation — `catch (e: CancellationException) { throw e }` then `catch (e: Exception) { /* fail or emit the error, release the slot */ }`. An uncaught non-`CancellationException` leaves the state slot stuck at `Running` forever.
- **Compose layout / sheet ratio / WebView display changes**: prove them on an emulator with the `verify-banread` skill (screenshots + on-device evidence) before reporting done. Unit tests and code review do not catch viewport mis-scaling.
- **Multi-device USB safety (`banread-verify` / `adb`)**: Physical phones (e.g. `R5CT30B7G6R`) may be attached over USB. **NEVER** install, tap, swipe, `pm clear`, or kill a physical device. Always use `.agents/skills/verify-banread/bin/banread-verify` (which locks `SERIAL=emulator-*` and unsets `ANDROID_SERIAL`) or explicit `adb -s emulator-5554`, tear down with `banread-verify down`, and verify `adb forward --list` is empty afterwards.
