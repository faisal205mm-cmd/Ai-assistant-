package com.example.core

object NovaConstants {
    const val CHANNEL_REMINDERS_ID = "nova_reminders_channel"
    const val CHANNEL_WAKEWORD_ID = "nova_wakeword_channel"
    const val WAKEWORD_NOTIFICATION_ID = 4101
    const val ACTION_STOP_WAKEWORD = "com.example.action.STOP_WAKEWORD"
    const val ACTION_WAKEWORD_DETECTED = "com.example.action.WAKEWORD_DETECTED"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"
    const val EXTRA_REMINDER_TITLE = "extra_reminder_title"

    const val ROUTE_HOME = "home"
    const val ROUTE_HISTORY = "history"
    const val ROUTE_MEMORY = "memory"
    const val ROUTE_TOOLS = "tools"
    const val ROUTE_SETTINGS = "settings"

    const val MAX_SHORT_TERM_MESSAGES = 14
    const val MAX_MEMORY_CONTEXT_ITEMS = 12
}
