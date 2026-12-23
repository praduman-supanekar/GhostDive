# GhostDive Core-Rust v6.0.0 (Windows, macOS, Linux)

Single-binary, zero-C-dependency Rust desktop AI agent with native Pure-Rust Vision (`Pixel-Diff`, `Set-of-Mark`, `4x Sniper-Zoom`, thermal JPEG downscaler), cross-platform OS actuator, TrustZone Red/Yellow safety gates, and an 11-tool JSON-RPC 2.0 MCP server.

## Verification Status (Honest Breakdown)
- **Automated Unit Suite (`140/140`)**: Compiled and verified in GitHub Actions CI across `windows-latest`, `macos-latest`, and `ubuntu-latest`.
- **Headless Linux X11 GUI E2E (`--gui-e2e`)**: Verified in CI (`xvfb` + `scrot` + `xdotool` + live Tkinter button window → screenshot → Set-of-Mark → real click → `Pixel-Diff > 50`).
- **Windows & macOS Live GUI Actuation**: Currently **Beta / Experimental** until field-tested on physical Windows/macOS hardware.

## Quickstart (Download from GitHub Releases)
Download the native binary for your OS from [GitHub Releases (`v6.0.0-core-rust`)](https://github.com/praduman-supanekar/GhostDive/releases):
- **Windows**: `ghostdive-v6.0-windows-x64.exe`
- **macOS (Apple Silicon)**: `ghostdive-v6.0-macos-arm64`
- **Linux (x64)**: `ghostdive-v6.0-linux-x64`

### 1. Verify Installation
```bash
./ghostdive --version
./ghostdive --os-caps
./ghostdive --self-test
```

### 2. Run Autonomous Vision-Action Loop (Free Gemini or Groq Vision)
```bash
# Option A: Gemini Free Tier
export GHOSTDIVE_PROVIDER=gemini
export GHOSTDIVE_API_KEY="YOUR_GEMINI_KEY"

# Option B: Groq Vision (qwen/qwen3.8-27b default)
export GHOSTDIVE_PROVIDER=groq
export GHOSTDIVE_API_KEY="YOUR_GROQ_KEY"

# Safe dry-run first (plans 1 step without clicking)
./ghostdive --run "Open Chrome and search weather" --dry-run

# Live autonomous run
./ghostdive --run "Open Chrome and search weather" --max-steps 15
```

### 3. Use as MCP Server (Claude Desktop / Cursor / Windsurf)
```bash
./ghostdive --mcp
```
