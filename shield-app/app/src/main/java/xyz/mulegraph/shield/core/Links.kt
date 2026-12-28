package xyz.mulegraph.shield.core

/** Who an alert involves, as contacts the user can act on: people who paid you, people you paid or were asked to pay, people who messaged you. */
object Links {
    enum class Role(val label: String) {
        YOU_PAID("you paid them"),
        ASKED_TO_PAY("a message asked you to pay them"),
        PAID_YOU("they paid you"),
        MESSAGED("they messaged you"),
    }

    /** Contact id for an SMS sender. Phone numbers become "ph:<last 10 digits>", the same id as a number written inside a message. */
    fun senderId(sender: String): String {
        val d = sender.filter { it.isDigit() }
        return if (d.length >= 10) "ph:" + d.takeLast(10) else "sms:" + sender.trim().uppercase()
    }

    fun label(id: String, txns: List<Txn>): String = when {
        id.startsWith("ph:") -> "mobile number ending ${id.takeLast(4)}"
        id.startsWith("acc:") -> "account ending ${id.removePrefix("acc:")}"
        id.startsWith("sms:") -> id.removePrefix("sms:")
        id.startsWith("atm:") -> "Cash at an ATM" + id.removePrefix("atm:").takeIf { it.isNotBlank() }?.let { " in $it" }.orEmpty()
        else -> txns.firstOrNull { it.party?.id == id }?.party?.label ?: id.substringAfter(':')
    }

    /** Alerts about account access: securing the account (simulator action B) is what addresses them. */
    fun needsSecure(ind: Indicator) = ind.kind == IndKind.ACCOUNT_ACCESS || ind.kind == IndKind.IMPOSSIBLE_TRAVEL

    /**
     * The contacts that keep this alert's pattern possible, and what each did. Bank sender IDs and the user's own UPI IDs ([own], as
     * "vpa:x") are never contacts. Transactions only count when they come from a bank sender: a fake credit SMS names no real payer.
     */
    fun contacts(ind: Indicator, txns: List<Txn>, msgs: List<Msg>, own: Set<String> = emptySet()): Map<String, Set<Role>> {
        val out = linkedMapOf<String, MutableSet<Role>>()
        fun add(id: String, r: Role) { if (id !in own) out.getOrPut(id) { mutableSetOf() } += r }
        val ts = txns.filter { it.id in ind.txnIds && it.source == Source.BANK_SMS }
        ts.forEach { t -> t.party?.let { add(it.id, if (t.dir == Dir.CREDIT) Role.PAID_YOU else Role.YOU_PAID) } }
        val fromTxns = ts.mapNotNull { it.party?.id }.toSet()
        ind.parties.filter { it !in fromTxns }.forEach { add(it, Role.ASKED_TO_PAY) }
        msgs.filter { it.id in ind.msgIds && !it.fromBank }.forEach { add(senderId(it.sender), Role.MESSAGED) }
        return out
    }

    fun ownIds(p: Profile): Set<String> = p.upiIds.map { "vpa:" + it.trim().lowercase() }.toSet()
}
