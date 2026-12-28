package xyz.mulegraph.shield.core

/**
 * "Explain in simple words": the request sent to the local Qwen model (through the Shield Worker) and the way its answer is mapped back.
 * Names, UPI IDs and account names are replaced with "Contact A", "Contact B"... before anything leaves the phone, and put back after.
 * The model only rewrites; the rules on the phone decide, and the app keeps showing its own text and steps.
 */
object Plain {
    data class Request(val fields: Map<String, Any>, val names: List<Pair<String, String>>, val hash: String)

    private val VPA = Regex("""(?i)\b[a-z0-9._-]{2,64}@[a-z][a-z0-9]{1,30}\b""")

    /** Builds the anonymised request for one alert. [names] maps each real label to its placeholder. */
    fun request(ind: Indicator, txns: List<Txn>, msgs: List<Msg>, own: Set<String>): Request {
        val texts = listOf(ind.title, ind.summary) + ind.evidence + listOf(ind.why) + ind.steps
        val joined = texts.joinToString("\n")
        val labels = Links.contacts(ind, txns, msgs, own).keys.map { Links.label(it, txns) } + ind.parties.map { Links.label(it, txns) } +
            texts.flatMap { t -> VPA.findAll(t).map { it.value } }
        val hide = labels.filter { it.length >= 3 && !it.startsWith("mobile number ending") && !it.startsWith("account ending") }
            .distinctBy { it.lowercase() }
            .filter { joined.contains(it, ignoreCase = true) }
            .sortedBy { joined.indexOf(it, ignoreCase = true) }
        val names = hide.mapIndexed { i, l -> l to "Contact ${'A' + i}" }
        val longestFirst = names.sortedByDescending { it.first.length }
        fun anon(s: String) = longestFirst.fold(s) { acc, (real, ph) -> acc.replace(real, ph, ignoreCase = true) }
        val fields = linkedMapOf<String, Any>(
            "kind" to ind.kind.name, "severity" to ind.severity.name, "title" to anon(ind.title), "summary" to anon(ind.summary),
            "why" to anon(ind.why), "facts" to ind.evidence.take(8).map(::anon), "steps" to ind.steps.take(6).map(::anon),
        )
        return Request(fields, names, CaseFile.sha256(fields.toString()).take(16))
    }

    /** Puts the real labels back into the model's answer. */
    fun restore(s: String, names: List<Pair<String, String>>): String =
        names.sortedByDescending { it.second.length }.fold(s) { acc, (real, ph) -> acc.replace(ph, real) }
}
