use crate::benchmark::run_100_check_benchmark;
use crate::evolution::EvolutionStore;
use crate::pro_apps::{build_blender_render_script, detect_workflow, shortcut_hint};
use crate::safety::classify_target;
use crate::verifier::{detect_os_error_toast, evaluate_skill_promotion_gate};
use serde_json::{json, Value};

pub const MCP_TOOL_NAMES: &[&str] = &[
    "run_desktop_task",
    "verify_task_completion",
    "check_trust_zone",
    "get_pro_app_shortcuts",
    "generate_blender_script",
    "get_evolution_stats",
    "run_accuracy_benchmark",
];

pub fn handle_mcp_request(raw_line: &str, store: &EvolutionStore) -> Option<String> {
    let req: Value = serde_json::from_str(raw_line).ok()?;
    let id = req.get("id").cloned().unwrap_or(Value::Null);
    let method = req.get("method").and_then(|m| m.as_str()).unwrap_or("");

    let result = match method {
        "initialize" => json!({
            "protocolVersion": "2024-11-05",
            "serverInfo": { "name": "ghostdive-core-rust", "version": "6.0.0" },
            "capabilities": { "tools": {} }
        }),
        "tools/list" => {
            let tools: Vec<Value> = MCP_TOOL_NAMES
                .iter()
                .map(|name| json!({ "name": name, "description": format!("GhostDive Core-Rust v6.0 tool: {}", name) }))
                .collect();
            json!({ "tools": tools })
        }
        "tools/call" => {
            let tool_name = req["params"]["name"].as_str().unwrap_or("");
            let args = &req["params"]["arguments"];
            let text_out = match tool_name {
                "check_trust_zone" => {
                    let target = args["target"].as_str().unwrap_or("");
                    format!("{:?}", classify_target(target))
                }
                "get_pro_app_shortcuts" => {
                    let goal = args["goal"].as_str().unwrap_or("");
                    let wf = detect_workflow(goal);
                    shortcut_hint(wf, std::env::consts::OS).to_string()
                }
                "generate_blender_script" => {
                    let inp = args["input_model"].as_str().unwrap_or("model.glb");
                    let out = args["output_png"].as_str().unwrap_or("render.png");
                    let samples = args["samples"].as_u64().unwrap_or(64) as u32;
                    build_blender_render_script(inp, out, samples)
                }
                "verify_task_completion" => {
                    let screen = args["screen_text"].as_str().unwrap_or("");
                    let err_count = if detect_os_error_toast(screen).is_some() { 1 } else { 0 };
                    let gate = evaluate_skill_promotion_gate(true, err_count, 0, 1, 1, 2);
                    serde_json::to_string(&gate).unwrap_or_default()
                }
                "get_evolution_stats" => store.scorecard(),
                "run_accuracy_benchmark" => {
                    let rep = run_100_check_benchmark();
                    serde_json::to_string(&rep).unwrap_or_default()
                }
                "run_desktop_task" => {
                    let goal = args["goal"].as_str().unwrap_or("");
                    let wf = detect_workflow(goal);
                    format!("Queued Core-Rust workflow {:?} for goal: {}", wf, goal)
                }
                _ => format!("Unknown tool: {}", tool_name),
            };
            json!({ "content": [{ "type": "text", "text": text_out }] })
        }
        _ => json!({ "ok": true }),
    };

    Some(
        json!({
            "jsonrpc": "2.0",
            "id": id,
            "result": result
        })
        .to_string(),
    )
}
