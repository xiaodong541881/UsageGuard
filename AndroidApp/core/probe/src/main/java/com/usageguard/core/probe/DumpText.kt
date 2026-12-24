package com.usageguard.core.probe

import java.util.Locale

/** Lenient readers for the AppOps dump formats shared by AOSP and vendor builds. */
internal object DumpText {
    const val VENDOR_PREFIX = "vendor:"

    private val PLATFORM_OP = Regex("^[A-Z][A-Z0-9_]*$")
    private val VENDOR_OP = Regex("^([A-Za-z][A-Za-z0-9_]*)\\((\\d+)\\)$")
    private val APP_UID = Regex("^u(\\d+)a(\\d+)$")

    /** Trims the line and rewrites any non-ASCII decimal digits as 0-9. */
    fun normalize(line: String): String {
        val text = line.trim()
        if (text.all { it.code < 128 }) return text
        val out = StringBuilder(text.length)
        for (ch in text) {
            val digit = if (ch in '0'..'9') -1 else Character.digit(ch, 10)
            out.append(if (digit in 0..9) ('0' + digit) else ch)
        }
        return out.toString()
    }

    /** Maps an operation header such as "COARSE_LOCATION (allow):" to its canonical operation name. */
    fun operation(header: String): String? {
        val name = header.trim().removeSuffix(":").substringBefore(" (").trim()
        if (PLATFORM_OP.matches(name)) return "android:" + name.lowercase(Locale.US)
        if (VENDOR_OP.matches(name)) return VENDOR_PREFIX + name
        return null
    }

    /** Normalizes the older foreground-service-with-location state name. */
    fun state(name: String): String = if (name == "fgsvcl") "fgsvc" else name

    /** Reads a numeric uid or a "u0a84" app-id form; anything else, including isolated ids, is -1. */
    fun uid(text: String): Int {
        val token = text.trim().removeSuffix(":").substringBefore(' ').trim()
        token.toIntOrNull()?.let { return it }
        val match = APP_UID.matchEntire(token) ?: return -1
        val user = match.groupValues[1].toIntOrNull() ?: return -1
        val app = match.groupValues[2].toIntOrNull() ?: return -1
        return user * 100_000 + 10_000 + app
    }
}