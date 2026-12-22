package com.ghosttap.agent

enum class GhostState(val label: String) {
    IDLE("Idle"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    TAPPING("Tapping"),
    DRAWING("Drawing"),
    TYPING("Typing"),
    WAITING_PERMISSION("Ask Permission"),
    PRIVACY_LOCK("Privacy Lock"),
    KILLED("Stopped");

    companion object {
        fun fromString(raw: String?): GhostState {
            return when (raw?.uppercase()?.trim()) {
                "LISTENING" -> LISTENING
                "THINKING" -> THINKING
                "TAPPING", "TAP", "SWIPE" -> TAPPING
                "DRAWING", "DRAW" -> DRAWING
                "TYPING", "TYPE" -> TYPING
                "WAITING_PERMISSION", "ASK" -> WAITING_PERMISSION
                "PRIVACY_LOCK", "BLOCKED" -> PRIVACY_LOCK
                "KILLED", "STOP" -> KILLED
                else -> IDLE
            }
        }
    }
}
