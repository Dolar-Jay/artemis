package dev.artemis.voice

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.provider.Settings

/** Executed from the visible activity: no accessibility, model key or cloud consent required. */
object LocalCommands {
    fun execute(context: Context, goal: String): String? = when (goal.trim().lowercase()) {
        "battery", "battery level", "battery percentage" -> {
            val level = context.getSystemService(BatteryManager::class.java)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            check(level in 0..100) { "Battery percentage is unavailable." }
            "Battery is $level percent."
        }
        "open settings" -> {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opened Settings."
        }
        "stop" -> { AssistantService.instance?.stopTask(); "Stopped." }
        else -> null
    }
}
