package xyz.mulegraph.shield.core

/**
 * "My connections": everyone around this account that the phone's messages show, centred on you.
 * Direct: money moved between you (from bank SMS). Linked: named in a message to you, or sent you one, with no money moved.
 */
object Connections {
    enum class Kind(val label: String) {
        MONEY("Money moved between you"),
        MENTIONED("Named in a message to you"),
        MESSAGED("Sent you a message"),
    }

    data class Node(
        val id: String, val label: String, val kind: Kind,
        val inAmount: Double, val outAmount: Double, val inCount: Int, val outCount: Int,
        val first: Long, val last: Long,
        /** Most serious open alert involving them; null when nothing is flagged. */
        val severity: Severity?,
        /** OBSERVED when the link comes from bank SMS, INFERRED when only from the wording of a message. */
        val strength: Strength,
        val alerts: List<String>, val txnIds: List<String>,
        /** The user said they know them ("I know them"). */
        val known: Boolean,
        /** On the user's stop list (plan). */
        val stopped: Boolean,
    ) {
        val direct get() = kind == Kind.MONEY
    }

    fun build(open: List<Indicator>, txns: List<Txn>, msgs: List<Msg>, profile: Profile, stopped: Set<String>): List<Node> {
        val own = Links.ownIds(profile)
        val sev = mutableMapOf<String, Severity>()
        val alerts = mutableMapOf<String, MutableList<String>>()
        fun flag(id: String, ind: Indicator) {
            sev[id] = maxOf(sev[id] ?: ind.severity, ind.severity)
            alerts.getOrPut(id) { mutableListOf() } += ind.id
        }
        for (ind in open) {
            Links.contacts(ind, txns, msgs, own).keys.forEach { flag(it, ind) }
            txns.filter { it.id in ind.txnIds && it.channel == Channel.ATM && it.source == Source.BANK_SMS }.forEach { flag(atmId(it), ind) }
        }
        val nodes = linkedMapOf<String, Node>()
        val bank = txns.filter { it.source == Source.BANK_SMS }
        bank.groupBy { if (it.channel == Channel.ATM) atmId(it) else it.party?.id }.forEach { (id, ts) ->
            if (id == null || id in own) return@forEach
            val inn = ts.filter { it.dir == Dir.CREDIT }
            val out = ts.filter { it.dir == Dir.DEBIT }
            nodes[id] = Node(
                id, Links.label(id, txns), Kind.MONEY, inn.sumOf { it.amount }, out.sumOf { it.amount }, inn.size, out.size,
                ts.minOf { it.t }, ts.maxOf { it.t }, sev[id], Strength.OBSERVED, alerts[id].orEmpty().distinct(), ts.map { it.id },
                id in profile.trusted, id in stopped,
            )
        }
        for (m in msgs.filter { !it.fromBank }.sortedBy { it.t }) {
            val linked = m.mentions.map { it to Kind.MENTIONED } + (Links.senderId(m.sender) to Kind.MESSAGED)
            for ((id, kind) in linked) {
                if (id in own) continue
                val n = nodes[id]
                nodes[id] = if (n == null) Node(
                    id, Links.label(id, txns), kind, 0.0, 0.0, 0, 0, m.t, m.t, sev[id], Strength.INFERRED, alerts[id].orEmpty().distinct(), emptyList(),
                    id in profile.trusted, id in stopped,
                ) else n.copy(first = minOf(n.first, m.t), last = maxOf(n.last, m.t))
            }
        }
        return nodes.values.sortedWith(
            compareByDescending<Node> { it.severity?.ordinal ?: -1 }.thenByDescending { it.inAmount + it.outAmount }.thenByDescending { it.last },
        )
    }

    fun atmId(t: Txn) = "atm:" + (t.place ?: "")
}
