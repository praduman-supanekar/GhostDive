# GhostDive Changelog

## Desktop Core-Rust v6.0.0 (2026-12-23)
- **Phase 4 — Final Release (`4bdeeec`)**:
  - Added `--run "<goal>"` live autonomous Vision-Action loop (`--dry-run`, `--max-steps`, `--allow-yellow`, `LoopGuard`, `TrustZone` Red blocker).
  - Added `publish-release` GitHub Actions job auto-publishing Windows `.exe`, macOS `arm64`, and Linux `x64` binaries to Release `v6.0.0-core-rust`.
  - Added `desktop-rust/README.md` quickstart with transparent verification status.
- **Phase 3 — Native Actuator & Real Linux X11 GUI E2E (`484e9b1`, `12edcca`, `43d0f19`)**:
  - Added cross-platform `src/actuator.rs` (Windows Win32/PowerShell, macOS `cliclick`/`osascript`, Linux `xdotool`) with TrustZone Red/Yellow safety enforcement.
  - Added `src/agent_loop.rs` (`parse_action_from_llm_json`, `LoopGuard`, `should_skip_vision_frame`, `--gui-e2e`).
  - Added `call_vision_llm` in `src/llm.rs` (Gemini `inline_data` + Groq `qwen/qwen3.8-27b`).
  - Expanded MCP server to 11 native tools and automated unit benchmark to `140/140` checks.
  - Verified **Real Headless Linux X11 GUI E2E** (`xvfb + scrot + xdotool` + live Tkinter button click → `Pixel-Diff > 50`) in GitHub Actions CI.
  - Added `paths:` filter to `.github/workflows/build-apk.yml` so Desktop Rust pushes do not trigger unnecessary Android APK builds.
- **Phase 2 — Native Vision & 3-OS Adapter (`551a35b`)**:
  - Added Pure-Rust `src/vision.rs` (`compute_pixel_diff`, `render_set_of_mark` with built-in 3×5 bitmap font, `crop_sniper_zoom_4x`, `encode_base64_jpeg`).
  - Added `src/os_adapter.rs` (`--os-caps`, native screen capture & launcher) and upgraded to 9 MCP tools + 120 unit checks.
- **Phase 1 — Core-Rust Foundation (`b506e23`)**:
  - Initialized zero-C-dependency Rust crate (`desktop-rust/`) and 3-OS GitHub Actions matrix (`windows-latest`, `macos-latest`, `ubuntu-latest`).

## Android Agent v5.8.0 Final Polish (2026-12-23)
- **v5.8.0 (`4ac7ae9`)**: Added `APP_ALREADY_OPEN` guard (stops reopening already-open apps like PENUP), synced all UI badges/overlay/Gradle (`versionCode=580`, `versionName="5.8.0"`) and release APK naming (`GhostDive-v5.8.0.apk`).
- **v5.7.2 (`43be96e`, `98c6d2d`)**: Fixed false `"Yes! I am 100% ready!"` greeting hijack on Marathi commands containing `"तयार कर"`.
- **v5.7.1 (`87f882f`)**: Always pass `appsIndex` on every step, smart Notes/Keep launch fallback, hard-block reopening `completedFactApps`, expanded `step.chain.take(10)` with 200ms Calculator delay.
- **v5.7.0 (`74bf728`, `3afe5c3`)**: Added `GhostAutoVerifier.kt` (OS Error Toast Detector, Accessibility check, Anti-Poisoning Skill Gate) and independent Strict Completion Judge (`verifyCompletionWithJudge`).
- **v5.6.0 (`289b244`)**: Added Thermal `<=640px` 1-pass OCR throttle (3-step cooldown), Working Scratchpad (`saved_fact`), Calculator Keypad Guard (`CALCULATOR_NO_TYPE`), and App Ping-Pong Loop Breaker (`pkgTrail`, 22-step cap).
