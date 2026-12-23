use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::fs;
use std::path::Path;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GhostSkill {
    pub skill_id: String,
    pub app_or_domain: String,
    pub title: String,
    pub steps_compact: String,
    pub verified_runs: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FailureLesson {
    pub app_or_domain: String,
    pub goal: String,
    pub reason: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct EvolutionStore {
    pub version: String,
    pub verified_tasks: u32,
    pub skills: Vec<GhostSkill>,
    pub failure_lessons: Vec<FailureLesson>,
}

impl EvolutionStore {
    pub fn new() -> Self {
        Self {
            version: "6.0.0".to_string(),
            verified_tasks: 0,
            skills: Vec::new(),
            failure_lessons: Vec::new(),
        }
    }

    pub fn load_or_new(path: &Path) -> Self {
        if let Ok(raw) = fs::read_to_string(path) {
            if let Ok(parsed) = serde_json::from_str::<Self>(&raw) {
                return parsed;
            }
        }
        Self::new()
    }

    pub fn save(&self, path: &Path) -> Result<(), String> {
        let json = serde_json::to_string_pretty(self).map_err(|e| e.to_string())?;
        fs::write(path, json).map_err(|e| e.to_string())
    }

    pub fn record_verified_skill(
        &mut self,
        skill_id: &str,
        app_or_domain: &str,
        title: &str,
        steps_compact: &str,
    ) {
        self.verified_tasks += 1;
        if let Some(existing) = self.skills.iter_mut().find(|s| s.skill_id == skill_id) {
            existing.verified_runs += 1;
            existing.steps_compact = steps_compact.to_string();
            return;
        }
        self.skills.push(GhostSkill {
            skill_id: skill_id.to_string(),
            app_or_domain: app_or_domain.to_string(),
            title: title.to_string(),
            steps_compact: steps_compact.to_string(),
            verified_runs: 1,
        });
    }

    pub fn record_failure_lesson(&mut self, app_or_domain: &str, goal: &str, reason: &str) {
        if self.failure_lessons.len() >= 100 {
            self.failure_lessons.remove(0);
        }
        self.failure_lessons.push(FailureLesson {
            app_or_domain: app_or_domain.to_string(),
            goal: goal.to_string(),
            reason: reason.to_string(),
        });
    }

    pub fn find_relevant_skill(&self, goal: &str) -> Option<&GhostSkill> {
        let q_tokens = tokenize(goal);
        if q_tokens.is_empty() {
            return None;
        }
        self.skills
            .iter()
            .filter_map(|sk| {
                let s_tokens = tokenize(&format!("{} {}", sk.title, sk.app_or_domain));
                let overlap = q_tokens.intersection(&s_tokens).count();
                if overlap > 0 {
                    Some((overlap, sk))
                } else {
                    None
                }
            })
            .max_by_key(|(score, _)| *score)
            .map(|(_, sk)| sk)
    }

    pub fn scorecard(&self) -> String {
        format!(
            "GhostDive Core-Rust v6.0 • Verified Tasks: {} | Auto-Skills: {} | Avoidance Lessons: {}",
            self.verified_tasks,
            self.skills.len(),
            self.failure_lessons.len()
        )
    }
}

fn tokenize(text: &str) -> HashSet<String> {
    text.to_lowercase()
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| w.len() >= 3)
        .map(|w| w.to_string())
        .collect()
}
