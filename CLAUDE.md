# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

UltimateLink is a Kotlin Multiplatform + Compose app that finds devices on the same LAN and lets one view or control another's screen. Every device is both a host (shared/controlled) and a viewer. Targets: Android, iOS, and Windows/macOS/Linux desktop (JVM).

## Language

UI strings, status/log messages, KDoc and comments, and docs are all in Turkish. Keep new ones Turkish; identifiers are English.

## Commands

The build system is the Kotlin Toolchain (Amper), **not Gradle**: config lives in `project.yaml`, each module's `module.yaml`, and `libs.versions.toml`. The wrapper downloads the toolchain on first use. Use `.\kotlin.bat` on Windows, `./kotlin` elsewhere.

```
./kotlin build -m desktopApp                # one module (also compiles shared for JVM); add -p <platform> to narrow
./kotlin build                              # everything
./kotlin run -m desktopApp                  # or androidApp / iosApp; -d <device-id> picks a device
./kotlin run -m desktopApp --compose-hot-reload
./kotlin package -m desktopApp              # executable jar; always pass -m, or Android release gets built too
```

No linter is configured. Tests live in `shared/test@jvm`: run `./kotlin test -m shared -p jvm`, or a single one with `--include-test=org.percin.ultimatelink.PinExchangeTest.samePinSucceedsOnBothSides`. Any test that reaches `PlatformStorage` must call `TestHome.install()` first, so the real `~/.ultimatelink` is not touched.

Packaged desktop apps (need a JDK with `jpackage`):
- Windows: `powershell -ExecutionPolicy Bypass -File tools\make-windows-app.ps1` (`-Installer` needs WiX 3.x, `-Firewall` needs admin) → `build\windows-app`
- macOS: `bash tools/make-mac-app.sh` → `build/mac-app/UltimateLink.app`
- macOS dev loop: `bash tools/mac-run.sh`. Use this rather than `kotlin run` when testing input or capture: macOS ties Accessibility/Screen Recording grants to the signed bundle, and they are unreliable for an IDE/`java` process.

Two instances cannot host on one machine: port 47821 (UDP and TCP) is fixed.

## Architecture

`androidApp`, `desktopApp` and `iosApp` are thin shells; nearly everything is in `shared`. Source sets are flat Amper-style directories: `shared/src` (common), `shared/src@jvm`, `shared/src@android`, `shared/src@ios`, plus `shared/src@jvmAndAndroid` for `java.*` code common to desktop and Android.

### Controller
`AppController` is the single entry point for networking and sessions, exposing `StateFlow`s that the UI renders. `AppRuntime` owns its lifetime separately from the UI so that on Android `HostService` can keep it hosting in the background. The two halves of a session each have a single-use class, and share `SessionContext` (status line, app scope, the session slot):
- `ViewerSession`: the outgoing side, wrapped by `AppController.connect()`, which handles auto-reconnect. What the UI shows lives in `ViewerState`.
- `HostSession`: the incoming side, one per accepted TCP connection (`AppController.serve()`). `HostApproval` decides who gets in (stored trust or PIN).

Only one session is active at a time; claim it with `SessionContext.claim()`.

### Connection flow
1. `net/Discovery.kt`: discovery runs in rounds (at startup and on refresh), using UDP broadcast plus a TCP subnet scan as fallback. It does not broadcast continuously. The scan probes with a real `Hello`, so hosts see connections that stop before key exchange.
2. `net/Control.kt`: length-prefixed TCP packets, type 0 = JSON `Message`, type 1 = binary JPEG `Frame`.
3. Plaintext `Hello` exchange, then ephemeral ECDH, after which every packet is AES-GCM encrypted (`net/SecureChannel.kt`). There is no plaintext fallback.
4. `SessionRequest` → PIN shown on the host, or a stored trust token → `SessionResponse`. Neither is ever sent: the token is proven by both sides with an HMAC bound to the channel (`Trust.kt`; the viewer opens no session unless the PIN succeeded or `hostProof` matches), the PIN digit by digit with mutual commitments (`PinExchange.kt`). A PIN is good for one attempt only; never add a proof that can be brute-forced offline.
5. Media starts only after `SessionResponse` is sent, because the viewer waits for that message first.

### Media
WebRTC is preferred, signalled over the control channel (`Rtc*` messages). If it cannot start or connect within 10 s, the viewer sends `RtcFailed` and the host falls back to JPEG frames (`streamScreen`, tuned in `StreamTuning.kt`). Platform differences:
- Desktop: webrtc-java; decoded frames go to the UI as bitmaps. JPEG fallback available.
- Android: `org.webrtc`; video is drawn natively by `RemoteVideoSurface`. As a host it has no JPEG fallback, so a WebRTC failure ends the session.
- iOS: viewer only, JPEG only.

The shared screen lives in `HostScreen` (JVM) and is used by both capture and pointer injection; never pick a screen elsewhere. Screen switches and `CaptureWatch` restarts (the OS can end capture while the session stays healthy) both go through `HostPeer.replaceCapture()`. On macOS never use libwebrtc's full-desktop source (-1), it misplaces partial updates; `JoinedScreens` joins per-screen captures instead. "Ayrı pencereler" (`ScreenWindows.kt`) opens one extra `HostPeer`/`ViewerPeer` pair per additional screen over the same session; streams are keyed by number, never by screen id.

`SdpTuning.ENABLED` is deliberately `false`: SDP rewriting led to connections with no video. Bitrate is set through sender parameters instead (`StreamQuality`, `SenderTuning.jvm.kt`, which uses reflection).

### Platform integration
There are two mechanisms:
- `expect`/`actual` for factories such as `createInputInjector`, `createScreenCapturer`, `createMediaHost` and `PlatformStorage`. Returning `null` means unsupported.
- Nullable hooks on `PlatformUi`, `HostPermissions` and `ClipboardBridge`, assigned by the shells (`MainActivity`, `HostService`, the `install()` calls in desktop `main.kt`). An unset hook means the feature is hidden or skipped.

### Adding a remote input message
Define a `@Serializable @SerialName` type implementing `RemoteInput` in `protocol/Protocol.kt`, add a `send*` method on `AppController`, handle it in `HostSession.applyInput` (the `when` is exhaustive, so it will not compile until you do), and add an `InputInjector` method with a default so platforms without support still compile.

## Invariants

- The host enforces authorization. Apply all remote input through `HostSession.applyInput`, which checks `SessionMode.allowsInput`; never rely on the viewer.
- Do not create capturers, injectors or OS permission prompts before the PIN/trust check succeeds.
- Viewers send only enum IDs for things to open (`RemoteService`), never URLs or commands.
- Trust levels are ordered CONTROL > INPUT_ONLY > VIEW (`SessionMode.trustRank`, which is not the enum order).
- A `PROTOCOL_VERSION` mismatch is rejected at handshake. Add new fields with defaults so older peers of the same version keep working; peers drop the connection on an unknown message type, so send a new one only if the other side advertised support (see `liveQuality`/`heldKeys` in `SessionResponse`); bump the version only for breaking changes.
- Sanitize peer-supplied `DeviceInfo` with `sanitizedOrNull()` before using it.
- Packets sent to a host are capped at 256 KB (`HOST_MAX_PACKET`).
- Rethrow `CancellationException` before any `catch (e: Throwable)` in suspend code.
- ktor reports a locally closed socket as `CancellationException`; `ControlConnection` turns that into `null` (receive) or an ordinary error (send) so a closed connection is not mistaken for cancellation.
- Send input events and signalling through a single queue per session; order matters (DOWN before UP, offer before ICE). The host applies input from its own queue (`InputQueue.kt`), which may merge only adjacent events.
- JVM bytecode is pinned to release 21 in both `shared` and `desktopApp`.

## Docs

`docs/ROADMAP.md` records design decisions, platform limits and known pitfalls, and is updated as features land. Its later sections are the current ones; the "Henüz yok" list and phase markers near the top are out of date. `README.md` is the user-facing guide; keep its platform table and setup steps current.
