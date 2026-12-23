use serde::Serialize;
use std::process::Command;

#[derive(Debug, Clone, Serialize)]
pub struct OsCapabilities {
    pub os: String,
    pub arch: String,
    pub display_backend: String,
    pub capture_tool: String,
    pub input_tool: String,
    pub has_display_env: bool,
}

fn command_exists(bin: &str) -> bool {
    let checker = if cfg!(target_os = "windows") { "where" } else { "which" };
    Command::new(checker)
        .arg(bin)
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false)
}

pub fn detect_os_capabilities() -> OsCapabilities {
    let os = std::env::consts::OS.to_string();
    let arch = std::env::consts::ARCH.to_string();

    if cfg!(target_os = "windows") {
        return OsCapabilities {
            os,
            arch,
            display_backend: "Win32-UIA".to_string(),
            capture_tool: "powershell-copyfromscreen".to_string(),
            input_tool: "powershell-win32-user32".to_string(),
            has_display_env: true,
        };
    }

    if cfg!(target_os = "macos") {
        return OsCapabilities {
            os,
            arch,
            display_backend: "Quartz-AX".to_string(),
            capture_tool: "screencapture".to_string(),
            input_tool: if command_exists("cliclick") { "cliclick".to_string() } else { "osascript".to_string() },
            has_display_env: true,
        };
    }

    let is_wayland = std::env::var("WAYLAND_DISPLAY").is_ok();
    let has_x11 = std::env::var("DISPLAY").is_ok();
    let capture_tool = if is_wayland && command_exists("grim") {
        "grim"
    } else if command_exists("scrot") {
        "scrot"
    } else if command_exists("import") {
        "import"
    } else {
        "none"
    };
    let input_tool = if is_wayland && command_exists("ydotool") {
        "ydotool"
    } else if command_exists("xdotool") {
        "xdotool"
    } else {
        "none"
    };

    OsCapabilities {
        os,
        arch,
        display_backend: if is_wayland { "Wayland".to_string() } else if has_x11 { "X11".to_string() } else { "Headless".to_string() },
        capture_tool: capture_tool.to_string(),
        input_tool: input_tool.to_string(),
        has_display_env: is_wayland || has_x11,
    }
}

/// Captures the primary display as PNG bytes using native OS tools (zero C-header build deps).
pub fn capture_screen_png(temp_path: &str) -> Result<Vec<u8>, String> {
    let caps = detect_os_capabilities();
    if !caps.has_display_env {
        return Err("NO_DISPLAY: Headless environment detected".to_string());
    }
    let status = if cfg!(target_os = "macos") {
        Command::new("screencapture").args(["-x", "-t", "png", temp_path]).status()
    } else if cfg!(target_os = "windows") {
        let ps = format!(
            "Add-Type -AssemblyName System.Windows.Forms,System.Drawing; \
             $b=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds; \
             $bmp=New-Object System.Drawing.Bitmap($b.Width,$b.Height); \
             $g=[System.Drawing.Graphics]::FromImage($bmp); \
             $g.CopyFromScreen($b.Location,[System.Drawing.Point]::Empty,$b.Size); \
             $bmp.Save('{}',[System.Drawing.Imaging.ImageFormat]::Png)",
            temp_path.replace('\'', "''")
        );
        Command::new("powershell").args(["-NoProfile", "-Command", &ps]).status()
    } else if caps.capture_tool == "grim" {
        Command::new("grim").arg(temp_path).status()
    } else if caps.capture_tool == "scrot" {
        Command::new("scrot").args(["-o", temp_path]).status()
    } else {
        return Err("No screenshot tool installed (install grim or scrot)".to_string());
    };

    match status {
        Ok(s) if s.success() => std::fs::read(temp_path).map_err(|e| format!("Read PNG error: {}", e)),
        Ok(s) => Err(format!("Capture command exited with {}", s)),
        Err(e) => Err(format!("Capture spawn error: {}", e)),
    }
}

/// Opens a URL or application natively across Windows, macOS, and Linux.
pub fn open_target_native(target: &str) -> Result<(), String> {
    let status = if cfg!(target_os = "windows") {
        Command::new("cmd").args(["/C", "start", "", target]).status()
    } else if cfg!(target_os = "macos") {
        Command::new("open").arg(target).status()
    } else {
        Command::new("xdg-open").arg(target).status()
    };
    match status {
        Ok(s) if s.success() => Ok(()),
        Ok(s) => Err(format!("open_target exited with {}", s)),
        Err(e) => Err(format!("open_target spawn error: {}", e)),
    }
}
