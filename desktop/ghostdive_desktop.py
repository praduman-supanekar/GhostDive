#!/usr/bin/env python3
"""
GhostDive Desktop v3.4.0 — Zero-Cost, BYOM Cross-Platform AI Agent & Zero-Touch Mesh Node
Runs natively on Windows, macOS, and Linux.
- Ultra-Low-RAM 7-Day Auto-Pruned SQLite History (<150 KB, max 250 rows)
- Zero-Touch UDP Auto-Discovery Beacon (:8766) — No QR or IP typing needed
- Local LAN + Anywhere 5G Tunnel Mesh Server (:8765):
  /status, /otp, /clipboard, /file (GhostBeam), /screenshot (Watchdog Peek),
  /run (with Split-Brain phone_followup), /pause, /resume, /stop, /history
"""

import argparse
import base64
import io
import json
import os
import platform
import re
import secrets
import socket
import sqlite3
import sys
import threading
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

try:
    import pyautogui
    pyautogui.FAILSAFE = True
except Exception:
    pyautogui = None

try:
    import pyperclip
except Exception:
    pyperclip = None

try:
    from PIL import Image, ImageGrab
except Exception:
    Image = None
    ImageGrab = None


VERSION = "3.4.0"
DISCOVERY_PORT = 8766
APP_DIR = Path.home() / ".ghostdive"
APP_DIR.mkdir(parents=True, exist_ok=True)
DB_PATH = APP_DIR / "history.db"
CFG_PATH = APP_DIR / "config.json"
DROP_DIR = Path.home() / "Downloads" / "GhostDive"


def load_config() -> dict:
    if CFG_PATH.exists():
        try:
            return json.loads(CFG_PATH.read_text(encoding="utf-8"))
        except Exception:
            pass
    cfg = {
        "provider": "gemini",
        "gemini_key": os.environ.get("GEMINI_API_KEY", ""),
        "groq_key": os.environ.get("GROQ_API_KEY", ""),
        "pair_token": secrets.token_hex(3).upper(),
        "mesh_port": 8765,
    }
    CFG_PATH.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
    return cfg


def get_lan_ip() -> str:
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


def sanitize_filename(name: str) -> str:
    base = Path(name or "ghostbeam_file.bin").name
    clean = re.sub(r"[^A-Za-z0-9._-]", "_", base).strip("._")
    return clean[:120] or f"drop_{int(time.time())}.bin"


class HistoryStore:
    """Ultra-Low-RAM 7-Day Auto-Pruned SQLite History (<150 KB, max 250 rows)."""

    def __init__(self, db_path: Path):
        self.db_path = db_path
        self._lock = threading.Lock()
        with self._conn() as c:
            c.execute(
                "CREATE TABLE IF NOT EXISTS activity_log ("
                "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                "ts INTEGER NOT NULL, "
                "device TEXT NOT NULL, "
                "summary TEXT NOT NULL)"
            )
            c.commit()

    def _conn(self):
        return sqlite3.connect(str(self.db_path), timeout=5)

    def add(self, summary: str, device: str = "Desktop"):
        now_ms = int(time.time() * 1000)
        cutoff = now_ms - 7 * 24 * 60 * 60 * 1000
        with self._lock, self._conn() as c:
            c.execute(
                "INSERT INTO activity_log (ts, device, summary) VALUES (?, ?, ?)",
                (now_ms, device, summary[:140]),
            )
            c.execute("DELETE FROM activity_log WHERE ts < ?", (cutoff,))
            c.execute(
                "DELETE FROM activity_log WHERE id NOT IN "
                "(SELECT id FROM activity_log ORDER BY ts DESC LIMIT 250)"
            )
            c.commit()

    def list_recent(self, only_today: bool = False, limit: int = 120) -> list:
        cutoff = int((time.time() - (86400 if only_today else 7 * 86400)) * 1000)
        with self._lock, self._conn() as c:
            rows = c.execute(
                "SELECT ts, device, summary FROM activity_log WHERE ts >= ? ORDER BY ts DESC LIMIT ?",
                (cutoff, limit),
            ).fetchall()
        return [{"ts": r[0], "device": r[1], "summary": r[2]} for r in rows]


class DesktopAgent:
    """Cross-platform visual/action agent with Pause/Resume/Stop, Watchdog & Split-Brain Relay."""

    def __init__(self, cfg: dict, history: HistoryStore):
        self.cfg = cfg
        self.history = history
        self.running = False
        self.paused = False
        self._stop_flag = False
        self.status = "IDLE"
        self.event_id = 0
        self.last_alert = ""
        self._relay_lock = threading.Lock()
        self._pending_phone_goals: list[str] = []

    def emit_alert(self, msg: str):
        self.last_alert = msg[:180]
        self.event_id += 1

    def enqueue_phone_goal(self, goal: str):
        g = goal.strip()
        if not g:
            return
        with self._relay_lock:
            self._pending_phone_goals.append(g)

    def pop_phone_goal(self) -> str:
        with self._relay_lock:
            return self._pending_phone_goals.pop(0) if self._pending_phone_goals else ""

    def _call_llm(self, goal: str, step_idx: int, screen_info: str) -> dict:
        prompt = (
            "You are GhostDive Desktop Agent. Return ONLY valid JSON with keys: "
            "action (click|double_click|type|hotkey|scroll|wait|done), x, y, text, keys (list), dy, thought.\n"
            f"OS: {platform.system()} | Screen: {screen_info}\n"
            f"Step {step_idx}/15 | Goal: {goal}"
        )
        provider = self.cfg.get("provider", "gemini")
        if provider == "groq" and self.cfg.get("groq_key"):
            req = urllib.request.Request(
                "https://api.groq.com/openai/v1/chat/completions",
                data=json.dumps({
                    "model": "openai/gpt-oss-120b",
                    "messages": [{"role": "user", "content": prompt}],
                    "temperature": 0.1,
                }).encode("utf-8"),
                headers={
                    "Authorization": f"Bearer {self.cfg['groq_key']}",
                    "Content-Type": "application/json",
                },
            )
            with urllib.request.urlopen(req, timeout=20) as resp:
                txt = json.loads(resp.read().decode("utf-8"))["choices"][0]["message"]["content"]
        elif self.cfg.get("gemini_key"):
            url = (
                "https://generativelanguage.googleapis.com/v1beta/models/"
                f"gemini-3.5-flash-lite:generateContent?key={self.cfg['gemini_key']}"
            )
            req = urllib.request.Request(
                url,
                data=json.dumps({"contents": [{"parts": [{"text": prompt}]}]}).encode("utf-8"),
                headers={"Content-Type": "application/json"},
            )
            with urllib.request.urlopen(req, timeout=20) as resp:
                txt = json.loads(resp.read().decode("utf-8"))["candidates"][0]["content"]["parts"][0]["text"]
        else:
            return {"action": "done", "thought": "Add GEMINI_API_KEY or GROQ_API_KEY in ~/.ghostdive/config.json"}

        txt = txt.strip()
        if txt.startswith("```"):
            txt = txt.split("\n", 1)[-1].rsplit("```", 1)[0].strip()
        try:
            return json.loads(txt)
        except Exception:
            return {"action": "done", "thought": txt[:140]}

    def run_goal(self, goal: str, source_device: str = "Desktop", phone_followup: str = "") -> str:
        if self.running:
            return "Agent already running"
        self.running = True
        self.paused = False
        self._stop_flag = False
        self.status = f"RUNNING: {goal[:48]}"
        self.history.add(f"Started: {goal}", device=source_device)
        try:
            size = pyautogui.size() if pyautogui else (1920, 1080)
            screen_info = f"{size[0]}x{size[1]}"
            for i in range(1, 16):
                while self.paused and not self._stop_flag:
                    self.status = "PAUSED"
                    time.sleep(0.35)
                if self._stop_flag:
                    self.emit_alert("Stopped by user")
                    self.history.add("Task stopped by user", device=source_device)
                    return "Stopped"

                self.status = f"STEP {i}: {goal[:40]}"
                step = self._call_llm(goal, i, screen_info)
                act = str(step.get("action", "done")).lower()
                thought = str(step.get("thought", "")).strip()
                if act == "done":
                    msg = thought or f"Completed: {goal}"
                    self.emit_alert(f"Done: {msg}")
                    self.history.add(f"Done: {msg}", device=source_device)
                    if phone_followup:
                        self.enqueue_phone_goal(phone_followup)
                        self.history.add(f"Split-Brain -> Phone: {phone_followup[:80]}", device="Relay")
                    return msg

                if pyautogui is not None:
                    x, y = int(step.get("x", 0) or 0), int(step.get("y", 0) or 0)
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
            self.emit_alert("Reached step limit")
            return "Reached step limit"
        except Exception as e:
            self.emit_alert(f"Error: {e}")
            self.history.add(self.last_alert, device=source_device)
            return self.last_alert
        finally:
            self.running = False
            self.paused = False
            self.status = "IDLE"


def capture_screen_peek_b64() -> str:
    """Capture a lightweight JPEG thumbnail of the desktop screen for Watchdog Peek."""
    img = None
    if ImageGrab is not None:
        try:
            img = ImageGrab.grab()
        except Exception:
            img = None
    if img is None and pyautogui is not None:
        try:
            img = pyautogui.screenshot()
        except Exception:
            img = None
    if img is None:
        return ""
    if Image is not None:
        img.thumbnail((960, 540))
    buf = io.BytesIO()
    img.convert("RGB").save(buf, format="JPEG", quality=60)
    return base64.b64encode(buf.getvalue()).decode("ascii")


def start_discovery_beacon(lan_ip: str, port: int):
    """Zero-Touch UDP Auto-Discovery Beacon (:8766) — Phone finds Laptop with 1 tap."""
    payload = json.dumps({
        "service": "ghostdive",
        "name": socket.gethostname(),
        "ip": lan_ip,
        "port": port,
        "v": VERSION,
    }).encode("utf-8")

    def listener():
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.bind(("", DISCOVERY_PORT))
            while True:
                data, addr = sock.recvfrom(512)
                if b"GHOSTDIVE_DISCOVER" in data:
                    try:
                        sock.sendto(payload, addr)
                    except Exception:
                        pass
        except Exception:
            pass

    def announcer():
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            while True:
                try:
                    sock.sendto(payload, ("255.255.255.255", DISCOVERY_PORT))
                except Exception:
                    pass
                time.sleep(3.0)
        except Exception:
            pass

    threading.Thread(target=listener, daemon=True).start()
    threading.Thread(target=announcer, daemon=True).start()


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
            return self.headers.get("X-GhostDive-Token", "").strip() == token

        def do_OPTIONS(self):
            self.send_response(204)
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Headers", "Content-Type, X-GhostDive-Token")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.end_headers()

        def do_GET(self):
            if self.path == "/status":
                pending = agent.pop_phone_goal() if self._auth_ok() else ""
                self._send(200, {
                    "app": "GhostDive Desktop",
                    "version": VERSION,
                    "os": platform.system(),
                    "host": socket.gethostname(),
                    "status": agent.status,
                    "running": agent.running,
                    "paused": agent.paused,
                    "event_id": agent.event_id,
                    "last_alert": agent.last_alert,
                    "pending_phone_goal": pending,
                })
                return
            if not self._auth_ok():
                self._send(401, {"error": "Invalid X-GhostDive-Token"})
                return
            if self.path == "/clipboard":
                txt = pyperclip.paste() if pyperclip else ""
                self._send(200, {"text": txt})
            elif self.path == "/screenshot":
                b64 = capture_screen_peek_b64()
                if b64:
                    self._send(200, {"ok": True, "jpeg_b64": b64})
                else:
                    self._send(503, {"ok": False, "error": "Screenshot unavailable on this headless host"})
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
            elif self.path == "/file":
                b64 = str(data.get("data_b64", ""))
                fname = sanitize_filename(str(data.get("filename", "drop.bin")))
                try:
                    raw = base64.b64decode(b64)
                    DROP_DIR.mkdir(parents=True, exist_ok=True)
                    dest = DROP_DIR / fname
                    dest.write_bytes(raw)
                    history.add(f"GhostBeam received: {fname} ({len(raw)//1024} KB)", device="GhostBeam")
                    self._send(200, {"ok": True, "filename": fname, "saved": str(dest), "bytes": len(raw)})
                except Exception as e:
                    self._send(400, {"ok": False, "error": str(e)})
            elif self.path == "/relay/enqueue":
                g = str(data.get("goal", "")).strip()
                if g:
                    agent.enqueue_phone_goal(g)
                    self._send(200, {"ok": True, "queued": g})
                else:
                    self._send(400, {"error": "Missing goal"})
            elif self.path == "/run":
                goal = str(data.get("goal", "")).strip()
                followup = str(data.get("phone_followup", "")).strip()
                if not goal:
                    self._send(400, {"error": "Missing goal"})
                    return
                threading.Thread(
                    target=agent.run_goal,
                    args=(goal, "Phone->Laptop", followup),
                    daemon=True,
                ).start()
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


def launch_gui(agent: DesktopAgent, history: HistoryStore, cfg: dict, lan_url: str):
    import tkinter as tk

    root = tk.Tk()
    root.title(f"GhostDive Desktop v{VERSION}")
    root.geometry("500x390")
    root.configure(bg="#09090B")

    tk.Label(root, text="GhostDive Desktop", fg="#FAFAFA", bg="#09090B", font=("Segoe UI", 16, "bold")).pack(anchor="w", padx=20, pady=(18, 2))
    tk.Label(root, text=f"Zero-Touch LAN: {lan_url}  •  Token: {cfg.get('pair_token')}", fg="#A1A1AA", bg="#09090B", font=("Consolas", 9)).pack(anchor="w", padx=20, pady=(0, 4))
    tk.Label(root, text="5G Anywhere Tunnel: cloudflared tunnel --url http://localhost:8765", fg="#71717A", bg="#09090B", font=("Consolas", 8)).pack(anchor="w", padx=20, pady=(0, 12))

    entry = tk.Entry(root, bg="#141418", fg="#FAFAFA", insertbackground="#FAFAFA", relief="flat", font=("Segoe UI", 11))
    entry.pack(fill="x", padx=20, ipady=10)
    entry.insert(0, "Ask GhostDive Desktop anything...")

    status_var = tk.StringVar(value="Ready • Auto-Discovery Beacon + Mesh Online")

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
    parser = argparse.ArgumentParser(description="GhostDive Desktop Agent & Zero-Touch Mesh Node")
    parser.add_argument("--headless", action="store_true", help="Run Mesh LAN server without GUI")
    parser.add_argument("--self-test", action="store_true", help="Run CI smoke test and exit")
    args = parser.parse_args()

    cfg = load_config()
    history = HistoryStore(DB_PATH)
    agent = DesktopAgent(cfg, history)
    lan_ip = get_lan_ip()
    port = int(cfg.get("mesh_port", 8765))
    lan_url = f"http://{lan_ip}:{port}"

    if args.self_test:
        history.add("CI Self-Test OK", device="CI")
        assert len(history.list_recent(only_today=True)) >= 1
        assert sanitize_filename("../evil/test file.pdf") == "test_file.pdf"
        print(f"GHOSTDIVE_DESKTOP_SELF_TEST_OK v{VERSION} ({platform.system()})")
        return

    start_discovery_beacon(lan_ip, port)
    start_mesh_server(agent, history, cfg)
    print(f"GhostDive Desktop v{VERSION} online at {lan_url} | Pair Token: {cfg.get('pair_token')}")
    print(f"Zero-Touch UDP Discovery active on port {DISCOVERY_PORT} | GhostBeam Drop Dir: {DROP_DIR}")

    if args.headless:
        try:
            while True:
                time.sleep(60)
        except KeyboardInterrupt:
            return
    else:
        try:
            launch_gui(agent, history, cfg, lan_url)
        except Exception as e:
            print(f"GUI unavailable ({e}); running in headless Mesh mode...")
            while True:
                time.sleep(60)


if __name__ == "__main__":
    main()
