package xyz.mulegraph.shield.core

/** Everything the detector reasons about is built from messages on this phone. Nothing here is a bank's official record. */

enum class Dir { CREDIT, DEBIT }

/** BANK_SMS: from a bank sender ID. UNVERIFIED_SMS: transaction-looking text from a personal number (possibly a fake alert). */
enum class Source { BANK_SMS, UNVERIFIED_SMS }

enum class Channel { UPI, IMPS, NEFT, RTGS, ATM, CARD, OTHER }

enum class PartyKind { VPA, NAME, PHONE, UNKNOWN }

/** A counterparty as it appears in a message: a UPI ID, a name, or a phone number. [phone] is set when the UPI ID contains one. */
data class Party(val id: String, val label: String, val kind: PartyKind, val phone: String? = null)

data class Txn(
    val id: String,
    val t: Long,
    val dir: Dir,
    val amount: Double,
    val accountLast4: String?,
    val party: Party?,
    val channel: Channel,
    val balance: Double?,
    val place: String?,
    val ref: String?,
    val sender: String,
    val source: Source,
    val msgId: String,
    /** Injected by the in-app demo rather than received as a real SMS. */
    val demo: Boolean = false,
)

enum class MsgKind { TRANSACTION, SECURITY, REFUND_REQUEST, RECRUITMENT, PHISHING, OTHER }

data class Msg(
    val id: String,
    val t: Long,
    val sender: String,
    val body: String,
    val fromBank: Boolean,
    val kinds: Set<MsgKind>,
    val demo: Boolean,
    /** UPI IDs and masked account numbers written in the text, e.g. "send it back to refund.help@ybl". */
    val mentions: List<String>,
)

enum class SecKind { NEW_DEVICE_LOGIN, CREDENTIAL_CHANGE, BENEFICIARY_ADDED, CONTACT_DETAILS_CHANGED }

data class SecEvent(val id: String, val t: Long, val kind: SecKind, val text: String, val msgId: String)

data class LocSample(val t: Long, val lat: Double, val lon: Double, val demo: Boolean = false)

data class BankAccount(val bank: String, val last4: String)

data class Profile(
    val name: String = "",
    val email: String = "",
    /** Device token from the Shield Worker once the email address is verified. Empty: email alerts are off. */
    val emailToken: String = "",
    val accounts: List<BankAccount> = emptyList(),
    val upiIds: List<String> = emptyList(),
    /** Counterparties the user marked "I know this person": never treated as unfamiliar again. */
    val trusted: Set<String> = emptySet(),
    /** Numbers treated as bank sender IDs. The Android emulator can only send SMS from numbers, so the demo bank uses 56161. */
    val bankSenders: List<String> = listOf("56161"),
    val emailHigh: Boolean = true,
    val emailMedium: Boolean = false,
    val useContacts: Boolean = true,
    val useLocation: Boolean = true,
    val onboarded: Boolean = false,
)

enum class Severity { LOW, MEDIUM, HIGH }

/** How sure the evidence is: OBSERVED in bank SMS, INFERRED from a pattern, UNVERIFIED (not from a bank sender), REPORTED by the user. */
enum class Strength { OBSERVED, INFERRED, UNVERIFIED, REPORTED }

enum class IndKind { RECEIVE_FORWARD, FAN_IN, RETURN_REQUEST, FAKE_CREDIT_SMS, RECRUITMENT, PHISHING, ACCOUNT_ACCESS, IMPOSSIBLE_TRAVEL, SPIKE, STOPPED_CONTACT }

data class Indicator(
    /** Stable across recomputation (kind + the evidence it is anchored on), so alerts are sent once and user decisions stick. */
    val id: String,
    val kind: IndKind,
    val severity: Severity,
    val strength: Strength,
    val t: Long,
    val title: String,
    val summary: String,
    val evidence: List<String>,
    val why: String,
    val steps: List<String>,
    val parties: List<String> = emptyList(),
    val txnIds: List<String> = emptyList(),
    val msgIds: List<String> = emptyList(),
    val amount: Double? = null,
)

enum class Level { LOW, REVIEW, HIGH }

data class Exposure(val level: Level, val score: Int, val open: List<Indicator>, val resolved: List<Indicator>)
