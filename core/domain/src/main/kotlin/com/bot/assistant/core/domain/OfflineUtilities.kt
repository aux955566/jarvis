package com.bot.assistant.core.domain

import kotlin.math.abs
import kotlin.math.floor

/**
 * Pure Kotlin deterministic offline calculator and unit converter.
 * Uses a safe recursive-descent arithmetic parser (zero eval/scripting).
 */
object OfflineUtilities {

    fun evaluateMath(rawExpression: String): String? {
        // Handle percentage pattern: "15% of 2000"
        val pctMatch = Regex("([0-9.]+)\\s*%\\s*(?:of|ka)\\s*([0-9.]+)", RegexOption.IGNORE_CASE)
            .find(rawExpression)
        if (pctMatch != null) {
            val pct = pctMatch.groupValues[1].toDoubleOrNull() ?: return null
            val base = pctMatch.groupValues[2].toDoubleOrNull() ?: return null
            return formatNumber((pct / 100.0) * base)
        }

        val cleaned = rawExpression
            .replace("×", "*")
            .replace("÷", "/")
            .replace("x", "*")
            .replace(",", "")
            .trim()
        if (!Regex("^[0-9.+\\-*/()\\s]+$").matches(cleaned)) return null
        if (!cleaned.any { it.isDigit() }) return null
        if (!cleaned.any { it in charArrayOf('+', '-', '*', '/') }) return null

        return runCatching {
            val parser = ExprParser(cleaned)
            val result = parser.parseExpression()
            parser.skipWhitespace()
            if (parser.pos < cleaned.length || result.isNaN() || result.isInfinite()) {
                null
            } else {
                formatNumber(result)
            }
        }.getOrNull()
    }

    fun convertUnit(raw: String): String? {
        val m = Regex(
            "([\\-0-9.]+)\\s*([a-zA-Z°]+)\\s+(?:to|in|mein)\\s+([a-zA-Z°]+)",
            RegexOption.IGNORE_CASE
        ).find(raw.trim()) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val from = normalizeUnit(m.groupValues[2])
        val to = normalizeUnit(m.groupValues[3])

        val converted = when (from to to) {
            "km" to "mi" -> value * 0.621371
            "mi" to "km" -> value / 0.621371
            "m" to "ft" -> value * 3.28084
            "ft" to "m" -> value / 3.28084
            "cm" to "in" -> value / 2.54
            "in" to "cm" -> value * 2.54
            "kg" to "lb" -> value * 2.20462
            "lb" to "kg" -> value / 2.20462
            "g" to "oz" -> value * 0.035274
            "oz" to "g" -> value / 0.035274
            "c" to "f" -> (value * 9.0 / 5.0) + 32.0
            "f" to "c" -> (value - 32.0) * 5.0 / 9.0
            "l" to "ml" -> value * 1000.0
            "ml" to "l" -> value / 1000.0
            "h" to "min" -> value * 60.0
            "min" to "h" -> value / 60.0
            "min" to "s" -> value * 60.0
            "s" to "min" -> value / 60.0
            else -> return null
        }
        return "${formatNumber(value)} $from = ${formatNumber(converted)} $to"
    }

    private fun normalizeUnit(u: String): String = when (u.lowercase().trim('°')) {
        "km", "kilometer", "kilometers", "kms" -> "km"
        "mi", "mile", "miles" -> "mi"
        "m", "meter", "meters" -> "m"
        "ft", "foot", "feet" -> "ft"
        "cm", "centimeter", "centimeters" -> "cm"
        "in", "inch", "inches" -> "in"
        "kg", "kgs", "kilogram", "kilograms", "kilo" -> "kg"
        "lb", "lbs", "pound", "pounds" -> "lb"
        "g", "gram", "grams" -> "g"
        "oz", "ounce", "ounces" -> "oz"
        "c", "celsius" -> "c"
        "f", "fahrenheit" -> "f"
        "l", "liter", "litre", "liters", "litres" -> "l"
        "ml", "milliliter", "milliliters" -> "ml"
        "h", "hr", "hrs", "hour", "hours" -> "h"
        "min", "mins", "minute", "minutes" -> "min"
        "s", "sec", "secs", "second", "seconds" -> "s"
        else -> u.lowercase()
    }

    private fun formatNumber(value: Double): String =
        if (abs(value - floor(value)) < 1e-9 && abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            "%.4f".format(value).trimEnd('0').trimEnd('.')
        }

    private class ExprParser(private val s: String) {
        var pos = 0

        fun skipWhitespace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                skipWhitespace()
                x = when {
                    eat('+') -> x + parseTerm()
                    eat('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                skipWhitespace()
                x = when {
                    eat('*') -> x * parseFactor()
                    eat('/') -> x / parseFactor()
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            skipWhitespace()
            if (eat('+')) return parseFactor()
            if (eat('-')) return -parseFactor()
            val start = pos
            val x = if (eat('(')) {
                val inner = parseExpression()
                if (!eat(')')) throw IllegalArgumentException("Unclosed parenthesis")
                inner
            } else {
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                if (pos == start) throw IllegalArgumentException("Expected number")
                s.substring(start, pos).toDouble()
            }
            return x
        }

        private fun eat(ch: Char): Boolean {
            skipWhitespace()
            if (pos < s.length && s[pos] == ch) {
                pos++
                return true
            }
            return false
        }
    }
}
