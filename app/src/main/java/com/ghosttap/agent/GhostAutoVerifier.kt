package com.ghosttap.agent

import android.view.accessibility.AccessibilityNodeInfo

/**
 * GhostDive v5.7.0 — Deterministic OS-Level Auto-Verifier & Anti-Poisoning Skill Gate.
 * Prevents premature/fake "done" claims and blocks broken or looped runs from
 * poisoning the Evolution Engine's crystallized skill library.
 */
object GhostAutoVerifier {

    private val ERROR_PATTERNS = listOf(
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
        "not supported",
        "unable to"
    )

    /**
     * Layer 3: Scan visible Accessibility UI text for OS/app error messages or toasts.
     * Returns the matched error phrase if an error is present, or null when clean.
     */
    fun detectErrorToast(screenText: String): String? {
        if (screenText.isBlank()) return null
        val lower = screenText.lowercase()
        for (pat in ERROR_PATTERNS) {
            if (lower.contains(pat)) {
                return pat
            }
        }
        return null
    }

    /**
     * Layer 3: Verify via Android Accessibility nodes whether expected text actually landed
     * in an editable field after a type action.
     */
    fun verifyTextEntered(root: AccessibilityNodeInfo?, expectedText: String): Boolean {
        if (root == null || expectedText.isBlank()) return false
        val needle = expectedText.trim().lowercase().take(24)
        if (needle.isEmpty()) return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 120) {
            val node = queue.removeFirst()
            visited++
            val txt = node.text?.toString().orEmpty().lowercase()
            if (node.isEditable && txt.contains(needle)) {
                return true
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    /**
     * Layer 4: Anti-Poisoning Skill Promotion Gate.
     * Only clean, judge-verified, zero-error, zero-loop trajectories are allowed to
     * crystallize into reusable .ghostskill entries.
     */
    fun evaluateSkillPromotionGate(
        judgePassed: Boolean,
        errorToastCount: Int,
        loopBreakerHits: Int,
        checklistSize: Int,
        checklistDone: Int,
        stepCount: Int
    ): Pair<Boolean, String> {
        if (!judgePassed) return false to "JUDGE_REJECTED"
        if (errorToastCount > 0) return false to "HAD_${errorToastCount}_OS_ERRORS"
        if (loopBreakerHits > 0) return false to "HAD_${loopBreakerHits}_LOOP_HITS"
        if (stepCount <= 0) return false to "ZERO_STEPS"
        if (checklistSize > 0 && checklistDone in 0 until checklistSize) {
            return false to "INCOMPLETE_CHECKLIST_${checklistDone}_OF_${checklistSize}"
        }
        return true to "VERIFIED_CLEAN"
    }
}
