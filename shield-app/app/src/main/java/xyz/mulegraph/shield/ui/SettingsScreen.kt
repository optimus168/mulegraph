package xyz.mulegraph.shield.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.mulegraph.shield.BuildConfig
import xyz.mulegraph.shield.core.BankAccount
import xyz.mulegraph.shield.core.Demo
import xyz.mulegraph.shield.core.Fmt
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo
import xyz.mulegraph.shield.device.Perms
import xyz.mulegraph.shield.net.ShieldApi

@Composable
fun SettingsScreen(repo: Repo, s: AppState) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("Settings", "Stored encrypted on this phone, with a key kept in Android Keystore.") }
        item { NameCard(repo, s) }
        item { EmailCard(repo, s) }
        item { SourcesCard(repo, s) }
        item { AccountsCard(repo, s) }
        item { UpiCard(repo, s) }
        if (s.profile.trusted.isNotEmpty()) item { TrustedCard(repo, s) }
        item { DemoCard(repo, s) }
        item { HistoryCard(repo, s) }
        item { AboutCard() }
        item { DeleteCard(repo) }
    }
}

@Composable
private fun NameCard(repo: Repo, s: AppState) {
    var name by rememberSaveable { mutableStateOf(s.profile.name) }
    SectionCard("Your name") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("Shown only in this app") }, singleLine = true, modifier = Modifier.weight(1f))
            if (name.trim() != s.profile.name) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { repo.launch { editProfile { it.copy(name = name.trim()) } } }) { Text("Save") }
            }
        }
    }
}

@Composable
fun EmailCard(repo: Repo, s: AppState) {
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf(s.profile.email) }
    var challenge by rememberSaveable { mutableStateOf<String?>(null) }
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val verified = s.profile.emailToken.isNotBlank()
    SectionCard("Email alerts") {
        if (!ShieldApi.configured) {
            Muted("This build has no alert server configured (shield.properties), so email alerts are off. Phone notifications still work.")
        } else if (verified) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VerifiedUser, null, tint = Emerald)
                Spacer(Modifier.width(10.dp))
                Text(s.profile.email, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Pill("Verified", Emerald)
            }
            SwitchRow("Email me high-risk alerts", s.profile.emailHigh) { v -> repo.launch { editProfile { it.copy(emailHigh = v) } } }
            SwitchRow("Also email \"needs a look\" alerts", s.profile.emailMedium) { v -> repo.launch { editProfile { it.copy(emailMedium = v) } } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { repo.launch { emailTest() }; info = "Test email queued. It should arrive within a minute."; err = null }) { Text("Send test email") }
                TextButton(onClick = {
                    val token = s.profile.emailToken
                    repo.launch { ShieldApi.unregister(token); setEmailVerified(s.profile.email, "") }
                    info = null
                }) { Text("Change email") }
            }
            if (s.emailLog.isNotEmpty()) {
                Muted("Recent emails")
                s.emailLog.takeLast(4).reversed().forEach { l ->
                    Text(
                        "${Fmt.time(l.t)} · ${if (l.ok) "sent" else "failed"} · ${l.detail}",
                        style = MaterialTheme.typography.bodySmall, color = if (l.ok) MaterialTheme.colorScheme.onSurfaceVariant else Crimson,
                    )
                }
            }
        } else {
            Muted("Alerts come from alerts@example.com. A 6-digit code is sent first to prove the address is yours.")
            OutlinedTextField(
                email, { email = it.trim(); challenge = null; err = null }, label = { Text("Your email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth(),
            )
            val ch = challenge
            if (ch == null) {
                Button(enabled = !busy && EMAIL_RE.matches(email), onClick = {
                    scope.launch {
                        busy = true; err = null; info = null
                        try { challenge = ShieldApi.register(email); info = "Code sent to $email. It expires in 15 minutes." }
                        catch (e: Exception) { err = friendly(e) }
                        finally { busy = false }
                    }
                }) { Text("Send code") }
            } else {
                OutlinedTextField(
                    code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("6-digit code from the email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && code.length == 6, onClick = {
                        scope.launch {
                            busy = true; err = null
                            try {
                                val (token, em) = ShieldApi.verify(ch, code)
                                repo.setEmailVerified(em, token)
                                challenge = null; code = ""; info = "Email verified. High-risk alerts will be emailed to you."
                            } catch (e: Exception) { err = friendly(e) }
                            finally { busy = false }
                        }
                    }) { Text("Verify") }
                    TextButton(onClick = { challenge = null; code = ""; info = null }) { Text("Use another email") }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        info?.let { Text(it, color = Emerald, style = MaterialTheme.typography.bodySmall) }
        err?.let { Text(it, color = Crimson, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onChange)
    }
}

@Composable
fun SourcesCard(repo: Repo, s: AppState, title: String? = "What Shield can read") {
    val sms = rememberPerm(Perms.SMS)
    val contacts = rememberPerm(Perms.CONTACTS) { repo.launch { refresh() } }
    val loc = rememberPerm(Perms.LOCATION)
    val notify = rememberPerm(Perms.NOTIFY)
    var importing by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<Int?>(null) }
    SectionCard(title) {
        SourceSetting(
            Icons.Rounded.Sms, "Bank SMS",
            "Reads bank messages as they arrive, plus scam-like texts (refund requests, job offers, links). Other personal messages are skipped and never stored.",
            sms, null,
        ) {
            if (sms.granted) Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(enabled = !importing, onClick = {
                    importing = true
                    repo.launch { try { imported = importInbox(30) } finally { importing = false } }
                }) { Text(if (importing) "Checking…" else "Check last 30 days") }
                Spacer(Modifier.width(10.dp))
                Muted(imported?.let { "$it bank transactions found" } ?: if (s.lastImport > 0) "Last checked ${Fmt.time(s.lastImport)}" else "")
            }
        }
        SourceSetting(
            Icons.Rounded.Contacts, "Contacts",
            "Money from people in your contacts isn't treated as coming from strangers. Matching happens on the phone; contacts are never uploaded.",
            contacts, s.profile.useContacts to { v -> repo.launch { editProfile { it.copy(useContacts = v) } } },
        )
        SourceSetting(
            Icons.Rounded.LocationOn, "Location",
            "When a bank SMS arrives, notes roughly where the phone is, to spot your card being used in another city. Never uploaded.",
            loc, s.profile.useLocation to { v -> repo.launch { editProfile { it.copy(useLocation = v) } } },
        )
        SourceSetting(Icons.Rounded.Notifications, "Notifications", "Alerts on this phone when something needs a look.", notify, null)
    }
}

@Composable
private fun SourceSetting(
    icon: ImageVector, title: String, desc: String, p: PermHandle, toggle: Pair<Boolean, (Boolean) -> Unit>?,
    extra: @Composable () -> Unit = {},
) {
    val ctx = LocalContext.current
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (p.granted && toggle?.first != false) Emerald else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            when {
                !p.granted && p.denied -> TextButton(onClick = { openAppSettings(ctx) }) { Text("Open settings") }
                !p.granted -> FilledTonalButton(onClick = p.request) { Text("Allow") }
                toggle != null -> Switch(toggle.first, toggle.second)
                else -> Pill("On", Emerald)
            }
        }
        Muted(desc)
        extra()
    }
}

@Composable
fun AccountsCard(repo: Repo, s: AppState) {
    var bank by rememberSaveable { mutableStateOf("") }
    var last4 by rememberSaveable { mutableStateOf("") }
    SectionCard("Your bank accounts") {
        Muted("Only the last 4 digits are kept. Bank SMS show only those (XX1234), so that's all Shield needs to tell your accounts from fake alerts. Never type a full account or card number, PIN or password into any app a message sends you to.")
        s.profile.accounts.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AccountBalance, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("${a.bank} · XX${a.last4}", Modifier.weight(1f))
                IconButton(onClick = { repo.launch { editProfile { it.copy(accounts = it.accounts - a) } } }) { Icon(Icons.Rounded.Close, "Remove") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(bank, { bank = it.take(30) }, label = { Text("Bank") }, singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                last4, { last4 = it.filter(Char::isDigit).take(4) }, label = { Text("Last 4") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(110.dp),
            )
        }
        Button(enabled = bank.isNotBlank() && last4.length == 4, onClick = {
            val a = BankAccount(bank.trim(), last4)
            repo.launch { editProfile { if (a in it.accounts) it else it.copy(accounts = it.accounts + a) } }
            bank = ""; last4 = ""
        }) { Text("Add account") }
    }
}

@Composable
fun UpiCard(repo: Repo, s: AppState) {
    var upi by rememberSaveable { mutableStateOf("") }
    val clean = upi.trim().lowercase()
    SectionCard("Your UPI IDs") {
        Muted("Money moving between your own UPI IDs is never flagged.")
        s.profile.upiIds.forEach { u ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(u, Modifier.weight(1f))
                IconButton(onClick = { repo.launch { editProfile { it.copy(upiIds = it.upiIds - u) } } }) { Icon(Icons.Rounded.Close, "Remove") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                upi, { upi = it.take(80) }, label = { Text("name@bank") }, singleLine = true, isError = upi.isNotBlank() && !UPI_RE.matches(clean),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(enabled = UPI_RE.matches(clean), onClick = {
                repo.launch { editProfile { if (clean in it.upiIds) it else it.copy(upiIds = it.upiIds + clean) } }
                upi = ""
            }) { Text("Add") }
        }
    }
}

@Composable
private fun TrustedCard(repo: Repo, s: AppState) {
    SectionCard("People you marked as known") {
        Muted("Payments with these people are not flagged. Remove anyone you're no longer sure about.")
        s.profile.trusted.sorted().forEach { id ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                Text(s.partyLabel(id), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { repo.launch { untrust(id) } }) { Icon(Icons.Rounded.Close, "Remove") }
            }
        }
    }
}

@Composable
private fun DemoCard(repo: Repo, s: AppState) {
    val running by repo.demoRunning.collectAsStateWithLifecycle()
    var senders by rememberSaveable { mutableStateOf(s.profile.bankSenders.joinToString(", ")) }
    SectionCard("Demo") {
        Muted("Plays made-up bank SMS through the same checks as real ones. Everything is labelled as demo and can be cleared. All names, UPI IDs and numbers are invented.")
        Demo.SCENARIOS.forEach { sc ->
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(sc.title, style = MaterialTheme.typography.titleSmall)
                    Muted(sc.story)
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(enabled = running == null, onClick = { repo.launch { playDemo(sc) } }, contentPadding = ButtonDefaults.TextButtonContentPadding) {
                    if (running == sc.id) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.PlayArrow, "Play ${sc.title}")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { repo.launch { useDemoProfile() } }) { Text("Add demo account") }
            TextButton(onClick = { repo.launch { clearDemo() } }) { Text("Clear demo data") }
        }
        Muted("Emulator demo: SMS from these numbers count as your bank (the emulator can't send from names like AX-HDFCBK).")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(senders, { senders = it.take(60) }, label = { Text("Bank sender numbers") }, singleLine = true, modifier = Modifier.weight(1f))
            val list = senders.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            if (list != s.profile.bankSenders) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { repo.launch { editProfile { it.copy(bankSenders = list) } } }) { Text("Save") }
            }
        }
    }
}

@Composable
private fun HistoryCard(repo: Repo, s: AppState) {
    var ask by remember { mutableStateOf(false) }
    SectionCard("Message history") {
        Muted("${s.txns.size} bank transactions and ${s.msgs.size - s.txns.size} other messages are stored in Shield. Clearing them resets the alerts and your recovery records but keeps your accounts and email. Your SMS inbox isn't touched.")
        OutlinedButton(onClick = { ask = true }, enabled = s.msgs.isNotEmpty()) { Text("Clear message history") }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Clear message history?") },
        text = { Text("Shield forgets the bank SMS it has read, the alerts built from them, and your plan, checklist, disputes, review case and saved simulations. Your accounts, UPI IDs, email and the SMS on your phone stay as they are. You can read the inbox again with \"Check last 30 days\".") },
        confirmButton = { TextButton(onClick = { ask = false; repo.launch { clearHistory() } }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AboutCard() {
    SectionCard("About") {
        Bullet("Never asks for passwords, PINs, OTPs or card numbers.", Cyan)
        Bullet("Can't freeze, unfreeze or clear anything at your bank, and doesn't change your transaction history.", Cyan)
        Bullet("Alerts are pattern checks on messages on this phone, not a finding against you.", Cyan)
        Bullet("With email alerts on, only the alert text (title, amounts, masked numbers and steps) is sent to the alert server so it can be emailed to you.", Cyan)
        Muted("MuleHunter Shield ${BuildConfig.VERSION_NAME} · research prototype")
    }
}

@Composable
private fun DeleteCard(repo: Repo) {
    var ask by remember { mutableStateOf(false) }
    SectionCard {
        Button(onClick = { ask = true }, colors = ButtonDefaults.buttonColors(containerColor = Crimson), modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Delete, null)
            Spacer(Modifier.width(8.dp))
            Text("Delete all my data")
        }
        Muted("Removes everything Shield stored on this phone and turns off email alerts.")
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Delete everything?") },
        text = { Text("Your saved accounts, email, alerts and the bank SMS Shield read are removed from this app. Your SMS inbox itself is not touched. This can't be undone.") },
        confirmButton = { TextButton(onClick = { ask = false; repo.launch { wipe() } }) { Text("Delete", color = Crimson) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancel") } },
    )
}
