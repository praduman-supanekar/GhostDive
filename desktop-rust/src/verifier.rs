use serde::{Deserialize, Serialize};

const OS_ERROR_PATTERNS: &[&str] = &[
    "invalid format",
    "couldn't",
    "could not",
    "failed to",
    "can't open",
    "cannot open",
    "something went wrong",
    "no internet",
    "network error",
    "permission denied",
    "access denied",
    "not supported",
    "unable to",
    "file not found",
];

pub fn detect_os_error_toast(screen_text: &str) -> Option<&'static str> {
    if screen_text.trim().is_empty() {
        return None;
    }
    let lower = screen_text.to_lowercase();
    for pat in OS_ERROR_PATTERNS {
        if lower.contains(pat) {
            return Some(*pat);
        }
    }
    None
}

pub fn is_calculator_type_blocked(app_name: &str, action: &str) -> bool {
    action.eq_ignore_ascii_case("type") && app_name.to_lowercase().contains("calc")
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct WorkingScratchpad {
    pub facts: Vec<String>,
}

impl WorkingScratchpad {
    pub fn add_fact(&mut self, fact: &str) -> bool {
        let trimmed = fact.trim();
        if trimmed.is_empty() {
            return false;
        }
        let clipped: String = trimmed.chars().take(120).collect();
        if self.facts.iter().any(|f| f.eq_ignore_ascii_case(&clipped)) {
            return false;
        }
        self.facts.push(clipped);
        true
    }

    pub fn prompt_block(&self) -> String {
        if self.facts.is_empty() {
            String::new()
        } else {
            format!(
                "SAVED_FACTS (DO NOT RE-CHECK THESE): {}",
                self.facts.join(" | ")
            )
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct PingPongBreaker {
    app_trail: Vec<String>,
    pub hits: usize,
}

impl PingPongBreaker {
    pub fn record_and_check(&mut self, app: &str) -> Option<String> {
        self.app_trail.push(app.to_string());
        let n = self.app_trail.len();
        if n >= 4
            && self.app_trail[n - 1] == self.app_trail[n - 3]
            && self.app_trail[n - 2] == self.app_trail[n - 4]
            && self.app_trail[n - 1] != self.app_trail[n - 2]
        {
            self.hits += 1;
            return Some(format!(
                "LOOP_BREAKER: Bouncing between {} and {} — use SAVED_FACTS and move to the NEXT unfinished sub-goal NOW.",
                self.app_trail[n - 2],
                self.app_trail[n - 1]
            ));
        }
        None
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProofContract {
    pub goal: String,
    pub required_subgoals: Vec<String>,
    pub completed_subgoals: usize,
}

impl ProofContract {
    pub fn new(goal: &str, required_subgoals: Vec<String>) -> Self {
        Self {
            goal: goal.to_string(),
            required_subgoals,
            completed_subgoals: 0,
        }
    }

    pub fn is_satisfied(&self) -> bool {
        self.required_subgoals.is_empty() || self.completed_subgoals >= self.required_subgoals.len()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SkillGateResult {
    pub allowed: bool,
    pub reason: String,
}

pub fn evaluate_skill_promotion_gate(
    judge_passed: bool,
    error_toasts: usize,
    loop_hits: usize,
    checklist_total: usize,
    checklist_done: usize,
    step_count: usize,
) -> SkillGateResult {
    if !judge_passed {
        return SkillGateResult {
            allowed: false,
            reason: "JUDGE_REJECTED".to_string(),
        };
    }
    if error_toasts > 0 {
        return SkillGateResult {
            allowed: false,
            reason: format!("HAD_{}_OS_ERRORS", error_toasts),
        };
    }
    if loop_hits > 0 {
        return SkillGateResult {
            allowed: false,
            reason: format!("HAD_{}_LOOP_HITS", loop_hits),
        };
    }
    if step_count == 0 {
        return SkillGateResult {
            allowed: false,
            reason: "ZERO_STEPS".to_string(),
        };
    }
    if checklist_total > 0 && checklist_done < checklist_total {
        return SkillGateResult {
            allowed: false,
            reason: format!("INCOMPLETE_CHECKLIST_{}_OF_{}", checklist_done, checklist_total),
        };
    }
    SkillGateResult {
        allowed: true,
        reason: "VERIFIED_CLEAN".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn verifier_blocks_poisoned_skills() {
        assert_eq!(detect_os_error_toast("Invalid format used."), Some("invalid format"));
        assert_eq!(detect_os_error_toast("30,000"), None);
        let ok = evaluate_skill_promotion_gate(true, 0, 0, 3, 3, 6);
        assert!(ok.allowed);
        let bad = evaluate_skill_promotion_gate(true, 1, 0, 3, 3, 6);
        assert!(!bad.allowed);
    }
}
