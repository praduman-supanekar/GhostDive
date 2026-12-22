<p align="center">
  <img src="assets/ghostdive-logo.svg" width="112" height="112" alt="GhostDive Logo" />
</p>

<h1 align="center">GhostDive</h1>

<p align="center">
  <strong>Open-source, Zero-Root Android Phone-Use AI Agent.</strong><br/>
  Millisecond local Accessibility clicks with any model — built 100% on Android at ₹0.
</p>

<p align="center">
  <a href="https://github.com/praduman-supanekar/GhostDive/releases"><img src="https://img.shields.io/badge/release-v3.2.0-FAFAFA?style=flat-square&labelColor=18181B" alt="Release" /></a>
  <img src="https://img.shields.io/badge/platform-Android%20%7C%20Windows%20%7C%20macOS%20%7C%20Linux-34D399?style=flat-square&labelColor=18181B" alt="Platform" />
  <img src="https://img.shields.io/badge/models-Groq%20%7C%20Gemini%20%7C%20OpenAI%20%7C%20Claude%20%7C%20Ollama-60A5FA?style=flat-square&labelColor=18181B" alt="BYOM" />
  <img src="https://img.shields.io/badge/cost-%E2%82%B90%20Free%20Tier-EAB308?style=flat-square&labelColor=18181B" alt="Cost" />
</p>

---

### Why GhostDive?

Desktop agents like **OpenAI Skydive** and **DeskDive** stop at Linux, macOS, and Windows. **GhostDive** brings the same lightweight, native, BYOM (Bring Your Own Model) execution directly to **Android** — without root, without ADB, and without burning vision tokens on every tap.

### Core Architecture (`v3.2.0`)

- **2D Spatial Text-Vision (`SpatialScreenMapper.kt`):** Converts Android's live Accessibility tree into a numbered `[TOP_BAR]`, `[MAIN_CONTENT]`, `[BOTTOM_NAV]` spatial map with **`[H-ROW]` horizontal carousel grouping** and bullseye `node_id` center tapping — cutting Vision API calls by ~95%.
- **Universal Loop Immunity (`SpatialMemoryEngine.kt`):** Tracks page anchors, scroll depth, `PAGE_DRIFT`, `ALREADY_TRIED_ON_THIS_SCREEN` blacklists, `A→B→A` cycles, and `scroll_to_top` recovery across every app with zero hardcoded app rules.
- **Hands-Free Close-Voice Barge-In & Voice Permission Gate (`GeminiVoiceEngine.kt`):** Peak-drop adaptive VAD + always-on mid-task live voice steering (Marathi, Hindi, Hinglish, English) and hands-free `"Allow"` / `"Deny"` safety approvals.
- **Live Pause / Resume & Vector Drawing Engine:** Pause and take manual control mid-task anytime, plus native `draw_circle` and multi-stroke `draw_path` gestures for canvas apps (like Samsung PENUP).
- **Zero-Trust Privacy & UPI Safety (`TrustZones.kt`):** Automatically blocks banking/UPI/password screens (RED zone) and enforces explicit user approval before calls, messages, posts, or destructive actions.
- **Matte Obsidian & Titanium UI:** Dynamic Island top voice pill, Spotlight Command Console, and Stealth Phantom animated floating overlay.

### Supported Models (BYOM — ₹0 Free Tier Ready)

| Provider | Fast Text / Spatial Models | Vision Escalation | Voice |
| :--- | :--- | :--- | :--- |
| **Groq** | `openai/gpt-oss-20b` (1000 tok/s) · `openai/gpt-oss-120b` | `qwen/qwen3.8-27b` | Free Tier |
| **Google Gemini** | `gemini-3.5-flash-lite` · `gemini-3.8-flash` · `gemini-4-hydrogen` | Native Multimodal | Gemini Audio + `Kore` TTS |
| **OpenAI / Claude / OpenRouter / Ollama** | Any custom endpoint & model ID | Supported | BYOK |

### Download & Install (1-Click APK)

1. Download the latest **`GhostDive-v3.2.0.apk`** from [Releases](../../releases) (or [GitHub Actions](../../actions)).
2. Install on Android 11+ (fixed signing key supports 1-tap in-place upgrades).
3. Grant **Accessibility Service** + **Display over other apps** + **Microphone** permissions, add your free Groq or Gemini API key, and speak or type your command.

---

Built 100% on an Android phone (Termux + GitHub Actions) at ₹0 by [Praduman Supanekar](https://github.com/praduman-supanekar).


### Cross-Platform Desktop Builds (`v3.2.0`)

| Platform | 1-Click Binary | Capabilities |
| :--- | :--- | :--- |
| **Android 11+** | `GhostDive-v3.2.0.apk` | Full Zero-Root Phone Agent + 4-Tab Surgical UI + Mesh Hub |
| **Windows** | `GhostDive-Desktop-Windows.exe` | Native Desktop Agent + Matte Obsidian Spotlight + LAN Mesh Server |
| **Linux** | `GhostDive-Desktop-Linux` | Native Desktop Agent + Headless Watchdog + LAN Mesh Server |
| **macOS** | `GhostDive-Desktop-macOS` | Native Desktop Agent + LAN Mesh Server |
