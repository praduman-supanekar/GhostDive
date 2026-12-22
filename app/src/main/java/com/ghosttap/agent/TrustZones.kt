package com.ghosttap.agent

enum class TrustLevel { GREEN, YELLOW, RED }

object TrustZones {
    private val RED_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.sbi.lotusintouch",
        "com.snapwork.hdfc",
        "com.csam.icici.bank.imobile",
        "com.axis.mobile",
        "com.android.vending",
        "com.bitwarden.vault",
        "com.onepassword.android"
    )

    private val YELLOW_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.gm",
        "com.linkedin.android",
        "com.google.android.apps.messaging",
        "org.telegram.messenger",
        "com.instagram.android",
        "com.twitter.android"
    )

    private val RISKY_KEYWORDS = listOf(
        "pay", "payment", "upi", "pin", "otp", "password", "cvv",
        "send", "submit", "delete", "remove", "uninstall", "transfer",
        "trash", "erase", "format", "reset", "clear all", "destroy",
        "discard", "factory", "deactivate", "revoke", "logout", "sign out",
        "publish", "post", "checkout", "purchase", "buy now", "place order",
        "confirm order", "allow", "grant"
    )

    fun classifyPackage(pkg: String?): TrustLevel {
        if (pkg.isNullOrBlank()) return TrustLevel.YELLOW
        if (RED_PACKAGES.contains(pkg)) return TrustLevel.RED
        if (pkg.contains("bank", ignoreCase = true) ||
            pkg.contains("wallet", ignoreCase = true) ||
            pkg.contains("upi", ignoreCase = true)
        ) return TrustLevel.RED
        if (YELLOW_PACKAGES.contains(pkg)) return TrustLevel.YELLOW
        return TrustLevel.GREEN
    }

    fun isRiskyAction(pkg: String?, targetText: String?, actionType: String): Boolean {
        val level = classifyPackage(pkg)
        if (level == TrustLevel.RED) return true
        val lower = (targetText ?: "").lowercase()
        if (RISKY_KEYWORDS.any { lower.contains(it) }) return true
        if (level == TrustLevel.YELLOW && (actionType == "tap" || actionType == "type")) {
            if (lower.contains("send") || lower.contains("post") || lower.contains("delete")) {
                return true
            }
        }
        return false
    }
}
