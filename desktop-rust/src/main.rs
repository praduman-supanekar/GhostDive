mod actuator;
mod agent_loop;
mod benchmark;
mod evolution;
mod llm;
mod mcp;
mod os_adapter;
mod pro_apps;
mod safety;
mod verifier;
mod vision;

use agent_loop::{run_autonomous_loop, run_headless_gui_e2e, AgentConfig};
use benchmark::run_140_check_benchmark;
use evolution::EvolutionStore;
use llm::{call_text_llm, call_vision_llm, extract_json_object};
use mcp::{handle_mcp_request, MCP_TOOL_NAMES};
use os_adapter::detect_os_capabilities;
use pro_apps::{detect_workflow, shortcut_hint};
use std::io::{self, BufRead, Write};
use std::path::Path;
use std::process;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let store_path = Path::new("ghostdive_evolution_v6.json");
    let store = EvolutionStore::load_or_new(store_path);

    if args.iter().any(|a| a == "--version" || a == "-V") {
        println!("GhostDive Core-Rust v6.0.0 ({}-{})", std::env::consts::OS, std::env::consts::ARCH);
        return;
    }

    if args.iter().any(|a| a == "--os-caps") {
        let caps = detect_os_capabilities();
        println!("{}", serde_json::to_string_pretty(&caps).unwrap_or_default());
        return;
    }

    if args.iter().any(|a| a == "--self-test") {
        let rep = run_140_check_benchmark();
        if rep.passed == rep.total && rep.total == 140 {
            println!(
                "GHOSTDIVE_CORE_RUST_V6.0.0_SELF_TEST_PASSED (OS={}, ARCH={}, MCP={}_TOOLS)",
                rep.os,
                rep.arch,
                MCP_TOOL_NAMES.len()
            );
            return;
        } else {
            eprintln!("SELF_TEST_FAILED: {}/{}", rep.passed, rep.total);
            process::exit(1);
        }
    }

    if args.iter().any(|a| a == "--benchmark") {
        let rep = run_140_check_benchmark();
        println!("{}", serde_json::to_string_pretty(&rep).unwrap_or_default());
        if rep.passed != rep.total {
            process::exit(1);
        }
        return;
    }

    if args.iter().any(|a| a == "--gui-e2e") {
        let x: i32 = args
            .iter()
            .position(|a| a == "--x")
            .and_then(|i| args.get(i + 1))
            .and_then(|s| s.parse().ok())
            .unwrap_or(200);
        let y: i32 = args
            .iter()
            .position(|a| a == "--y")
            .and_then(|i| args.get(i + 1))
            .and_then(|s| s.parse().ok())
            .unwrap_or(150);
        match run_headless_gui_e2e(x, y) {
            Ok(rep) => {
                println!("{}", serde_json::to_string_pretty(&rep).unwrap_or_default());
                if !rep.verified_screen_mutation {
                    eprintln!("GUI_E2E_FAILED: No verified screen pixel mutation after click!");
                    process::exit(1);
                }
                println!("GHOSTDIVE_CORE_RUST_LIVE_GUI_E2E_VERIFIED (changed_pixels={})", rep.changed_pixels);
                return;
            }
            Err(e) => {
                eprintln!("GUI_E2E_ERROR: {}", e);
                process::exit(1);
            }
        }
    }

    if let Some(idx) = args.iter().position(|a| a == "--run") {
        let goal = args.get(idx + 1).map(|s| s.as_str()).unwrap_or("");
        if goal.trim().is_empty() {
            eprintln!("Provide a goal: ghostdive --run \"Open Blender and render scene\"");
            process::exit(2);
        }
        let provider = std::env::var("GHOSTDIVE_PROVIDER").unwrap_or_else(|_| "gemini".to_string());
        let api_key = std::env::var("GHOSTDIVE_API_KEY").unwrap_or_default();
        let model = std::env::var("GHOSTDIVE_MODEL").unwrap_or_default();
        if api_key.is_empty() && provider != "ollama" {
            eprintln!("Set GHOSTDIVE_API_KEY (for gemini/groq/openrouter/openai) to run autonomous loop.");
            process::exit(2);
        }
        let max_steps = args
            .iter()
            .position(|a| a == "--max-steps")
            .and_then(|i| args.get(i + 1))
            .and_then(|s| s.parse().ok())
            .unwrap_or(20);
        let cfg = AgentConfig {
            max_steps,
            dry_run: args.iter().any(|a| a == "--dry-run"),
            allow_yellow: args.iter().any(|a| a == "--allow-yellow"),
            thermal_max_width: 960,
        };
        match run_autonomous_loop(goal, &provider, &api_key, &model, &cfg) {
            Ok(summary) => {
                println!("{}", serde_json::to_string_pretty(&summary).unwrap_or_default());
                if !summary.completed {
                    process::exit(1);
                }
            }
            Err(e) => {
                eprintln!("RUN_ERROR: {}", e);
                process::exit(1);
            }
        }
        return;
    }

    if args.iter().any(|a| a == "--mcp") {
        let stdin = io::stdin();
        let mut stdout = io::stdout();
        for line in stdin.lock().lines().map_while(Result::ok) {
            let trimmed = line.trim();
            if trimmed.is_empty() {
                continue;
            }
            if let Some(resp) = handle_mcp_request(trimmed, &store) {
                let _ = writeln!(stdout, "{}", resp);
                let _ = stdout.flush();
            }
        }
        return;
    }

    if let Some(idx) = args.iter().position(|a| a == "--pro-hint") {
        let goal = args.get(idx + 1).map(|s| s.as_str()).unwrap_or("");
        let wf = detect_workflow(goal);
        println!("Workflow: {:?}\n{}", wf, shortcut_hint(wf, std::env::consts::OS));
        return;
    }

    if let Some(idx) = args.iter().position(|a| a == "--plan") {
        let goal = args.get(idx + 1).map(|s| s.as_str()).unwrap_or("");
        let provider = std::env::var("GHOSTDIVE_PROVIDER").unwrap_or_else(|_| "gemini".to_string());
        let api_key = std::env::var("GHOSTDIVE_API_KEY").unwrap_or_default();
        let model = std::env::var("GHOSTDIVE_MODEL").unwrap_or_default();
        if api_key.is_empty() && provider != "ollama" {
            eprintln!("Set GHOSTDIVE_API_KEY (or GHOSTDIVE_PROVIDER=ollama) to run live planning.");
            process::exit(2);
        }
        let wf = detect_workflow(goal);
        let hint = shortcut_hint(wf, std::env::consts::OS);
        let prompt = format!(
            "You are GhostDive Core-Rust v6.0 Planner. Return ONLY JSON {{\"steps\":[...],\"proof_of_done\":[...]}}.\nHINT: {}\nGOAL: {}",
            hint, goal
        );
        let res = if let Ok(b64) = std::env::var("GHOSTDIVE_SCREEN_B64") {
            call_vision_llm(&provider, &api_key, &model, &prompt, &b64)
        } else {
            call_text_llm(&provider, &api_key, &model, &prompt)
        };
        match res {
            Ok(raw) => match extract_json_object(&raw) {
                Ok(val) => println!("{}", serde_json::to_string_pretty(&val).unwrap_or(raw)),
                Err(_) => println!("{}", raw),
            },
            Err(e) => {
                eprintln!("Planner error: {}", e);
                process::exit(1);
            }
        }
        return;
    }

    println!("GhostDive Core-Rust v6.0.0 — Native Vision, Actuator & 3-OS Desktop Agent");
    println!("Usage:");
    println!("  ghostdive --run \"<goal>\" [--dry-run]  Run live Vision -> Action autonomous loop");
    println!("  ghostdive --self-test                 Verify core + Vision + Actuator + 11 MCP tools (140 checks)");
    println!("  ghostdive --benchmark                 Run 140-check automated unit benchmark");
    println!("  ghostdive --os-caps                   Show native OS display & capture capabilities");
    println!("  ghostdive --gui-e2e                   Run live X11/Desktop screenshot -> SoM -> click -> Pixel-Diff E2E");
    println!("  ghostdive --mcp                       Start JSON-RPC 2.0 MCP stdio server");
    println!("  ghostdive --pro-hint \"<goal>\"         Show 3D/Photo/CDP fast-path hint");
    println!("  ghostdive --plan \"<goal>\"             Generate Proof-of-Done plan via Text/Vision LLM");
}
