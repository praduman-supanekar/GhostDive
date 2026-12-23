use crate::evolution::EvolutionStore;
use crate::llm::extract_json_object;
use crate::mcp::{handle_mcp_request, MCP_TOOL_NAMES};
use crate::pro_apps::{build_blender_render_script, cdp_endpoint_url, detect_workflow, shortcut_hint, ProWorkflowKind};
use crate::safety::{classify_target, is_risky_action, TrustLevel};
use crate::verifier::{
    detect_os_error_toast, evaluate_skill_promotion_gate, is_calculator_type_blocked,
    PingPongBreaker, ProofContract, WorkingScratchpad,
};
use serde::Serialize;
use std::time::Instant;

#[derive(Debug, Serialize)]
pub struct BenchmarkReport {
    pub version: String,
    pub os: String,
    pub arch: String,
    pub passed: usize,
    pub total: usize,
    pub score_pct: f64,
    pub elapsed_ms: f64,
}

pub fn run_100_check_benchmark() -> BenchmarkReport {
    let start = Instant::now();
    let mut passed = 0usize;
    let mut total = 0usize;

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
    check(!is_calculator_type_blocked("Samsung Calculator", "tap"));
    check(!is_calculator_type_blocked("Google Keep", "type"));

    // --- 3. 15 Scratchpad & Ping-Pong Loop Breaker Checks ---
    let mut sp = WorkingScratchpad::default();
    check(sp.prompt_block().is_empty());
    check(sp.add_fact("weather=29C"));
    check(!sp.add_fact("WEATHER=29C")); // dedupe
    check(!sp.add_fact("   "));
    check(sp.add_fact("calc=30000"));
    check(sp.facts.len() == 2);
    check(sp.prompt_block().contains("weather=29C"));
    check(sp.prompt_block().contains("calc=30000"));
    check(sp.prompt_block().contains("DO NOT RE-CHECK"));

    let mut pb = PingPongBreaker::default();
    check(pb.record_and_check("chrome").is_none());
    check(pb.record_and_check("calculator").is_none());
    check(pb.record_and_check("chrome").is_none());
    check(pb.record_and_check("calculator").is_some());
    check(pb.hits == 1);
    check(pb.record_and_check("keep").is_none());

    // --- 4. 15 Anti-Poisoning Skill Gate & Proof-of-Done Checks ---
    check(evaluate_skill_promotion_gate(true, 0, 0, 3, 3, 5).allowed);
    check(evaluate_skill_promotion_gate(true, 0, 0, 0, 0, 2).allowed);
    check(!evaluate_skill_promotion_gate(false, 0, 0, 3, 3, 5).allowed);
    check(!evaluate_skill_promotion_gate(true, 1, 0, 3, 3, 5).allowed);
    check(!evaluate_skill_promotion_gate(true, 0, 1, 3, 3, 5).allowed);
    check(!evaluate_skill_promotion_gate(true, 0, 0, 3, 2, 5).allowed);
    check(!evaluate_skill_promotion_gate(true, 0, 0, 3, 3, 0).allowed);
    check(evaluate_skill_promotion_gate(false, 0, 0, 1, 1, 1).reason == "JUDGE_REJECTED");
    check(evaluate_skill_promotion_gate(true, 2, 0, 1, 1, 1).reason == "HAD_2_OS_ERRORS");
    check(evaluate_skill_promotion_gate(true, 0, 3, 1, 1, 1).reason == "HAD_3_LOOP_HITS");
    check(evaluate_skill_promotion_gate(true, 0, 0, 4, 2, 3).reason == "INCOMPLETE_CHECKLIST_2_OF_4");

    let mut pc = ProofContract::new("3-step goal", vec!["G1".into(), "G2".into(), "G3".into()]);
    check(!pc.is_satisfied());
    pc.completed_subgoals = 2;
    check(!pc.is_satisfied());
    pc.completed_subgoals = 3;
    check(pc.is_satisfied());
    check(is_risky_action("click", "Delete Project"));

    // --- 5. 15 Pro-Apps (3D/Blender, Photography, CDP, File Dialog) Checks ---
    check(detect_workflow("Import model into Blender and render 3D") == ProWorkflowKind::Blender3D);
    check(detect_workflow("Convert photo to 3D on Tripo") == ProWorkflowKind::Web3DCDP);
    check(detect_workflow("Color grade portrait in Lightroom") == ProWorkflowKind::PhotoEditing);
    check(detect_workflow("Export file as PNG") == ProWorkflowKind::FileDialogFastFill);
    check(detect_workflow("Check weather and open notes") == ProWorkflowKind::GeneralDesktop);
    check(shortcut_hint(ProWorkflowKind::Blender3D, "macos").contains("Cmd+S"));
    check(shortcut_hint(ProWorkflowKind::Blender3D, "windows").contains("Ctrl+S"));
    check(shortcut_hint(ProWorkflowKind::FileDialogFastFill, "macos").contains("Cmd+Shift+G"));
    check(shortcut_hint(ProWorkflowKind::FileDialogFastFill, "linux").contains("Ctrl+L"));
    check(shortcut_hint(ProWorkflowKind::PhotoEditing, "windows").contains("4x Sniper Zoom"));
    check(shortcut_hint(ProWorkflowKind::Web3DCDP, "macos").contains("9222"));
    check(cdp_endpoint_url(9222) == "http://127.0.0.1:9222/json");

    let bscript = build_blender_render_script("chair.glb", "out.png", 64);
    check(bscript.contains("import_scene.gltf"));
    check(bscript.contains("CYCLES"));
    check(bscript.contains("GHOSTDIVE_BLENDER_RENDER_OK"));

    // --- 6. 15 JSON Parser, Evolution Store & 7-Tool MCP Protocol Checks ---
    check(extract_json_object(r#"{"passed":true,"missing":""}"#).is_ok());
    check(extract_json_object("```json\n{\"action\":\"tap\",\"id\":7}\n```").is_ok());
    check(extract_json_object("prefix {\"ok\":1} suffix").is_ok());
    check(extract_json_object("no json here").is_err());

    let mut store = EvolutionStore::new();
    store.record_verified_skill("blender_render", "blender", "Blender Cycles Render", "1. Import -> 2. Render");
    store.record_verified_skill("blender_render", "blender", "Blender Cycles Render", "1. Import -> 2. Render");
    store.record_failure_lesson("calculator", "1250*24", "Blocked poisoned skill");
    check(store.verified_tasks == 2);
    check(store.skills.len() == 1);
    check(store.skills[0].verified_runs == 2);
    check(store.failure_lessons.len() == 1);
    check(store.find_relevant_skill("render blender scene").is_some());
    check(store.scorecard().contains("Core-Rust v6.0"));

    check(MCP_TOOL_NAMES.len() == 7);
    let init_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":1,"method":"initialize"}"#, &store);
    check(init_resp.as_deref().unwrap_or("").contains("ghostdive-core-rust"));
    let list_resp = handle_mcp_request(r#"{"jsonrpc":"2.0","id":2,"method":"tools/list"}"#, &store);
    check(list_resp.as_deref().unwrap_or("").contains("generate_blender_script"));
    let call_resp = handle_mcp_request(
        r#"{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"check_trust_zone","arguments":{"target":"1Password"}}}"#,
        &store,
    );
    check(call_resp.as_deref().unwrap_or("").contains("Red"));
    let stats_resp = handle_mcp_request(
        r#"{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_evolution_stats","arguments":{}}}"#,
        &store,
    );
    check(stats_resp.as_deref().unwrap_or("").contains("Auto-Skills: 1"));

    let elapsed_ms = start.elapsed().as_secs_f64() * 1000.0;
    let score_pct = if total > 0 {
        (passed as f64 / total as f64) * 100.0
    } else {
        0.0
    };

    BenchmarkReport {
        version: "6.0.0-rust-phase1".to_string(),
        os: std::env::consts::OS.to_string(),
        arch: std::env::consts::ARCH.to_string(),
        passed,
        total,
        score_pct: (score_pct * 100.0).round() / 100.0,
        elapsed_ms: (elapsed_ms * 100.0).round() / 100.0,
    }
}
