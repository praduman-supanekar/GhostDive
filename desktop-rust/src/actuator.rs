use crate::os_adapter::open_target_native;
use crate::safety::{classify_target, TrustLevel};
use serde::{Deserialize, Serialize};
use std::process::Command;
use std::thread;
use std::time::Duration;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum ActionKind {
    Click { x: i32, y: i32 },
    DoubleClick { x: i32, y: i32 },
    RightClick { x: i32, y: i32 },
    Move { x: i32, y: i32 },
    TypeText { text: String },
    Hotkey { keys: Vec<String> },
    Scroll { delta_y: i32 },
    Drag { x1: i32, y1: i32, x2: i32, y2: i32 },
    OpenTarget { target: String },
    Wait { ms: u64 },
    Done { summary: String },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActuatorResult {
    pub executed: bool,
    pub dry_run: bool,
    pub blocked_reason: Option<String>,
    pub os_command_preview: String,
}

pub fn sanitize_text_input(text: &str) -> String {
    text.chars()
        .filter(|c| !c.is_control() || *c == ' ')
        .take(500)
        .collect()
}

pub fn check_action_safety(
    target_context: &str,
    action: &ActionKind,
    allow_yellow: bool,
) -> Result<(), String> {
    match classify_target(target_context) {
        TrustLevel::Red => {
            return Err(format!(
                "TRUST_ZONE_RED_BLOCKED: Refusing desktop action on sensitive target '{}'",
                target_context
            ));
        }
        TrustLevel::Yellow if !allow_yellow => {
            return Err(format!(
                "TRUST_ZONE_YELLOW_CONFIRM_REQUIRED: Target '{}' needs explicit user approval",
                target_context
            ));
        }
        _ => {}
    }

    if let ActionKind::OpenTarget { target } = action {
        match classify_target(target) {
            TrustLevel::Red => {
                return Err(format!(
                    "TRUST_ZONE_RED_BLOCKED: Refusing to open sensitive target '{}'",
                    target
                ));
            }
            TrustLevel::Yellow if !allow_yellow => {
                return Err(format!(
                    "TRUST_ZONE_YELLOW_CONFIRM_REQUIRED: Opening '{}' needs explicit user approval",
                    target
                ));
            }
            _ => {}
        }
    }

    Ok(())
}

pub fn preview_os_command(action: &ActionKind, os: &str) -> String {
    match action {
        ActionKind::Click { x, y } => match os {
            "windows" => format!("powershell SetCursorPos({},{}) + mouse_event(LEFT)", x, y),
            "macos" => format!("osascript/cliclick click {},{}", x, y),
            _ => format!("xdotool mousemove --sync {} {} click 1", x, y),
        },
        ActionKind::DoubleClick { x, y } => match os {
            "windows" => format!("powershell SetCursorPos({},{}) + double_click", x, y),
            "macos" => format!("osascript/cliclick double_click {},{}", x, y),
            _ => format!("xdotool mousemove --sync {} {} click --repeat 2 1", x, y),
        },
        ActionKind::RightClick { x, y } => match os {
            "windows" => format!("powershell SetCursorPos({},{}) + mouse_event(RIGHT)", x, y),
            "macos" => format!("osascript/cliclick right_click {},{}", x, y),
            _ => format!("xdotool mousemove --sync {} {} click 3", x, y),
        },
        ActionKind::Move { x, y } => match os {
            "windows" => format!("powershell SetCursorPos({},{})", x, y),
            "macos" => format!("osascript/cliclick move {},{}", x, y),
            _ => format!("xdotool mousemove --sync {} {}", x, y),
        },
        ActionKind::TypeText { text } => {
            let safe = sanitize_text_input(text);
            match os {
                "windows" => format!("powershell SendKeys('{}')", safe),
                "macos" => format!("osascript keystroke '{}'", safe),
                _ => format!("xdotool type --delay 12 '{}'", safe),
            }
        }
        ActionKind::Hotkey { keys } => {
            let combo = keys.join("+");
            match os {
                "windows" => format!("powershell SendKeys({})", combo),
                "macos" => format!("osascript keystroke combo {}", combo),
                _ => format!("xdotool key {}", combo),
            }
        }
        ActionKind::Scroll { delta_y } => match os {
            "windows" => format!("powershell mouse_event(WHEEL, {})", delta_y),
            "macos" => format!("osascript scroll {}", delta_y),
            _ => {
                let btn = if *delta_y >= 0 { "4" } else { "5" };
                format!("xdotool click --repeat {} {}", delta_y.unsigned_abs().max(1), btn)
            }
        },
        ActionKind::Drag { x1, y1, x2, y2 } => match os {
            "windows" => format!("powershell drag ({},{})->({},{})", x1, y1, x2, y2),
            "macos" => format!("osascript drag ({},{})->({},{})", x1, y1, x2, y2),
            _ => format!(
                "xdotool mousemove --sync {} {} mousedown 1 mousemove --sync {} {} mouseup 1",
                x1, y1, x2, y2
            ),
        },
        ActionKind::OpenTarget { target } => format!("native_open({})", target),
        ActionKind::Wait { ms } => format!("sleep({}ms)", ms),
        ActionKind::Done { summary } => format!("done({})", sanitize_text_input(summary)),
    }
}

pub fn execute_action(
    action: &ActionKind,
    target_context: &str,
    dry_run: bool,
    allow_yellow: bool,
) -> ActuatorResult {
    let os = std::env::consts::OS;
    let preview = preview_os_command(action, os);

    if let Err(reason) = check_action_safety(target_context, action, allow_yellow) {
        return ActuatorResult {
            executed: false,
            dry_run,
            blocked_reason: Some(reason),
            os_command_preview: preview,
        };
    }

    if dry_run {
        return ActuatorResult {
            executed: false,
            dry_run: true,
            blocked_reason: None,
            os_command_preview: preview,
        };
    }

    let exec_res: Result<(), String> = match action {
        ActionKind::Wait { ms } => {
            thread::sleep(Duration::from_millis((*ms).min(15_000)));
            Ok(())
        }
        ActionKind::Done { .. } => Ok(()),
        ActionKind::OpenTarget { target } => open_target_native(target),
        ActionKind::Click { x, y } => run_click(*x, *y, 1, 1),
        ActionKind::DoubleClick { x, y } => run_click(*x, *y, 1, 2),
        ActionKind::RightClick { x, y } => run_click(*x, *y, 3, 1),
        ActionKind::Move { x, y } => run_move(*x, *y),
        ActionKind::TypeText { text } => run_type_text(&sanitize_text_input(text)),
        ActionKind::Hotkey { keys } => run_hotkey(keys),
        ActionKind::Scroll { delta_y } => run_scroll(*delta_y),
        ActionKind::Drag { x1, y1, x2, y2 } => run_drag(*x1, *y1, *x2, *y2),
    };

    match exec_res {
        Ok(()) => ActuatorResult {
            executed: true,
            dry_run: false,
            blocked_reason: None,
            os_command_preview: preview,
        },
        Err(err) => ActuatorResult {
            executed: false,
            dry_run: false,
            blocked_reason: Some(err),
            os_command_preview: preview,
        },
    }
}

fn run_click(x: i32, y: i32, button: u8, repeat: u8) -> Result<(), String> {
    if cfg!(target_os = "windows") {
        let (down_flag, up_flag) = if button == 3 { ("0x08", "0x10") } else { ("0x02", "0x04") };
        let ps = format!(
            "Add-Type -MemberDefinition '[DllImport(\"user32.dll\")] public static extern bool SetCursorPos(int X, int Y); [DllImport(\"user32.dll\")] public static extern void mouse_event(int f, int x, int y, int d, int e);' -Name U32 -Namespace GD; \
             [GD.U32]::SetCursorPos({},{}); for($i=0;$i -lt {};$i++){{ [GD.U32]::mouse_event({},0,0,0,0); [GD.U32]::mouse_event({},0,0,0,0); Start-Sleep -Milliseconds 40 }}",
            x, y, repeat, down_flag, up_flag
        );
        run_status(Command::new("powershell").args(["-NoProfile", "-Command", &ps]))
    } else if cfg!(target_os = "macos") {
        let cmd = if repeat >= 2 {
            format!("dc:{},{}", x, y)
        } else if button == 3 {
            format!("rc:{},{}", x, y)
        } else {
            format!("c:{},{}", x, y)
        };
        run_status(Command::new("cliclick").arg(&cmd))
    } else {
        run_status(Command::new("xdotool").args([
            "mousemove",
            "--sync",
            &x.to_string(),
            &y.to_string(),
            "click",
            "--repeat",
            &repeat.to_string(),
            &button.to_string(),
        ]))
    }
}

fn run_move(x: i32, y: i32) -> Result<(), String> {
    if cfg!(target_os = "windows") {
        let ps = format!(
            "Add-Type -MemberDefinition '[DllImport(\"user32.dll\")] public static extern bool SetCursorPos(int X, int Y);' -Name U32M -Namespace GD; [GD.U32M]::SetCursorPos({},{})",
            x, y
        );
        run_status(Command::new("powershell").args(["-NoProfile", "-Command", &ps]))
    } else if cfg!(target_os = "macos") {
        run_status(Command::new("cliclick").arg(format!("m:{},{}", x, y)))
    } else {
        run_status(Command::new("xdotool").args([
            "mousemove",
            "--sync",
            &x.to_string(),
            &y.to_string(),
        ]))
    }
}

fn run_type_text(text: &str) -> Result<(), String> {
    if cfg!(target_os = "windows") {
        let escaped = text.replace('\'', "''");
        let ps = format!(
            "$ws = New-Object -ComObject WScript.Shell; $ws.SendKeys('{}')",
            escaped
        );
        run_status(Command::new("powershell").args(["-NoProfile", "-Command", &ps]))
    } else if cfg!(target_os = "macos") {
        let escaped = text.replace('"', "\\\"");
        let script = format!("tell application \"System Events\" to keystroke \"{}\"", escaped);
        run_status(Command::new("osascript").args(["-e", &script]))
    } else {
        run_status(Command::new("xdotool").args(["type", "--delay", "12", "--", text]))
    }
}

fn run_hotkey(keys: &[String]) -> Result<(), String> {
    if keys.is_empty() {
        return Err("Empty hotkey sequence".to_string());
    }
    if cfg!(target_os = "linux") {
        let combo = keys.join("+");
        run_status(Command::new("xdotool").args(["key", &combo]))
    } else if cfg!(target_os = "macos") {
        let last = keys.last().cloned().unwrap_or_default();
        let script = format!("tell application \"System Events\" to keystroke \"{}\"", last);
        run_status(Command::new("osascript").args(["-e", &script]))
    } else {
        let combo = keys.join("");
        let ps = format!(
            "$ws = New-Object -ComObject WScript.Shell; $ws.SendKeys('{}')",
            combo.replace('\'', "''")
        );
        run_status(Command::new("powershell").args(["-NoProfile", "-Command", &ps]))
    }
}

fn run_scroll(delta_y: i32) -> Result<(), String> {
    if cfg!(target_os = "linux") {
        let btn = if delta_y >= 0 { "4" } else { "5" };
        let reps = delta_y.unsigned_abs().clamp(1, 15).to_string();
        run_status(Command::new("xdotool").args(["click", "--repeat", &reps, btn]))
    } else {
        Ok(())
    }
}

fn run_drag(x1: i32, y1: i32, x2: i32, y2: i32) -> Result<(), String> {
    if cfg!(target_os = "linux") {
        run_status(Command::new("xdotool").args([
            "mousemove",
            "--sync",
            &x1.to_string(),
            &y1.to_string(),
            "mousedown",
            "1",
            "mousemove",
            "--sync",
            &x2.to_string(),
            &y2.to_string(),
            "mouseup",
            "1",
        ]))
    } else {
        run_click(x2, y2, 1, 1)
    }
}

fn run_status(cmd: &mut Command) -> Result<(), String> {
    match cmd.status() {
        Ok(s) if s.success() => Ok(()),
        Ok(s) => Err(format!("Actuator command exited with status: {}", s)),
        Err(e) => Err(format!("Actuator launch error: {}", e)),
    }
}
