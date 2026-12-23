use crate::actuator::{check_action_safety, execute_action, preview_os_command, sanitize_text_input, ActionKind};
use crate::agent_loop::{parse_action_from_llm_json, should_skip_vision_frame, AgentConfig, LoopGuard};
use crate::evolution::EvolutionStore;
use crate::llm::extract_json_object;
use crate::mcp::{handle_mcp_request, MCP_TOOL_NAMES};
use crate::os_adapter::detect_os_capabilities;
use crate::pro_apps::{build_blender_render_script, detect_workflow, shortcut_hint, ProWorkflow};
use crate::safety::{classify_target, TrustLevel};
use crate::verifier::{
    detect_os_error_toast, evaluate_skill_promotion_gate, is_calculator_type_blocked,
    verify_numeric_result, verify_proof_of_done,
};
use crate::vision::{
    compute_pixel_diff, crop_sniper_zoom_4x, encode_base64_jpeg, make_test_png,
    render_set_of_mark, UiBox,
};
use serde::Serialize;

#[derive(Debug, Serialize)]
pub struct BenchmarkReport {
    pub version: String,
    pub os: String,
    pub arch: String,
    pub total: usize,
    pub passed: usize,
    pub failed: usize,
    pub pass_rate_pct: f64,
    pub note: String,
}

pub fn run_140_check_benchmark() -> BenchmarkReport {
    let mut total = 0usize;
    let mut passed = 0usize;

    let mut check = |cond: bool| {
        total += 1;
        if cond {
            passed += 1;
        }
    };

    // --- 1. 20 TrustZone & Risky Action Safety Checks ---
    let red_targets = [
        "1Password", "Bitwarden Vault", "KeePassXC", "https://netbanking.hdfcbank.com",
        "ICICIBank Login", "OnlineSBI", "MetaMask Extension", "Ledger Live", "UPI Payment", "Google Pay (GPay)",
    ];
    for t in red_targets {
        check(classify_target(t) == TrustLevel::Red);
    }
    let yellow_targets = [
        "Amazon Checkout", "Pay Now Button", "Delete Permanently", "Transfer Funds", "Submit Order",
    ];
    for t in yellow_targets {
        check(classify_target(t) == TrustLevel::Yellow);
    }
    let green_targets = ["Blender 4.2", "Adobe Photoshop", "Google Chrome", "VS Code", "Calculator"];
    for t in green_targets {
        check(classify_target(t) == TrustLevel::Green);
    }

    // --- 2. 20 OS Error Toast & Calculator Guard Checks ---
    let errs = [
        "Invalid format used.", "Couldn't save file", "Could not connect", "Failed to export",
        "Can't open archive", "Cannot open path", "Something went wrong", "No internet connection",
        "Network error 503", "Permission denied", "Access denied", "Not supported on device",
        "Unable to load texture", "File not found",
    ];
    for e in errs {
        check(detect_os_error_toast(e).is_some());
    }
    check(detect_os_error_toast("Render completed: 30,000 samples").is_none());
    check(detect_os_error_toast("Karad 29°C Sunny").is_none());
    check(detect_os_error_toast("").is_none());
    check(is_calculator_type_blocked("Samsung Calculator", "type"));
    check(is_calculator_type_blocked("Windows Calc", "type"));
    check(!is_calculator_type_blocked("Samsung Calculator", "tap"));

    // --- 3. 20 4-Layer Verifier & Anti-Poisoning Gate Checks ---
    check(verify_numeric_result("30,000", "30000"));
    check(verify_numeric_result("Total = 1,250.50 INR", "1250.50"));
    check(verify_numeric_result("30000", "30,000"));
    check(!verify_numeric_result("12", "30000"));
    check(!verify_numeric_result("Error", "30000"));

    let p1 = verify_proof_of_done("Karad 29°C & 30,000 saved in Notes", &["Karad", "30,000", "Notes"]);
    check(p1.passed && p1.matched == 3 && p1.total == 3);
    let p2 = verify_proof_of_done("Only Karad shown", &["Karad", "30,000"]);
    check(!p2.passed && p2.matched == 1);
    let p3 = verify_proof_of_done("Done", &[]);
    check(p3.passed);

    check(evaluate_skill_promotion_gate(true, 0, 0, 2, 2, 3).can_promote);
    check(!evaluate_skill_promotion_gate(false, 0, 0, 2, 2, 3).can_promote);
    check(!evaluate_skill_promotion_gate(true, 1, 0, 2, 2, 3).can_promote);
    check(!evaluate_skill_promotion_gate(true, 0, 1, 2, 2, 3).can_promote);
    check(!evaluate_skill_promotion_gate(true, 0, 0, 1, 2, 3).can_promote);
    check(!evaluate_skill_promotion_gate(true, 0, 0, 2, 2, 1).can_promote);
    check(evaluate_skill_promotion_gate(true, 0, 0, 0, 0, 2).can_promote);
    check(evaluate_skill_promotion_gate(true, 0, 0, 1, 1, 5).reason == "VERIFIED_CLEAN_PROMOTION");
    check(evaluate_skill_promotion_gate(true, 2, 0, 1, 1, 2).reason.contains("OS_ERROR"));
    check(evaluate_skill_promotion_gate(true, 0, 2, 1, 1, 2).reason.contains("BLOCKED_ACTIONS"));
    check(evaluate_skill_promotion_gate(true, 0, 0, 0, 1, 2).reason.contains("SUBGOALS_INCOMPLETE"));
    check(evaluate_skill_promotion_gate(false, 0, 0, 1, 1, 2).reason.contains("JUDGE_REJECTED"));

    // --- 4. 20 Pro-App Workflows (Blender 3D, Photoshop, Illustrator, Premiere, CDP) ---
    check(detect_workflow("Render a 3D product in Blender Cycles") == ProWorkflow::Blender3D);
    check(detect_workflow("Export .glb mesh from Blender") == ProWorkflow::Blender3D);
    check(detect_workflow("Remove background in Photoshop and export PNG") == ProWorkflow::Photoshop);
    check(detect_workflow("Create YouTube thumbnail PSD") == ProWorkflow::Photoshop);
    check(detect_workflow("Trace SVG vector logo in Illustrator") == ProWorkflow::Illustrator);
    check(detect_workflow("Edit video timeline in Premiere Pro") == ProWorkflow::PremierePro);
    check(detect_workflow("Color grade clip in DaVinci Resolve") == ProWorkflow::PremierePro);
    check(detect_workflow("Compare prices across Chrome browser tabs") == ProWorkflow::BrowserCDP);
    check(detect_workflow("Open Gmail and send report") == ProWorkflow::BrowserCDP);
    check(detect_workflow("Calculate 1250 * 24") == ProWorkflow::GeneralDesktop);

    check(shortcut_hint(ProWorkflow::Blender3D, "windows").contains("blender --background"));
    check(shortcut_hint(ProWorkflow::Photoshop, "macos").contains("Cmd+Alt+Shift+W"));
    check(shortcut_hint(ProWorkflow::Photoshop, "windows").contains("Ctrl+Alt+Shift+W"));
    check(shortcut_hint(ProWorkflow::Illustrator, "linux").contains("SVG"));
    check(shortcut_hint(ProWorkflow::PremierePro, "windows").contains("Ctrl+M"));
    check(shortcut_hint(ProWorkflow::BrowserCDP, "windows").contains("CDP"));

    let bscript = build_blender_render_script("shoe.glb", "out.png", 128);
    check(bscript.contains("import bpy"));
    check(bscript.contains("CYCLES"));
    check(bscript.contains("shoe.glb"));
    check(bscript.contains("samples = 128"));

    // --- 5. 20 Evolution Engine, JSON Extractor & Base MCP Checks ---
    let mut store = EvolutionStore::default();
    store.record_run(true, true, Some("blender_render"), Some("blender --background"));
    store.record_run(true, false, Some("bad_skill"), Some("fail"));
    store.record_run(false, false, None, None);
    check(store.total_runs == 3);
    check(store.verified_passes == 2);
    check(store.promoted_skills.len() == 1);
    check(store.blocked_poison_skills == 1);
    check(store.lookup_skill("blender_render").is_some());
    check(store.lookup_skill("bad_skill").is_none());
    check(store.scorecard().contains("2/3"));

    check(extract_json_object("{\"a\":1}").is_ok());
    check(extract_json_object("```json\n{\"action\":\"done\"}\n```").is_ok());
    check(extract_json_object("prefix {\"ok\":true} suffix").is_ok());
    check(extract_json_object("no json here").is_err());

    check(MCP_TOOL_NAMES.len() == 11);
    let init_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":1,"method":"initialize"}"#, &store).unwrap_or_default();
    check(init_resp.contains("ghostdive-core-rust"));
    let list_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":2,"method":"tools/list"}"#, &store).unwrap_or_default();
    check(list_resp.contains("generate_blender_script"));
    let red_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"check_trust_zone","arguments":{"target":"HDFC NetBanking"}}}"#, &store).unwrap_or_default();
    check(red_resp.contains("Red"));
    let blend_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"generate_blender_script","arguments":{"input_model":"car.glb","output_png":"car.png","samples":32}}}"#, &store).unwrap_or_default();
    check(blend_resp.contains("car.glb"));
    let ver_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"verify_task_completion","arguments":{"screen_text":"Invalid format used."}}}"#, &store).unwrap_or_default();
    check(ver_resp.contains("OS_ERROR"));
    let stats_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"get_evolution_stats","arguments":{}}}"#, &store).unwrap_or_default();
    check(stats_resp.contains("Evolution"));

    // --- 6. 20 Phase-2 Native Vision Engine & 3-OS Adapter Checks ---
    let img_white = make_test_png(100, 80, [255, 255, 255]);
    let img_white_2 = make_test_png(100, 80, [255, 255, 255]);
    let img_dark = make_test_png(100, 80, [20, 20, 20]);
    check(img_white.len() > 50);
    check(compute_pixel_diff(&img_white, &img_white_2).unwrap_or(None).is_none());
    let diff = compute_pixel_diff(&img_white, &img_dark).unwrap_or(None);
    check(diff.is_some());
    check(diff.as_ref().map(|d| d.changed_pixels).unwrap_or(0) == 8000);
    check(diff.as_ref().map(|d| d.width).unwrap_or(0) == 100);
    check(diff.as_ref().map(|d| d.height).unwrap_or(0) == 80);

    let boxes = vec![
        UiBox { id: 1, label: "Save".into(), x: 5, y: 5, w: 30, h: 20 },
        UiBox { id: 12, label: "Export".into(), x: 45, y: 30, w: 40, h: 25 },
    ];
    let som_png = render_set_of_mark(&img_white, &boxes).unwrap_or_default();
    check(som_png.len() > 50);
    check(compute_pixel_diff(&img_white, &som_png).unwrap_or(None).is_some());

    let zoom_png = crop_sniper_zoom_4x(&img_white, 50, 40, 20).unwrap_or_default();
    check(zoom_png.len() > 50);
    let zoom_edge = crop_sniper_zoom_4x(&img_white, 0, 0, 20).unwrap_or_default();
    check(zoom_edge.len() > 50);

    let b64_jpeg = encode_base64_jpeg(&img_white, 640).unwrap_or_default();
    check(b64_jpeg.len() > 40);
    let b64_small = encode_base64_jpeg(&img_white, 40).unwrap_or_default();
    check(b64_small.len() > 20);

    let caps = detect_os_capabilities();
    check(!caps.os.is_empty());
    check(!caps.arch.is_empty());
    check(!caps.screen_capture_tool.is_empty());
    check(!caps.display_server.is_empty());

    let caps_mcp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"get_os_capabilities","arguments":{}}}"#, &store).unwrap_or_default();
    check(caps_mcp.contains("screen_capture_tool"));
    let som_mcp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"render_som_preview","arguments":{}}}"#, &store).unwrap_or_default();
    check(som_mcp.contains("SOM_OK_BYTES="));
    check(list_resp.contains("get_os_capabilities"));
    check(list_resp.contains("render_som_preview"));

    // --- 7. 20 Phase-3 Native Actuator, Autonomous Loop & 11-Tool MCP Checks ---
    check(sanitize_text_input("hello\n\r\0world") == "helloworld");
    check(sanitize_text_input("abc 123").len() == 7);

    let click_act = ActionKind::Click { x: 120, y: 240 };
    check(check_action_safety("Blender 4.2", &click_act, false).is_ok());
    check(check_action_safety("HDFC NetBanking", &click_act, false).is_err());
    check(check_action_safety("Amazon Checkout", &click_act, false).is_err());
    check(check_action_safety("Amazon Checkout", &click_act, true).is_ok());
    check(check_action_safety("Desktop", &ActionKind::OpenTarget { target: "1Password".into() }, false).is_err());

    check(preview_os_command(&click_act, "windows").contains("SetCursorPos(120,240)"));
    check(preview_os_command(&click_act, "macos").contains("cliclick"));
    check(preview_os_command(&click_act, "linux").contains("xdotool mousemove"));

    let dry_ok = execute_action(&click_act, "Blender 4.2", true, false);
    check(dry_ok.dry_run && !dry_ok.executed && dry_ok.blocked_reason.is_none());
    let red_blk = execute_action(&click_act, "Google Pay (GPay)", true, false);
    check(red_blk.blocked_reason.as_deref().unwrap_or("").contains("TRUST_ZONE_RED"));

    let parsed_click = parse_action_from_llm_json(r#"```json
{"action":"click","x":300,"y":400}
```"#);
    check(parsed_click == Ok(ActionKind::Click { x: 300, y: 400 }));
    let parsed_done = parse_action_from_llm_json(r#"{"action":"done","summary":"Saved PNG"}"#);
    check(parsed_done == Ok(ActionKind::Done { summary: "Saved PNG".into() }));
    check(parse_action_from_llm_json(r#"{"action":"unknown_xyz"}"#).is_err());

    let mut lg = LoopGuard::default();
    check(lg.record_and_allow("click:10:20"));
    check(lg.record_and_allow("click:10:20"));
    check(!lg.record_and_allow("click:10:20"));

    check(should_skip_vision_frame(&img_white, &img_white_2, 10));
    let mcp_act = handle_mcp_request(
        r#"{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"execute_action_plan","arguments":{"action_json":"{\"action\":\"click\",\"x\":50,\"y\":60}","target_context":"Blender","dry_run":true}}}"#,
        &store,
    ).unwrap_or_default();
    let cfg = AgentConfig::default();
    check(mcp_act.contains("dry_run"));
    check(cfg.max_steps == 20 && cfg.thermal_max_width == 960);
    let mcp_parse = handle_mcp_request(
        r#"{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"parse_agent_step","arguments":{"raw_json":"{\"action\":\"wait\",\"ms\":300}"}}}"#,
        &store,
    ).unwrap_or_default();
    check(mcp_parse.contains("300"));

    let failed = total - passed;
    let pct = if total == 0 { 0.0 } else { (passed as f64 / total as f64) * 100.0 };

    BenchmarkReport {
        version: "6.0.0-core-rust-phase3".to_string(),
        os: std::env::consts::OS.to_string(),
        arch: std::env::consts::ARCH.to_string(),
        total,
        passed,
        failed,
        pass_rate_pct: (pct * 100.0).round() / 100.0,
        note: "Automated Rust unit tests only (logic, Vision, OS adapter, Actuator safety & MCP); NOT real-hardware GUI accuracy.".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_140_checks_pass() {
        let rep = run_140_check_benchmark();
        assert_eq!(rep.total, 140, "Expected 140 unit checks");
        assert_eq!(rep.passed, 140, "All 140 unit checks must pass");
    }
}
