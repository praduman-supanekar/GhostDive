#!/usr/bin/env python3
"""
GhostDive Desktop v3.2.0 — Cross-Platform AI Desktop Agent & Local LAN Mesh Node
Supports Windows, macOS, and Linux | Zero-Cloud LAN Mesh (Android & iPhone Companion) | BYOM (Groq / Gemini / OpenAI / Ollama)
"""
import argparse
import base64
import io
import json
import os
import platform
import secrets
import socket
import sqlite3
import sys
import threading
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

VERSION = "3.2.0"
DATA_DIR = Path.home() / ".ghostdive"
DATA_DIR.mkdir(parents=True, exist_ok=True)
CONFIG_PATH = DATA_DIR / "config.json"
HISTORY_DB = DATA_DIR / "history.db"

# Optional desktop automation libs (graceful fallback for headless CI --self-test)
try:
    import pyautogui
    pyautogui.FAILSAFE = True
    pyautogui.PAUSE = 0.08
except Exception:
    pyautogui = None

try:
    import mss
    from PIL import Image
except Exception:
    mss = None
    Image = None

try:
    import pyperclip
except Exception:
    pyperclip = None


# ── Ultra-Low-Memory 7-Day Rolling SQLite History (<150 KB) ───────────────────
class HistoryStore:
    def __init__(self, db_path: Path):
        self.db_path = db_path
        self.lock = threading.Lock()
        with self._conn() as c:
            c.execute(
                "CREATE TABLE IF NOT EXISTS history (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, device TEXT, summary TEXT)"
            )

    def _conn(self):
        return sqlite3.connect(str(self.db_path), timeout=5)

    def add(self, summary: str, device: str = "Desktop"):
        now_ms = int(time.time() * 1000)
        cutoff = now_ms - 7 * 24 * 3600 * 1000
        with self.lock, self._conn() as c:
            c.execute("INSERT INTO history (ts, device, summary) VALUES (?, ?, ?)", (now_ms, device, summary[:140]))
            c.execute("DELETE FROM history WHERE ts < ?", (cutoff,))
            c.execute("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY id DESC LIMIT 250)")

    def list_recent(self, only_today: bool = False, limit: int = 80):
        if only_today:
            lt = time.localtime()
            midnight = time.mktime((lt.tm_year, lt.tm_mon, lt.tm_mday, 0, 0, 0, 0, 0, -1))
            cutoff = int(midnight * 1000)
        else:
            cutoff = int((time.time() - 7 * 24 * 3600) * 1000)
        with self.lock, self._conn() as c:
            rows = c.execute(
                "SELECT ts, device, summary FROM history WHERE ts >= ? ORDER BY id DESC LIMIT ?",
                (cutoff, limit),
            ).fetchall()
        return [{"ts": r[0], "device": r[1], "summary": r[2]} for r in rows]


def load_config() -> dict:
    defaults = {
        "provider": "groq",
        "model": "qwen/qwen3.8-27b",
        "api_key": os.environ.get("GROQ_API_KEY") or os.environ.get("GEMINI_API_KEY") or "",
        "base_url": "",
        "mesh_port": 8765,
        "pair_token": secrets.token_hex(3).upper(),
    }
    if CONFIG_PATH.exists():
        try:
            saved = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
            defaults.update(saved)
        except Exception:
            pass
    else:
        save_config(defaults)
    return defaults


def save_config(cfg: dict):
    CONFIG_PATH.write_text(json.dumps(cfg, indent=2), encoding="utf-8")


def get_lan_ip() -> str:
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


# ── BYOM Desktop Agent Engine (Groq / Gemini / OpenAI / Ollama) ───────────────
class DesktopAgent:
    def __init__(self, cfg: dict, history: HistoryStore):
        self.cfg = cfg
        self.history = history
        self.running = False
        self.paused = False
        self.status = "IDLE"
        self.last_alert = ""
        self._stop_flag = False

    def capture_screen_b64(self):
        if mss is None or Image is None:
            return None, (1920, 1080)
        with mss.mss() as sct:
            mon = sct.monitors[1]
            raw = sct.grab(mon)
            img = Image.frombytes("RGB", raw.size, raw.bgra, "raw", "BGRX")
            orig_w, orig_h = img.size
            img.thumbnail((1024, 1024))
            buf = io.BytesIO()
            img.save(buf, format="JPEG", quality=68)
            return base64.b64encode(buf.getvalue()).decode("ascii"), (orig_w, orig_h)

    def _call_llm(self, prompt: str, b64_img: str | None) -> dict:
        prov = self.cfg.get("provider", "groq").lower()
        api_key = self.cfg.get("api_key", "").strip()
        model = self.cfg.get("model", "qwen/qwen3.8-27b").strip()
        if not api_key and prov != "ollama":
            return {"action": "done", "reason": "Missing API key in ~/.ghostdive/config.json"}

        if prov == "gemini":
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
            parts = [{"text": prompt}]
            if b64_img:
                parts.append({"inline_data": {"mime_type": "image/jpeg", "data": b64_img}})
            payload = {"contents": [{"parts": parts}], "generationConfig": {"temperature": 0.15}}
            headers = {"Content-Type": "application/json"}
        else:
            if prov == "groq":
                url = "https://api.groq.com/openai/v1/chat/completions"
            elif prov == "ollama":
                url = (self.cfg.get("base_url") or "http://127.0.0.1:11434/v1").rstrip("/") + "/chat/completions"
            else:
                url = (self.cfg.get("base_url") or "https://api.openai.com/v1").rstrip("/") + "/chat/completions"
            content = [{"type": "text", "text": prompt}]
            if b64_img:
                content.append({"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{b64_img}"}})
            payload = {
                "model": model,
                "temperature": 0.15,
                "max_tokens": 512,
                "response_format": {"type": "json_object"},
                "messages": [{"role": "user", "content": content}],
            }
            headers = {"Content-Type": "application/json", "Authorization": f"Bearer {api_key}"}

        req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers=headers, method="POST")
        with urllib.request.urlopen(req, timeout=25) as resp:
            data = json.loads(resp.read().decode("utf-8"))

        if prov == "gemini":
            txt = data["candidates"][0]["content"]["parts"][0]["text"]
        else:
            txt = data["choices"][0]["message"]["content"]

        txt = txt.strip()
        if txt.startswith("```"):
            txt = txt.split("\n", 1)[-1].rsplit("```", 1)[0].strip()
        return json.loads(txt)

    def run_goal(self, goal: str, source_device: str = "Desktop"):
        if self.running:
            return "Busy: another task is running"
        self.running = True
        self.paused = False
        self._stop_flag = False
        self.status = f"Running: {goal[:48]}"
        self.history.add(f"Goal: {goal}", device=source_device)
        steps_log = []
        try:
            for step_num in range(1, 21):
                while self.paused and not self._stop_flag:
                    self.status = "Paused"
                    time.sleep(0.25)
                if self._stop_flag:
                    self.status = "Stopped"
                    self.history.add(f"Stopped: {goal}", device=source_device)
                    return "Stopped by user"

                b64, (sw, sh) = self.capture_screen_b64()
                prompt = (
                    f"You are GhostDive Desktop v{VERSION} on {platform.system()} ({sw}x{sh}).\n"
                    f"GOAL: {goal}\n"
                    f"HISTORY: {steps_log[-6:]}\n"
                    "Return ONLY strict JSON: "
                    '{"action":"click|double_click|type|hotkey|scroll|wait|done","x":0,"y":0,"text":"","keys":[],"dy":0,"reason":"brief"}'
                )
                step = self._call_llm(prompt, b64)
                act = step.get("action", "done")
                reason = step.get("reason", "")
                self.status = f"Step {step_num}: {act} ({reason[:32]})"
                steps_log.append(f"S{step_num}:{act}({reason[:30]})")

                if act == "done":
                    self.last_alert = f"Done: {reason or goal}"
                    self.history.add(self.last_alert, device=source_device)
                    return self.last_alert
                if pyautogui is not None:
                    x, y = int(step.get("x", 0)), int(step.get("y", 0))
                    if act == "click" and x > 0 and y > 0:
                        pyautogui.click(x, y)
                    elif act == "double_click" and x > 0 and y > 0:
                        pyautogui.doubleClick(x, y)
                    elif act == "type":
                        pyautogui.write(str(step.get("text", "")), interval=0.02)
                    elif act == "hotkey":
                        keys = [str(k) for k in step.get("keys", []) if k]
                        if keys:
                            pyautogui.hotkey(*keys)
                    elif act == "scroll":
                        pyautogui.scroll(int(step.get("dy", -300)))
                    elif act == "wait":
                        time.sleep(2.0)
                time.sleep(0.45)
            return "Reached step limit"
        except Exception as e:
            self.last_alert = f"Error: {e}"
            self.history.add(self.last_alert, device=source_device)
            return self.last_alert
        finally:
            self.running = False
            self.paused = False
            self.status = "IDLE"


# ── GhostDive Mesh Local LAN Bridge (Phone <-> Laptop <-> iPhone) ─────────────
def start_mesh_server(agent: DesktopAgent, history: HistoryStore, cfg: dict):
    port = int(cfg.get("mesh_port", 8765))
    token = str(cfg.get("pair_token", "")).strip()

    class MeshHandler(BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            return

        def _send(self, code: int, body: dict):
            raw = json.dumps(body).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _auth_ok(self) -> bool:
            if not token:
                return True
            hdr = self.headers.get("X-GhostDive-Token", "").strip()
            return hdr == token

        def do_OPTIONS(self):
            self.send_response(204)
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Headers", "Content-Type, X-GhostDive-Token")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.end_headers()

        def do_GET(self):
            if self.path == "/status":
                self._send(200, {
                    "app": "GhostDive Desktop",
                    "version": VERSION,
                    "os": platform.system(),
                    "host": socket.gethostname(),
                    "status": agent.status,
                    "running": agent.running,
                    "paused": agent.paused,
                    "last_alert": agent.last_alert,
                })
                return
            if not self._auth_ok():
                self._send(401, {"error": "Invalid X-GhostDive-Token"})
                return
            if self.path == "/clipboard":
                txt = pyperclip.paste() if pyperclip else ""
                self._send(200, {"text": txt})
            elif self.path.startswith("/history"):
                today = "today=1" in self.path
                self._send(200, {"entries": history.list_recent(only_today=today)})
            else:
                self._send(404, {"error": "Not found"})

        def do_POST(self):
            if not self._auth_ok():
                self._send(401, {"error": "Invalid X-GhostDive-Token"})
                return
            length = int(self.headers.get("Content-Length", "0"))
            data = json.loads(self.rfile.read(length).decode("utf-8") or "{}") if length > 0 else {}

            if self.path == "/otp":
                code = str(data.get("otp", "")).strip()
                if code and pyautogui is not None:
                    pyautogui.write(code, interval=0.02)
                history.add(f"OTP Teleported ({len(code)} digits)", device="Mesh")
                self._send(200, {"ok": True, "typed": len(code)})
            elif self.path == "/clipboard":
                txt = str(data.get("text", ""))
                if pyperclip is not None:
                    pyperclip.copy(txt)
                history.add(f"Clipboard synced ({len(txt)} chars)", device="Mesh")
                self._send(200, {"ok": True})
            elif self.path == "/run":
                goal = str(data.get("goal", "")).strip()
                if not goal:
                    self._send(400, {"error": "Missing goal"})
                    return
                threading.Thread(target=agent.run_goal, args=(goal, "Phone->Laptop"), daemon=True).start()
                self._send(202, {"ok": True, "accepted": goal})
            elif self.path == "/pause":
                agent.paused = True
                self._send(200, {"ok": True, "paused": True})
            elif self.path == "/resume":
                agent.paused = False
                self._send(200, {"ok": True, "paused": False})
            elif self.path == "/stop":
                agent._stop_flag = True
                self._send(200, {"ok": True, "stopped": True})
            else:
                self._send(404, {"error": "Not found"})

    srv = ThreadingHTTPServer(("0.0.0.0", port), MeshHandler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


# ── Minimalist Matte Obsidian Desktop Spotlight GUI (tkinter) ─────────────────
def launch_gui(agent: DesktopAgent, history: HistoryStore, cfg: dict, lan_url: str):
    import tkinter as tk

    root = tk.Tk()
    root.title(f"GhostDive Desktop v{VERSION}")
    root.geometry("480x360")
    root.configure(bg="#09090B")

    tk.Label(root, text="GhostDive Desktop", fg="#FAFAFA", bg="#09090B", font=("Segoe UI", 16, "bold")).pack(anchor="w", padx=20, pady=(18, 2))
    tk.Label(root, text=f"Mesh LAN: {lan_url}  •  Token: {cfg.get('pair_token')}", fg="#A1A1AA", bg="#09090B", font=("Consolas", 9)).pack(anchor="w", padx=20, pady=(0, 12))

    entry = tk.Entry(root, bg="#141418", fg="#FAFAFA", insertbackground="#FAFAFA", relief="flat", font=("Segoe UI", 11))
    entry.pack(fill="x", padx=20, ipady=10)
    entry.insert(0, "Ask GhostDive Desktop anything...")

    status_var = tk.StringVar(value="Ready • Mesh Server Online")

    def on_run():
        g = entry.get().strip()
        if not g or g.startswith("Ask GhostDive"):
            return
        status_var.set("Running...")
        threading.Thread(target=lambda: status_var.set(agent.run_goal(g, "Desktop")), daemon=True).start()

    btn_row = tk.Frame(root, bg="#09090B")
    btn_row.pack(fill="x", padx=20, pady=12)
    tk.Button(btn_row, text="Run →", command=on_run, bg="#FAFAFA", fg="#09090B", relief="flat", font=("Segoe UI", 10, "bold"), padx=18, pady=7).pack(side="left")
    tk.Button(btn_row, text="Pause", command=lambda: setattr(agent, "paused", not agent.paused), bg="#18181D", fg="#FAFAFA", relief="flat", padx=14, pady=7).pack(side="left", padx=8)
    tk.Button(btn_row, text="Stop", command=lambda: setattr(agent, "_stop_flag", True), bg="#18181D", fg="#F87171", relief="flat", padx=14, pady=7).pack(side="left")

    tk.Label(root, textvariable=status_var, fg="#A1A1AA", bg="#111114", anchor="w", padx=12, pady=10, font=("Segoe UI", 9)).pack(fill="x", padx=20, pady=(8, 14))
    root.mainloop()


def main():
    parser = argparse.ArgumentParser(description="GhostDive Desktop Agent & Local LAN Mesh Node")
    parser.add_argument("--headless", action="store_true", help="Run Mesh LAN server without GUI")
    parser.add_argument("--self-test", action="store_true", help="Run CI smoke test and exit")
    args = parser.parse_args()

    cfg = load_config()
    history = HistoryStore(HISTORY_DB)
    agent = DesktopAgent(cfg, history)

    if args.self_test:
        history.add("CI Self-Test OK", device="CI")
        entries = history.list_recent(only_today=True)
        assert len(entries) >= 1
        print(f"GhostDive Desktop v{VERSION} self-test PASSED on {platform.system()} ({platform.machine()})")
        return

    srv = start_mesh_server(agent, history, cfg)
    lan_url = f"http://{get_lan_ip()}:{cfg.get('mesh_port', 8765)}"
    print(f"GhostDive Desktop v{VERSION} Mesh Online -> {lan_url} | Token: {cfg.get('pair_token')}")

    if args.headless:
        try:
            while True:
                time.sleep(1)
        except KeyboardInterrupt:
            srv.shutdown()
    else:
        launch_gui(agent, history, cfg, lan_url)


if __name__ == "__main__":
    main()
