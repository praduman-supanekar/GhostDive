# GhostDive — Omni-Platform OS AI Agent (Android v5.8.0 + Desktop Core-Rust v6.0.0)

[![Android Release](https://img.shields.io/badge/Android-v5.8.0-22c55e?style=flat-square&logo=android)](https://github.com/praduman-supanekar/GhostDive/releases)
[![Desktop Core-Rust](https://img.shields.io/badge/Desktop%20Core--Rust-v6.0.0-f97316?style=flat-square&logo=rust)](https://github.com/praduman-supanekar/GhostDive/releases)
[![MCP Server](https://img.shields.io/badge/MCP%20Server-11%20Native%20Tools-0ea5e9?style=flat-square)](#mcp-server-11-native-tools)
[![CI Unit Suite](https://img.shields.io/badge/Rust%20Unit%20Tests-140%2F140%20CI-6366f1?style=flat-square)](https://github.com/praduman-supanekar/GhostDive/actions)
[![License: MIT](https://img.shields.io/badge/License-MIT-10b981.svg?style=flat-square)](LICENSE)


> **🚧 Status: Active Development (Work in Progress)** — GhostDive is actively being built and improved. It is **not yet 100% complete or production-perfect**: Android is in ongoing field testing, Linux Desktop is verified in headless CI, and Windows/macOS Desktop builds are currently **Beta / Experimental** awaiting real-hardware testing. Expect rough edges and frequent updates.

**GhostDive** is a zero-root, open-source **Omni-Platform OS AI Agent** spanning **Android**, **Windows**, **macOS**, **Linux**, and an **iPhone/iOS LAN Companion PWA** — engineered from scratch on a **₹0 budget** directly from Termux on a single Android phone.

It pairs a field-tested **Android Kotlin Accessibility Agent (`v5.8.0`)** with a single-binary, zero-C-dependency **Pure-Rust Desktop Engine (`v6.0.0 Core-Rust`)** featuring native Vision (`Pixel-Diff`, `Set-of-Mark`, `4x Sniper-Zoom`), cross-platform OS actuation, TrustZone Red/Yellow/Green safety gates, and an 11-tool JSON-RPC 2.0 MCP server.

## 1-Click Downloads

Pre-built binaries are published automatically via GitHub Actions on [GitHub Releases](https://github.com/praduman-supanekar/GhostDive/releases):

| Platform | Binary | Engine | Verification Status |
| :--- | :--- | :--- | :--- |
| **Android (8.0+)** | `GhostDive-v5.8.0.apk` | Kotlin `AccessibilityService` + Dual ML Kit OCR + 4-Layer Auto-Verifier | **Field-Tested** on real Android 15 hardware (Galaxy A17 5G) |
| **Linux (x64)** | `ghostdive-v6.0-linux-x64` | Pure-Rust `Core-Rust v6.0.0` (`scrot`/`grim` + `xdotool`) | **CI Verified**: `140/140` unit tests + **Real Headless X11 GUI E2E** (`xvfb`) |
| **Windows (x64)** | `ghostdive-v6.0-windows-x64.exe` | Pure-Rust `Core-Rust v6.0.0` (Win32 `user32.dll` / PowerShell) | **Beta / Experimental** (`140/140` CI unit tests; awaiting physical Win hardware test) |
| **macOS (ARM64)** | `ghostdive-v6.0-macos-arm64` | Pure-Rust `Core-Rust v6.0.0` (`screencapture` + `cliclick`/`osascript`) | **Beta / Experimental** (`140/140` CI unit tests; awaiting physical Mac hardware test) |
| **iPhone / iPad** | `ios-companion/` PWA | Zero-install LAN Mesh Remote Controller | **Beta** |

> **Honest Engineering Policy:** Automated unit-test pass counts (`140/140`) and headless Linux X11 GUI E2E runs are never presented as physical Windows/macOS real-world accuracy. Desktop Windows/macOS live GUI actuation remains clearly labeled **Beta / Experimental** until field-tested on real machines.

## Architecture Highlights

### 1. Android Agent (`app/`, `v5.8.0`)
- **4-Layer Auto-Verifier & Strict Judge Critic (`GhostAutoVerifier.kt`)**: Detects OS error toasts (`"Invalid format used."`, `"Couldn't save"`, `"Permission denied"`), verifies accessibility tree state, and runs an independent text-only Strict Completion Judge before declaring a task done.
- **Anti-Poisoning Skill Promotion Gate**: Never saves a failed or error-tainted run into reusable skills.
- **Cool-Phone Thermal OCR**: Caps OCR screenshots to `<=640px` with 1-pass throttling and a 3-step cooldown to keep mid-range phones cool.
- **Zero-Loop & Multi-App Guards**: Working Scratchpad (`saved_fact`), `completedFactApps` reopen blocker, `APP_ALREADY_OPEN` guard, Calculator Keypad Guard (`CALCULATOR_NO_TYPE`), `chain.take(10)` with 200ms Calculator delay, and Ping-Pong Loop Breaker (`pkgTrail`, 22-step cap).
- **Multilingual Voice & Intent Fast-Paths**: Marathi, Hindi, English, and 100+ scripts with false-greeting protection.

### 2. Desktop Core-Rust (`desktop-rust/`, `v6.0.0`)
- **Zero C / OpenSSL Dependencies**: Compiles cleanly into a single stripped release binary on Windows, macOS, and Linux (`serde`, `serde_json`, `ureq` with rustls, `image` PNG/JPEG, `base64`).
- **Pure-Rust Native Vision (`src/vision.rs`)**:
  - `compute_pixel_diff`: Sub-5ms bounding-box pixel diff for thermal frame-skipping and post-click verification.
  - `render_set_of_mark`: Built-in 3×5 bitmap digit renderer drawing high-contrast red `[1][2][3]` UI badges with zero external font files.
  - `crop_sniper_zoom_4x`: 4× precision crop with red crosshair around target coordinates.
  - `encode_base64_jpeg`: Thermal downscaler for low-latency Vision LLM calls.
- **Cross-Platform Native OS Adapter & Actuator (`src/os_adapter.rs`, `src/actuator.rs`)**: Native screen capture, app/URL launching, and mouse/keyboard actuation gated by **TrustZone Safety** (`Red` = hard-blocked on banking/UPI/password managers, `Yellow` = requires `--allow-yellow`, `Green` = allowed).
- **Autonomous Vision-Action Loop (`src/agent_loop.rs`)**: `ghostdive --run "<goal>"` captures screen → thermal JPEG → Vision LLM → JSON action parser → `LoopGuard` → `TrustZone` gate → native actuator → pixel-diff check (supports `--dry-run` and `--max-steps`).
- **Pro-App Fast Paths (`src/pro_apps.rs`)**: Headless Blender Cycles `.py` script generation, Photoshop/Lightroom/Illustrator/Premiere shortcut hints, and Chrome CDP (`9222`) routing.

## Quickstart (Desktop Core-Rust v6.0.0)

```bash
# 1. Verify binary, OS capabilities & 140 automated unit checks
./ghostdive --version
./ghostdive --os-caps
./ghostdive --self-test

# 2. Configure a free AI provider (Gemini Free Tier or Groq Vision)
export GHOSTDIVE_PROVIDER=gemini
export GHOSTDIVE_API_KEY="YOUR_GEMINI_KEY"

# Or Groq Vision (defaults to active qwen/qwen3.8-27b; text defaults to openai/gpt-oss-120b)
# export GHOSTDIVE_PROVIDER=groq
# export GHOSTDIVE_API_KEY="YOUR_GROQ_KEY"

# 3. Safe 1-step dry-run (plans without clicking)
./ghostdive --run "Open Chrome and search weather" --dry-run

# 4. Live autonomous run
./ghostdive --run "Open Chrome and search weather" --max-steps 15
```

## Supported Free AI Models (Verified Dec 2026)

| Provider | Vision Model | Fast Text / Judge Model | Cost |
| :--- | :--- | :--- | :--- |
| **Google Gemini** | `gemini-2.5-flash` | `gemini-2.5-flash` | Free Tier |
| **Groq** | `qwen/qwen3.8-27b` | `openai/gpt-oss-120b` / `openai/gpt-oss-20b` | Free Tier |
| **Ollama (Local)** | Local Vision | `llama3.2` | 100% Offline / ₹0 |
| **OpenRouter / OpenAI** | Custom `GHOSTDIVE_MODEL` | Custom `GHOSTDIVE_MODEL` | BYO Key |

## MCP Server (11 Native Tools)

Start the JSON-RPC 2.0 stdio MCP server for Claude Desktop, Cursor, or Windsurf:

```bash
./ghostdive --mcp
```

Exposed tools: `run_desktop_task`, `verify_task_completion`, `check_trust_zone`, `get_pro_app_shortcuts`, `generate_blender_script`, `get_evolution_stats`, `run_accuracy_benchmark`, `get_os_capabilities`, `render_som_preview`, `parse_agent_step`, `execute_action_plan`.

## Repository Layout

```text
GhostDive/
├── app/                     # Android Kotlin Accessibility Agent (v5.8.0)
├── desktop-rust/            # Pure-Rust 3-OS Desktop Agent (v6.0.0 Core-Rust)
├── desktop/                 # Legacy Python Desktop Agent (Beta)
├── ios-companion/           # iPhone / iPad LAN Remote PWA
├── .github/workflows/       # Automated CI/CD (Android APK + 3-OS Rust + Linux X11 GUI E2E + Releases)
├── CHANGELOG.md             # Full version history (v5.6.0 -> v5.8.0 Android & v6.0.0 Core-Rust)
└── LICENSE                  # MIT License
```

## License

MIT License — see [LICENSE](LICENSE). Built with zero budget by [Praduman Supanekar](https://github.com/praduman-supanekar).
