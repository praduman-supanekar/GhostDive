use crate::actuator::{execute_action, ActionKind};
use crate::llm::{call_vision_llm, extract_json_object};
use crate::os_adapter::capture_screen_png;
use crate::pro_apps::{detect_workflow, shortcut_hint};
use crate::vision::{
    compute_pixel_diff, crop_sniper_zoom_4x, encode_base64_jpeg, render_set_of_mark, UiBox,
};
use serde::Serialize;
use std::thread;
use std::time::Duration;

#[derive(Debug, Clone)]
pub struct AgentConfig {
    pub max_steps: usize,
    pub dry_run: bool,
    pub allow_yellow: bool,
    pub thermal_max_width: u32,
}

impl Default for AgentConfig {
    fn default() -> Self {
        Self {
            max_steps: 20,
            dry_run: false,
            allow_yellow: false,
            thermal_max_width: 960,
        }
    }
}

#[derive(Debug, Default)]
pub struct LoopGuard {
    pub last_signature: String,
    pub identical_streak: usize,
}

impl LoopGuard {
    pub fn record_and_allow(&mut self, sig: &str) -> bool {
        if self.last_signature == sig {
            self.identical_streak += 1;
        } else {
            self.last_signature = sig.to_string();
            self.identical_streak = 1;
        }
        self.identical_streak < 3
    }
}

pub fn parse_action_from_llm_json(raw: &str) -> Result<ActionKind, String> {
    let val = extract_json_object(raw)?;
    let act = val["action"]
        .as_str()
        .unwrap_or("")
        .trim()
        .to_lowercase();

    match act.as_str() {
        "click" => Ok(ActionKind::Click {
            x: val["x"].as_i64().ok_or("Missing x for click")? as i32,
            y: val["y"].as_i64().ok_or("Missing y for click")? as i32,
        }),
        "double_click" => Ok(ActionKind::DoubleClick {
            x: val["x"].as_i64().ok_or("Missing x for double_click")? as i32,
            y: val["y"].as_i64().ok_or("Missing y for double_click")? as i32,
        }),
        "right_click" => Ok(ActionKind::RightClick {
            x: val["x"].as_i64().ok_or("Missing x for right_click")? as i32,
            y: val["y"].as_i64().ok_or("Missing y for right_click")? as i32,
        }),
        "move" => Ok(ActionKind::Move {
            x: val["x"].as_i64().ok_or("Missing x for move")? as i32,
            y: val["y"].as_i64().ok_or("Missing y for move")? as i32,
        }),
        "type" | "type_text" => Ok(ActionKind::TypeText {
            text: val["text"].as_str().unwrap_or("").to_string(),
        }),
        "hotkey" => {
            let keys = val["keys"]
                .as_array()
                .ok_or("Missing keys array for hotkey")?
                .iter()
                .filter_map(|v| v.as_str().map(|s| s.to_string()))
                .collect::<Vec<String>>();
            Ok(ActionKind::Hotkey { keys })
        }
        "scroll" => Ok(ActionKind::Scroll {
            delta_y: val["delta_y"].as_i64().unwrap_or(-3) as i32,
        }),
        "drag" => Ok(ActionKind::Drag {
            x1: val["x1"].as_i64().ok_or("Missing x1 for drag")? as i32,
            y1: val["y1"].as_i64().ok_or("Missing y1 for drag")? as i32,
            x2: val["x2"].as_i64().ok_or("Missing x2 for drag")? as i32,
            y2: val["y2"].as_i64().ok_or("Missing y2 for drag")? as i32,
        }),
        "open" | "open_target" => Ok(ActionKind::OpenTarget {
            target: val["target"].as_str().unwrap_or("").to_string(),
        }),
        "wait" => Ok(ActionKind::Wait {
            ms: val["ms"].as_u64().unwrap_or(500),
        }),
        "done" => Ok(ActionKind::Done {
            summary: val["summary"].as_str().unwrap_or("Completed").to_string(),
        }),
        other => Err(format!("Unsupported action: {}", other)),
    }
}

pub fn should_skip_vision_frame(prev_png: &[u8], curr_png: &[u8], min_changed_pixels: usize) -> bool {
    match compute_pixel_diff(prev_png, curr_png) {
        Ok(None) => true,
        Ok(Some(reg)) => reg.changed_pixels < min_changed_pixels,
        Err(_) => false,
    }
}

#[derive(Debug, Serialize)]
pub struct GuiE2eReport {
    pub os: String,
    pub screenshot_before_bytes: usize,
    pub screenshot_after_bytes: usize,
    pub som_annotated_bytes: usize,
    pub sniper_zoom_bytes: usize,
    pub thermal_b64_len: usize,
    pub click_executed: bool,
    pub changed_pixels: usize,
    pub verified_screen_mutation: bool,
}

pub fn run_headless_gui_e2e(click_x: i32, click_y: i32) -> Result<GuiE2eReport, String> {
    let before_path = std::env::temp_dir().join("ghostdive_e2e_before.png");
    let after_path = std::env::temp_dir().join("ghostdive_e2e_after.png");
    let before_str = before_path.to_string_lossy().to_string();
    let after_str = after_path.to_string_lossy().to_string();

    let before = capture_screen_png(&before_str)?;
    if before.len() < 100 {
        return Err("Before screenshot too small".to_string());
    }

    let boxes = vec![UiBox {
        id: 1,
        label: "TargetButton".to_string(),
        x: (click_x - 60).max(0) as u32,
        y: (click_y - 30).max(0) as u32,
        w: 120,
        h: 60,
    }];
    let som = render_set_of_mark(&before, &boxes)?;
    let zoom = crop_sniper_zoom_4x(&before, click_x.max(0) as u32, click_y.max(0) as u32, 80)?;
    let b64 = encode_base64_jpeg(&before, 640)?;

    let act_res = execute_action(
        &ActionKind::Click { x: click_x, y: click_y },
        "GhostDive GUI E2E Test Harness",
        false,
        false,
    );
    if !act_res.executed {
        return Err(format!(
            "E2E click failed: {:?}",
            act_res.blocked_reason.unwrap_or_else(|| "unknown".to_string())
        ));
    }

    thread::sleep(Duration::from_millis(500));
    let after = capture_screen_png(&after_str)?;
    let diff = compute_pixel_diff(&before, &after)?;
    let changed_pixels = diff.map(|d| d.changed_pixels).unwrap_or(0);

    Ok(GuiE2eReport {
        os: std::env::consts::OS.to_string(),
        screenshot_before_bytes: before.len(),
        screenshot_after_bytes: after.len(),
        som_annotated_bytes: som.len(),
        sniper_zoom_bytes: zoom.len(),
        thermal_b64_len: b64.len(),
        click_executed: act_res.executed,
        changed_pixels,
        verified_screen_mutation: changed_pixels > 50,
    })
}

#[derive(Debug, Serialize)]
pub struct RunSummary {
    pub goal: String,
    pub os: String,
    pub dry_run: bool,
    pub steps_taken: usize,
    pub completed: bool,
    pub final_message: String,
}

pub fn run_autonomous_loop(
    goal: &str,
    provider: &str,
    api_key: &str,
    model: &str,
    cfg: &AgentConfig,
) -> Result<RunSummary, String> {
    let wf = detect_workflow(goal);
    let hint = shortcut_hint(wf, std::env::consts::OS);
    let step_path = std::env::temp_dir().join("ghostdive_live_step.png");
    let step_path_str = step_path.to_string_lossy().to_string();

    let mut guard = LoopGuard::default();
    let mut history: Vec<String> = Vec::new();
    let mut prev_png: Option<Vec<u8>> = None;

    for step in 1..=cfg.max_steps {
        let png = capture_screen_png(&step_path_str)?;
        let screen_changed = match &prev_png {
            Some(prev) => !should_skip_vision_frame(prev, &png, 30),
            None => true,
        };
        let b64 = encode_base64_jpeg(&png, cfg.thermal_max_width)?;
        prev_png = Some(png);

        let hist_str = if history.is_empty() {
            "None yet".to_string()
        } else {
            history.iter().rev().take(6).rev().cloned().collect::<Vec<_>>().join(" | ")
        };

        let prompt = format!(
            "You are GhostDive Core-Rust v6.0 Desktop Agent on {}.\n\
             GOAL: {}\nWORKFLOW_HINT: {}\nSTEP: {}/{}\nSCREEN_CHANGED: {}\nRECENT_HISTORY: {}\n\
             Return ONLY one JSON object: \
             {{\"action\":\"click\",\"x\":100,\"y\":200}} OR {{\"action\":\"type\",\"text\":\"...\"}} \
             OR {{\"action\":\"hotkey\",\"keys\":[\"ctrl\",\"s\"]}} OR {{\"action\":\"open\",\"target\":\"...\"}} \
             OR {{\"action\":\"wait\",\"ms\":500}} OR {{\"action\":\"done\",\"summary\":\"...\"}}.",
            std::env::consts::OS, goal, hint, step, cfg.max_steps, screen_changed, hist_str
        );

        let raw = call_vision_llm(provider, api_key, model, &prompt, &b64)?;
        let action = parse_action_from_llm_json(&raw)?;
        let sig = serde_json::to_string(&action).unwrap_or_else(|_| format!("{:?}", action));

        if let ActionKind::Done { summary } = action {
            return Ok(RunSummary {
                goal: goal.to_string(),
                os: std::env::consts::OS.to_string(),
                dry_run: cfg.dry_run,
                steps_taken: step,
                completed: true,
                final_message: summary,
            });
        }

        if !guard.record_and_allow(&sig) {
            history.push(format!("Step {} LOOP_BLOCKED: {}", step, sig));
            continue;
        }

        let res = execute_action(&action, goal, cfg.dry_run, cfg.allow_yellow);
        if let Some(reason) = res.blocked_reason {
            history.push(format!("Step {} BLOCKED: {}", step, reason));
            if reason.contains("TRUST_ZONE_RED") {
                return Ok(RunSummary {
                    goal: goal.to_string(),
                    os: std::env::consts::OS.to_string(),
                    dry_run: cfg.dry_run,
                    steps_taken: step,
                    completed: false,
                    final_message: reason,
                });
            }
        } else {
            history.push(format!("Step {} OK: {}", step, res.os_command_preview));
        }

        if cfg.dry_run {
            return Ok(RunSummary {
                goal: goal.to_string(),
                os: std::env::consts::OS.to_string(),
                dry_run: true,
                steps_taken: step,
                completed: true,
                final_message: format!("Dry-run planned action: {}", sig),
            });
        }

        thread::sleep(Duration::from_millis(450));
    }

    Ok(RunSummary {
        goal: goal.to_string(),
        os: std::env::consts::OS.to_string(),
        dry_run: cfg.dry_run,
        steps_taken: cfg.max_steps,
        completed: false,
        final_message: format!("Reached max_steps ({}) without Done signal.", cfg.max_steps),
    })
}
