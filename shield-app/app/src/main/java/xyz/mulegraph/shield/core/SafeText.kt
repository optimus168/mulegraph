package xyz.mulegraph.shield.core

/**
 * Guard for the free-text notes users type (dispute notes, review notes). The app never needs a password, PIN, OTP, CVV or card number,
 * so text that looks like one is refused before it is saved or put in a case file.
 */
object SafeText {
    private val CARD = Regex("""(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)""")
    private val OTP = Regex("""(?i)\b(?:otp|one[- ]time (?:password|code)|verification code)\b.{0,25}?(?<!\d)\d{4,8}(?!\d)|(?<!\d)\d{4,8}(?!\d).{0,25}?\b(?:otp|one[- ]time (?:password|code))\b""")
    private val PIN = Regex("""(?i)\b(?:m?pin|upi pin|atm pin|card pin|passcode)\b\D{0,15}(?<!\d)\d{4,6}(?!\d)""")
    private val CVV = Regex("""(?i)\b(?:cvv|cvc)\b\D{0,10}(?<!\d)\d{3,4}(?!\d)""")
    private val PASSWORD = Regex("""(?i)\b(?:password|passwd|pwd|login password|net ?banking password)\b\s*(?:is|was|:|=|-)\s*\S{4,}""")

    private fun luhn(d: String): Boolean {
        var sum = 0
        for ((i, c) in d.reversed().withIndex()) {
            var n = c - '0'
            if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9 }
            sum += n
        }
        return sum % 10 == 0
    }

    /** A reason to refuse [text], or null when it looks fine. */
    fun problem(text: String): String? = when {
        CARD.findAll(text).any { m -> m.value.filter { it.isDigit() }.let { it.length in 13..19 && luhn(it) } } ->
            "This looks like a full card number. Never type card numbers here; your bank never needs them from this app."
        OTP.containsMatchIn(text) -> "This looks like an OTP. Never share an OTP with anyone, and don't store it here."
        PIN.containsMatchIn(text) -> "This looks like a PIN. Never write down or share a PIN."
        CVV.containsMatchIn(text) -> "This looks like a card CVV. Never share it."
        PASSWORD.containsMatchIn(text) -> "This looks like a password. Never write down or share passwords."
        else -> null
    }
}
