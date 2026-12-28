package xyz.mulegraph.shield.core

import java.security.MessageDigest

/**
 * Reads Indian bank transaction SMS and flags scam-style messages. Runs entirely on the phone; the raw text never leaves it.
 * Bank formats vary a lot, so every field is optional and the detector only uses what it could read.
 */
object SmsParser {
    data class Parsed(val msg: Msg, val txn: Txn?, val sec: SecEvent?)

    private const val VPA_RE = """[a-z0-9][a-z0-9.\-_]{1,63}@[a-z][a-z0-9]{1,30}"""
    private val AMT = Regex("""(?i)(?:rs\.?|inr|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val BAL = Regex("""(?i)(?:avl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|avail\.?\s*bal(?:ance)?|a/c\s+bal(?:ance)?|\bbal(?:ance)?)\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    private val ACC = Regex("""(?i)\b(?:a/c|acct|account|ac)\.?\s*(?:no\.?|number)?\s*(?:ending(?:\s+with)?)?\s*[:\-]?\s*(?:[x*]+|\.{2,})?\s*([0-9]{3,6})\b""")
    private val VPA = Regex("""(?i)\b($VPA_RE)\b(?![.\-][a-z])""")
    private val FROM_VPA = Regex("""(?i)\b(?:from|by)\s+(?:vpa\s+|upi\s+id\s+)?($VPA_RE)\b""")
    private val TO_VPA = Regex("""(?i)\b(?:to|towards|trf\s+to)\s+(?:vpa\s+|upi\s+id\s+)?($VPA_RE)\b""")
    private const val NAME_TAIL = """(?=\s+(?:on|ref|via|upi|neft|imps|rtgs|avl|info|at|for|a/c|acct|dt|date)\b|\s*[.,;(]|\s*$)"""
    private val FROM_NAME = Regex("""\bfrom\s+([A-Z][A-Za-z.&' ]{2,40}?)$NAME_TAIL""")
    private val BY_NAME = Regex("""\bby\s+([A-Z][A-Za-z.&' ]{2,40}?)$NAME_TAIL""")
    private val TO_NAME = Regex("""\bto\s+([A-Z][A-Za-z.&' ]{2,40}?)$NAME_TAIL""")
    private val AT_MERCHANT = Regex("""\bat\s+([A-Z][A-Za-z0-9.&' ]{2,40}?)$NAME_TAIL""")
    private val UPI_INFO = Regex("""(?i)\bUPI/(?:P2[AM]/|CR/|DR/)?\d{6,}/([A-Za-z][A-Za-z .]{1,40}?)(?=/|\s|$)""")
    private val REF = Regex("""(?i)\b(?:upi\s*ref(?:\.|erence)?(?:\s*no\.?)?|ref(?:erence)?(?:\s*no\.?)?|utr(?:\s*no\.?)?|rrn|txn\s*id)\s*[:.#\-]?\s*([a-z0-9]{6,22})\b""")
    private val CREDIT = Regex("""(?i)\b(credited|received|deposited|added\s+to)\b""")
    private val DEBIT = Regex("""(?i)\b(debited|withdrawn|withdrawal|wdl|spent|paid|sent|transferred|purchase)\b""")
    private val PHONE = Regex("""(?<!\d)(?:\+?91[\s-]?)?([6-9]\d{9})(?!\d)""")
    private val LONG_ACC = Regex("""(?<!\d)(\d{9,18})(?!\d)""")
    private val NOT_NAMES = setOf(
        "UPI", "NEFT", "IMPS", "RTGS", "ATM", "POS", "SELF", "CASH", "YOUR", "YOU", "BANK", "CARD", "VPA", "MOBILE",
        "NET BANKING", "CUSTOMER", "DEAR CUSTOMER", "UPI ID", "DEBIT CARD", "CREDIT CARD", "ACCOUNT",
    )

    private val ATM = Regex("""(?i)\batm\b|\bwdl\b|cash\s+withdrawal""")
    private val CARD = Regex("""(?i)\b(?:debit|credit)\s+card\b|\bcard\s+(?:no\.?\s*)?(?:[x*]+)?\d{4}\b|\bpos\b|\bspent\b""")

    private val SEC_LOGIN = Regex("""(?i)\bnew\s+device\b|\b(?:logged\s+in|login|log-in|signed\s+in|sign-in)\b.{0,60}\b(?:successful|new|device|from|browser)\b""")
    private val SEC_CRED = Regex("""(?i)\b(?:password|mpin|m-pin|upi\s*pin|tpin|login\s*pin|ipin)\b.{0,40}\b(?:changed|reset|set|updated|generated|created)\b""")
    private val SEC_BENE = Regex("""(?i)\b(?:beneficiary|payee)\b.{0,40}\b(?:added|registered|activated)\b""")
    private val SEC_CONTACT = Regex("""(?i)\b(?:mobile\s+(?:no|number)|registered\s+mobile|email\s*id)\b.{0,40}\b(?:changed|updated)\b""")
    private val OTP = Regex("""(?i)\botp\b|one\s+time\s+password""")

    private val REFUND = Regex("""(?i)\bby\s+mistake\b|\bmistakenly\b|\bwrongly\b|\baccidentally\b|\bgalti\s+se\b|\bwrong\s+(?:number|account|transfer|upi)\b|\b(?:please|pls|plz|kindly)\b.{0,40}\b(?:return|refund|send\s+(?:it\s+)?back|reverse|transfer\s+back)\b""")
    private val RECRUIT = Regex("""(?i)\bpart[\s-]?time\b|\bwork\s+from\s+home\b|\bwfh\b|\bdaily\s+(?:income|earning|payout)\b|\bearn\s+(?:rs\.?|₹|inr)?\s*[0-9][0-9,]*|\bcommission\b|\btask\s+(?:based|job)\b|\brent\s+(?:your|ur)\s+(?:bank\s+)?(?:account|a/c)\b|\b(?:account|a/c)\s+on\s+rent\b|\buse\s+your\s+(?:bank\s+)?account\b|\breceive\s+and\s+(?:send|forward|transfer)\b|\bpayment\s+(?:agent|processing)\b|\bforward\s+(?:the\s+)?(?:money|payment|funds|amount)\b""")
    private val PHISH = Regex("""(?i)\b(?:kyc|pan|aadhaar|aadhar)\b.{0,40}\b(?:update|expir\w*|block\w*|suspend\w*|verify)\b|\b(?:account|a/c|card|upi|sim)\b.{0,30}\b(?:blocked|suspended|deactivated|frozen)\b|\bshare\s+(?:the\s+|your\s+)?otp\b|\bdigital\s+arrest\b|\b(?:cbi|customs|narcotics)\b""")
    private val LINK = Regex("""(?i)https?://|\bbit\.ly\b|\btinyurl\b""")
    private val LINK_BAIT = Regex("""(?i)\b(?:bank|kyc|account|a/c|upi|reward|prize|refund|cashback|lottery|electricity|bill|pan|aadhaar)\b""")

    private val BANK_ID = Regex("""^[A-Za-z]{2}-[A-Za-z0-9]{3,9}(?:-[A-Za-z])?$""")
    private val BANK_SHORT = Regex("""^[A-Za-z][A-Za-z0-9]{4,8}$""")

    fun isBankSender(sender: String, profile: Profile): Boolean {
        val s = sender.trim()
        if (profile.bankSenders.any { it.isNotBlank() && s.trimStart('+') == it.trim().trimStart('+') }) return true
        return BANK_ID.matches(s) || (BANK_SHORT.matches(s) && s.any { it.isLetter() })
    }

    fun id(vararg parts: Any): String {
        val d = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0001").toByteArray())
        return d.take(8).joinToString("") { "%02x".format(it) }
    }

    private fun num(s: String) = s.replace(",", "").toDoubleOrNull()

    private fun phoneOf(vpa: String): String? = PHONE.find(vpa.substringBefore('@'))?.groupValues?.get(1)

    fun vpaParty(v: String): Party {
        val l = v.lowercase()
        return Party("vpa:$l", l, PartyKind.VPA, phoneOf(l))
    }

    private fun nameParty(n: String): Party? {
        val clean = n.split(Regex("(?i)\\b(?:from|by|to)\\b")).last().trim().replace(Regex("\\s+"), " ").trimEnd('.')
        if (clean.length < 3 || clean.uppercase() in NOT_NAMES || clean.uppercase().contains("BANK")) return null
        return Party("name:" + clean.uppercase(), clean.uppercase(), PartyKind.NAME)
    }

    /** UPI IDs, phone numbers and long account numbers written in a message ("send it back to refund.help@ybl"). */
    fun mentions(body: String): List<String> {
        val out = linkedSetOf<String>()
        VPA.findAll(body).forEach { out += "vpa:" + it.groupValues[1].lowercase() }
        val noVpa = VPA.replace(body, " ")
        PHONE.findAll(noVpa).forEach { out += "ph:" + it.groupValues[1] }
        LONG_ACC.findAll(PHONE.replace(noVpa, " ")).forEach { out += "acc:" + it.groupValues[1].takeLast(4) }
        return out.toList()
    }

    fun parse(sender: String, body: String, t: Long, profile: Profile, demo: Boolean = false): Parsed {
        val text = body.replace(Regex("\\s+"), " ").trim()
        val fromBank = isBankSender(sender, profile)
        val msgId = id(sender, t, text)
        val kinds = linkedSetOf<MsgKind>()

        // ---- transaction alert? -------------------------------------------------------------------------------------
        val balMatch = BAL.find(text)
        val amtMatch = AMT.findAll(text).firstOrNull { m -> balMatch == null || m.range.first !in balMatch.range }
        val c = CREDIT.find(text)
        val d = DEBIT.find(text)
        val dir = when {
            c == null && d == null -> null
            c == null -> Dir.DEBIT
            d == null -> Dir.CREDIT
            c.range.first < d.range.first -> Dir.CREDIT
            else -> Dir.DEBIT
        }
        val acc = ACC.find(text)?.groupValues?.get(1)?.takeLast(4)
        val vpas = VPA.findAll(text).map { it.groupValues[1].lowercase() }.toList()
        val ref = REF.find(text)?.groupValues?.get(1)
        val looksLikeAlert = amtMatch != null && dir != null &&
            (acc != null || balMatch != null || ref != null || (vpas.isNotEmpty() && Regex("(?i)credited|debited").containsMatchIn(text)))
        var txn: Txn? = null
        if (looksLikeAlert && !OTP.containsMatchIn(text)) {
            val amount = num(amtMatch!!.groupValues[1]) ?: 0.0
            val channel = when {
                ATM.containsMatchIn(text) -> Channel.ATM
                CARD.containsMatchIn(text) -> Channel.CARD
                vpas.isNotEmpty() || Regex("(?i)\\bupi\\b").containsMatchIn(text) -> Channel.UPI
                Regex("(?i)\\bimps\\b").containsMatchIn(text) -> Channel.IMPS
                Regex("(?i)\\bneft\\b").containsMatchIn(text) -> Channel.NEFT
                Regex("(?i)\\brtgs\\b").containsMatchIn(text) -> Channel.RTGS
                else -> Channel.OTHER
            }
            val own = profile.upiIds.map { it.lowercase() }.toSet()
            val party: Party? = if (dir == Dir.CREDIT) {
                FROM_VPA.find(text)?.let { vpaParty(it.groupValues[1]) }
                    ?: UPI_INFO.find(text)?.let { nameParty(it.groupValues[1]) }
                    ?: FROM_NAME.find(text)?.let { nameParty(it.groupValues[1]) }
                    ?: BY_NAME.findAll(text).firstNotNullOfOrNull { nameParty(it.groupValues[1]) }
                    ?: vpas.firstOrNull { it !in own }?.let { vpaParty(it) }
            } else when (channel) {
                Channel.ATM -> null
                Channel.CARD -> AT_MERCHANT.find(text)?.let { nameParty(it.groupValues[1]) }
                else -> TO_VPA.find(text)?.let { vpaParty(it.groupValues[1]) }
                    ?: UPI_INFO.find(text)?.let { nameParty(it.groupValues[1]) }
                    ?: TO_NAME.find(text)?.let { nameParty(it.groupValues[1]) }
                    ?: vpas.firstOrNull { it !in own }?.let { vpaParty(it) }
            }
            val place = if (channel == Channel.ATM || channel == Channel.CARD) Geo.find(text)?.name else null
            txn = Txn(
                id = "t" + msgId, t = t, dir = dir!!, amount = amount, accountLast4 = acc, party = party, channel = channel,
                balance = balMatch?.groupValues?.get(1)?.let(::num), place = place, ref = ref, sender = sender,
                source = if (fromBank) Source.BANK_SMS else Source.UNVERIFIED_SMS, msgId = msgId, demo = demo,
            )
            kinds += MsgKind.TRANSACTION
        }

        // ---- bank security notices ----------------------------------------------------------------------------------
        var sec: SecEvent? = null
        if (fromBank && txn == null && !OTP.containsMatchIn(text)) {
            val k = when {
                SEC_CRED.containsMatchIn(text) -> SecKind.CREDENTIAL_CHANGE
                SEC_BENE.containsMatchIn(text) -> SecKind.BENEFICIARY_ADDED
                SEC_CONTACT.containsMatchIn(text) -> SecKind.CONTACT_DETAILS_CHANGED
                SEC_LOGIN.containsMatchIn(text) -> SecKind.NEW_DEVICE_LOGIN
                else -> null
            }
            if (k != null) {
                sec = SecEvent("s$msgId", t, k, text, msgId)
                kinds += MsgKind.SECURITY
            }
        }

        // ---- scam-style messages from people (never from bank sender IDs) -----------------------------------------
        if (!fromBank) {
            if (REFUND.containsMatchIn(text)) kinds += MsgKind.REFUND_REQUEST
            if (RECRUIT.containsMatchIn(text)) kinds += MsgKind.RECRUITMENT
            if (PHISH.containsMatchIn(text) || (LINK.containsMatchIn(text) && LINK_BAIT.containsMatchIn(text))) kinds += MsgKind.PHISHING
        }
        if (kinds.isEmpty()) kinds += MsgKind.OTHER
        val msg = Msg(msgId, t, sender, text, fromBank, kinds, demo, mentions(text))
        return Parsed(msg, txn, sec)
    }
}
