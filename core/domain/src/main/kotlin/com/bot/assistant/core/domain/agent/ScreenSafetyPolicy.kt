package com.bot.assistant.core.domain.agent

/**
 * Deterministic guard for screen automation. The LLM and on-screen text are both
 * untrusted, so this code (not the prompt) decides what may be touched.
 */
object ScreenSafetyPolicy {
    sealed interface Verdict {
        data object Allow : Verdict
        data class Confirm(val reason: String) : Verdict
        data class Block(val reason: String) : Verdict
    }

    /** Banking, UPI, wallet and trading apps, plus installer and permission dialogs. */
    private val BLOCKED_PACKAGE_PARTS = listOf(
        "bank", "paisa", "phonepe", "paytm", "upiapp", "mobikwik", "freecharge", "wallet",
        "paypal", "lotusintouch", "sbiyono", "axis.mobile", "kotak", "zerodha", "groww",
        "upstox", "angelbroking", "com.dreamplug", "money", "permissioncontroller", "packageinstaller"
    )

    private val BLOCKED_LABELS = listOf(
        "pay", "pay now", "buy", "purchase", "place order", "checkout", "transfer",
        "send money", "upi pin", "factory reset", "erase all", "delete account",
        "भुगतान", "खरीदें", "पैसे भेजें"
    )

    private val CONFIRM_LABELS = listOf(
        "send", "post", "publish", "submit", "share", "delete", "remove", "uninstall",
        "call", "video call", "voice call", "confirm", "allow", "install", "follow", "block",
        "report", "log out", "logout", "sign out", "book", "order", "reset", "clear data",
        "reply", "forward", "accept", "agree", "ok", "yes", "भेजें", "हटाएं", "कॉल"
    )

    private val SECRET_FIELDS = listOf("password", "passcode", "pin", "otp", "cvv", "card number", "पासवर्ड")

    private fun hasWord(label: String, word: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])")
            .containsMatchIn(label.lowercase().replace('_', ' '))

    fun isBlockedPackage(pkg: String): Boolean =
        BLOCKED_PACKAGE_PARTS.any { pkg.lowercase().contains(it) }

    fun checkTap(element: ScreenElement, typedSomething: Boolean): Verdict {
        BLOCKED_LABELS.firstOrNull { hasWord(element.label, it) }?.let {
            return Verdict.Block("Payment / destructive button ('$it') main kabhi tap nahi karta.")
        }
        CONFIRM_LABELS.firstOrNull { hasWord(element.label, it) }?.let {
            return Verdict.Confirm("'${element.label}' button tap karna hai.")
        }
        // An unlabeled icon right after typing is very often the Send button.
        if (typedSomething && element.label.isBlank()) {
            return Verdict.Confirm("Bina naam wala button tap karna hai (Send ho sakta hai).")
        }
        return Verdict.Allow
    }

    fun isSearchField(element: ScreenElement): Boolean =
        listOf("search", "url", "खोजें").any { hasWord(element.label, it) }

    fun checkType(element: ScreenElement): Verdict =
        if (element.password || SECRET_FIELDS.any { hasWord(element.label, it) }) {
            Verdict.Block("Password / PIN / OTP field mein main type nahi karta. Khud bhariye.")
        } else Verdict.Allow
}
