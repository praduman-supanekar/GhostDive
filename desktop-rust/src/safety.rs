use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum TrustLevel {
    Green,
    Yellow,
    Red,
}

const RED_PATTERNS: &[&str] = &[
    "1password", "bitwarden", "keepass", "lastpass", "keychain",
    "netbanking", "hdfcbank", "icicibank", "onlinesbi", "axisbank",
    "metamask", "phantom", "ledger live", "trezor", "binance",
    "upi", "gpay", "phonepe", "paytm", "banking",
];

const YELLOW_PATTERNS: &[&str] = &[
    "checkout", "payment", "pay now", "buy now", "purchase",
    "delete", "remove permanently", "format disk", "rm -rf",
    "transfer", "send money", "publish", "submit order",
];

pub fn classify_target(app_or_url: &str) -> TrustLevel {
    let lower = app_or_url.to_lowercase();
    for pat in RED_PATTERNS {
        if lower.contains(pat) {
            return TrustLevel::Red;
        }
    }
    for pat in YELLOW_PATTERNS {
        if lower.contains(pat) {
            return TrustLevel::Yellow;
        }
    }
    TrustLevel::Green
}

pub fn is_risky_action(action: &str, target: &str) -> bool {
    let combined = format!("{} {}", action, target).to_lowercase();
    if classify_target(&combined) != TrustLevel::Green {
        return true;
    }
    let act = action.to_lowercase();
    (act == "click" || act == "tap" || act == "press")
        && (combined.contains("delete") || combined.contains("pay") || combined.contains("send"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn trust_levels_work() {
        assert_eq!(classify_target("Blender 4.2"), TrustLevel::Green);
        assert_eq!(classify_target("https://netbanking.hdfcbank.com"), TrustLevel::Red);
        assert_eq!(classify_target("Checkout - Pay Now"), TrustLevel::Yellow);
        assert!(is_risky_action("click", "Delete Account"));
        assert!(!is_risky_action("click", "Render Image"));
    }
}
