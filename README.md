# GhostDive v5.5.2 — Omni-Platform Self-Improving OS AI Agent

[![Release](https://img.shields.io/github/v/release/praduman-supanekar/GhostDive?style=flat-square&color=0ea5e9)](https://github.com/praduman-supanekar/GhostDive/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-22c55e.svg?style=flat-square)](LICENSE)
[![Platforms](https://img.shields.io/badge/Platforms-Android%20%7C%20Windows%20%7C%20macOS%20%7C%20Linux%20%7C%20iOS%20PWA-6366f1?style=flat-square)](https://github.com/praduman-supanekar/GhostDive/releases)
[![MCP Server](https://img.shields.io/badge/MCP%20Server-7%20Tools-f59e0b?style=flat-square)](#mcp-server-7-tools)
[![Languages](https://img.shields.io/badge/Languages-100%2B%20Global%20Scripts-ec4899?style=flat-square)](#global-100-languages)

**GhostDive** is a lightweight, zero-root, open-source **Self-Improving AI Agent** that sees and controls **Android, Windows, macOS, and Linux** (plus an iPhone/iOS LAN Remote PWA) — built from scratch on a ₹0 budget from Termux on a single Android phone.

It combines **0ms local reflexes**, **0.1s OS Intent deep-links**, **offline dual-script OCR**, **3 KB zero-LLM replayable skills**, **autonomous UI bug-hunting**, and a **local self-improving Evolution Engine** that learns from mistakes and self-heals drifted UI coordinates.

---

## 1-Click Downloads

Download pre-built binaries directly from [GitHub Releases](https://github.com/praduman-supanekar/GhostDive/releases):

| Platform | Binary | Engine |
| :--- | :--- | :--- |
| **Android (8.0+)** | `GhostDive-v5.5.2.apk` | Kotlin `AccessibilityService` + Dual ML Kit OCR + Intent Bypass |
| **Windows (10/11)** | `GhostDive-Desktop-Windows.exe` | Persistent PowerShell UIA Daemon (~20× faster) + Chrome CDP + SoM Vision |
| **macOS (Apple Silicon / Intel)** | `GhostDive-Desktop-macOS` | Native PyObjC `AXUIElement` fast-path + `osascript` fallback + SoM Vision |
| **Linux (X11 + Wayland)** | `GhostDive-Desktop-Linux` | AT-SPI2 + `ydotool`/`wtype`/`grim` Wayland backend + X11 fallback |
| **iPhone / iPad** | `ios-companion/` PWA | Zero-install LAN Mesh Remote Controller |

---

## Key Capabilities (v5.5.2)

### 1. Self-Improving Evolution Engine (`GhostEvolutionEngine`)
- **Auto-Reflexion & Mistake-Avoidance:** Records stalled/failed actions per app (`ghost_evolution.json` / `~/.ghostdive/evolution.json`, < 20 KB) and injects `AVOID [...]` constraints into future prompts so the agent never repeats the same mistake.
- **Auto-Skill Crystallization:** Automatically turns successful multi-step runs into reusable playbooks with confidence counters.
- **Self-Healing Coordinate Drift Repair:** When an app update shifts a button (`>= 18px`), semantic matching locates it live and saves the healed coordinates back to disk.
- **Adaptive Per-App Speed Self-Tuner:** Dynamically optimizes settle delays per app based on observed UI latency.
- **0ms Evolution IQ Scorecard:** Say `"evolution stats"` / `"स्वतः सुधारणा दाखव"` on Android or run `--evolution` on Desktop.

### 2. Ultra-Accuracy Precision Lock & Sniper-Turbo
- **Zero-Misclick Pre-Tap Semantic Lock:** 1ms before tapping/clicking, verifies the live OS accessibility tree and auto-retargets if a popup or scroll shifted the button.
- **Post-Click 0ms Native `ACTION_CLICK` Auto-Rescue:** If a gesture tap produces zero UI change within 320ms on Android, immediately triggers native Accessibility `ACTION_CLICK` with 0 extra LLM calls.
- **Android Dual Offline ML Kit OCR:** Offline Latin + Devanagari (Marathi/Hindi) OCR automatically rescues sparse WebViews, Flutter canvases, PDFs, and games.
- **0.1s Android OS Intent Bypass (`GhostIntentBypass.kt`):** Executes Settings, exact Alarms, Google Maps navigation, YouTube searches, URLs, and direct WhatsApp chats natively in ~100ms with 0 LLM calls.
- **Desktop Chrome/Edge CDP Bridge (`localhost:9222`) + 4× Sniper Zoom-Crop:** Direct browser tab/DOM awareness plus 4× crosshair zoom-crop for tiny canvas icons.
- **Real `ImageChops` Delta-Region Diff Hint + Pre-Done Sub-Goal Critic:** Highlights newly changed screen regions (`CHANGED_REGION`) and audits incomplete multi-step checklists before allowing `done`.

### 3. GhostLearn ("Show Once, Replay Forever")
- Say `"record skill morning_check"`, perform the workflow once, say `"stop recording"`.
- Saves as a ~3 KB `.ghostskill` JSON file and replays semantically forever with **0 API calls**.

### 4. Autonomous QA Bug-Hunter
- Say `"qa test"` / `"find bugs"` on Android or run Desktop QA mode.
- Safely probes non-destructive UI controls (skipping financial/delete keywords across 15+ languages), detects dead/unresponsive buttons and missing Accessibility labels, and exports a Markdown bug report.

### 5. Bring Any AI Brain (All 6 Providers + 3 Speed Tiers)
- Supports **Gemini**, **Groq**, **OpenAI**, **Claude**, **OpenRouter**, and **100% Local Ollama** (offline privacy).
- **3 Adaptive Speed Tiers:** `FREE_TURBO` (₹0 Dual-Brain), `PAID_HYPER` (4× Action Chaining, 120ms), and `LOCAL_OLLAMA`.

### Global 100+ Languages
- Universal Unicode digit normalization (Devanagari, Arabic, Persian, Bengali, Tamil, CJK full-width) and 0ms multilingual reflexes across 15+ major languages (English, Marathi, Hindi, Spanish, French, German, Portuguese, Japanese, Korean, Chinese, Arabic, Russian, Turkish, Indonesian, Italian).

---

## Desktop Pro CLI & Quick Start

```bash
# Run from source (Windows / macOS / Linux)
pip install -r desktop/requirements.txt
python3 desktop/ghostdive_desktop.py

# Useful CLI modes
python3 desktop/ghostdive_desktop.py --self-test    # CI smoke test
python3 desktop/ghostdive_desktop.py --benchmark    # 50-check accuracy & speed self-audit
python3 desktop/ghostdive_desktop.py --evolution    # Print Self-Improving Evolution IQ stats
python3 desktop/ghostdive_desktop.py --cdp-check    # Check Chrome/Edge CDP on port 9222
python3 desktop/ghostdive_desktop.py --guide        # Visual spotlight mode (highlights without clicking)
python3 desktop/ghostdive_desktop.py --headless     # Run LAN Mesh server without GUI
```

### MCP Server (7 Tools)

Connect GhostDive Desktop Pro directly to Claude Desktop, Cursor, or any MCP client via stdio:

```bash
python3 desktop/ghostdive_desktop.py --mcp
```

Exposed MCP tools: `desktop_observe`, `desktop_click`, `desktop_type`, `desktop_hotkey`, `desktop_open`, `get_evolution_stats`, and `mesh_phone_goal`.

---

## Safety & Privacy First
- **Privacy Lock (Android):** Automatically halts and locks whenever Banking/UPI apps open.
- **Physical Hardware Emergency Stop:** Press **Volume-Down × 2** (Android) or **Esc × 2** / top pill **STOP** button anytime.
- **Human Mouse-Yield (Desktop):** Moving your physical mouse immediately pauses automation.
- **Global High-Risk Confirm Gate:** Explicit confirmation required before payments, transfers, deletes, or `run_script` shell commands across 15+ languages.

---

## License

Released under the [MIT License](LICENSE). Built by [Praduman Supanekar](https://github.com/praduman-supanekar).
