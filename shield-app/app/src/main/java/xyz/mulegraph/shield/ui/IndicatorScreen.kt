package xyz.mulegraph.shield.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.mulegraph.shield.core.Dir
import xyz.mulegraph.shield.core.Fmt
import xyz.mulegraph.shield.core.IndKind
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.Links
import xyz.mulegraph.shield.core.Source
import xyz.mulegraph.shield.core.Txn
import xyz.mulegraph.shield.core.WhatIf
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo
import xyz.mulegraph.shield.net.ShieldApi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndicatorScreen(repo: Repo, s: AppState, id: String, onBack: () -> Unit, simulate: (WhatIf) -> Unit) {
    val ind = s.indicators.firstOrNull { it.id == id }
    var confirmTrust by remember { mutableStateOf<Pair<String, String>?>(null) }
    var dispute by remember { mutableStateOf<Txn?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) { toast?.let { snackbar.showSnackbar(it); toast = null } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ind?.let { kindLabel(it.kind) } ?: "Alert") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        if (ind == null) {
            Column(Modifier.padding(pad).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("This alert is no longer active", style = MaterialTheme.typography.titleMedium)
                Muted("You marked the people involved as known or confirmed the activity was yours, or its messages were removed (for example, demo data was cleared).")
                Button(onClick = onBack) { Text("Back") }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Top(s, ind) }
                item {
                    SectionCard("What the app saw") {
                        ind.evidence.forEach { Bullet(it, sevColor(ind.severity)) }
                        Muted(strengthNote(ind.strength))
                    }
                }
                item { Simple(repo, s, ind) }
                if (s.txns.any { it.id in ind.txnIds && it.source == Source.BANK_SMS }) item { MoneyPath(s, ind, onDispute = { dispute = it }, onWithdraw = { repo.launch { withdrawDispute(it) } }) }
                item { SectionCard("Why this matters") { Text(ind.why, style = MaterialTheme.typography.bodyMedium) } }
                item { SectionCard("What to do now") { ind.steps.forEachIndexed { i, st -> Numbered(i + 1, st) } } }
                if (ind.id !in s.dismissed) item { TryIt(s, ind, simulate) }
                item {
                    Answer(repo, s, ind, onBack, onTrust = { confirmTrust = it }, toast = { toast = it })
                }
                item { Help(ind) }
            }
        }
    }
    confirmTrust?.let { (pid, label) ->
        KnowDialog(label, onDismiss = { confirmTrust = null }) { r, note -> repo.launch { trustWith(pid, r, note) }; confirmTrust = null }
    }
    dispute?.let { t ->
        DisputeDialog("${Fmt.time(t.t)} · ${txnTitle(t, s.txns)}", onDismiss = { dispute = null }) { r, note -> repo.launch { addDispute(t.id, r, note) }; dispute = null }
    }
}

/** "In simple words": the local Qwen model rewrites this alert for a 12-year-old. Optional; the alert itself is the source of truth. */
@Composable
private fun Simple(repo: Repo, s: AppState, ind: Indicator) {
    val scope = rememberCoroutineScope()
    var busy by remember(ind.id) { mutableStateOf(false) }
    var err by remember(ind.id) { mutableStateOf<String?>(null) }
    val p = s.plain[ind.id]
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = Violet, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("In simple words", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (p != null) Pill("Checked", Emerald)
        }
        when {
            p != null -> {
                Text(p.summary, style = MaterialTheme.typography.bodyLarge)
                Text("First step: ${p.firstStep}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Muted("Written by a local AI model (${p.model.substringBefore(':')}) from this alert only, with names replaced, then checked: no new numbers or links, no requests for codes, no claims about what your bank is doing. If anything differs, trust the alert.")
            }
            busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Muted("Asking the local model. This can take up to a minute.")
            }
            else -> {
                Muted("A short, plain explanation from the MuleHunter local AI model. Names are replaced before the alert leaves the phone, and the answer is checked before you see it.")
                err?.let { Text(it, color = Amber, style = MaterialTheme.typography.bodyMedium) }
                OutlinedButton(onClick = {
                    busy = true; err = null
                    scope.launch {
                        runCatching { repo.explain(ind) }.onFailure { e ->
                            err = when ((e as? ShieldApi.ApiError)?.code) {
                                422 -> "The model's answer didn't pass the safety check, so it isn't shown. The alert above has everything you need."
                                503, 502, 504 -> "The local model isn't running right now. The alert above has everything you need."
                                else -> friendly(e)
                            }
                        }
                        busy = false
                    }
                }) { Text("Explain in simple words") }
            }
        }
    }
}

/** The bank transactions behind the alert, in time order, each with the user's dispute (their statement) if any. */
@Composable
private fun MoneyPath(s: AppState, ind: Indicator, onDispute: (Txn) -> Unit, onWithdraw: (String) -> Unit) {
    val ts = s.txns.filter { it.id in ind.txnIds && it.source == Source.BANK_SMS }.sortedBy { it.t }
    SectionCard("The money path") {
        ts.forEachIndexed { i, t ->
            if (i > 0) HorizontalDivider()
            val d = s.disputes.lastOrNull { it.txnId == t.id && it.active }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Letter(if (t.dir == Dir.CREDIT) "In" else "Out", if (t.dir == Dir.CREDIT) Cyan else Crimson)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(txnTitle(t, s.txns), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Muted(Fmt.time(t.t) + (if (i > 0) " · ${Fmt.gap(t.t - ts[i - 1].t)} later" else "") + (d?.let { " · you disputed it" } ?: ""))
                }
                if (d == null) TextButton(onClick = { onDispute(t) }) { Text("Dispute") } else TextButton(onClick = { onWithdraw(d.id) }) { Text("Withdraw") }
            }
        }
        Muted("A dispute is your statement to the bank, saved next to the transaction. The transaction stays exactly as your bank reported it.")
    }
}

/** Opens the escape simulator with this alert's own actions selected (on top of any saved plan). */
@Composable
private fun TryIt(s: AppState, ind: Indicator, simulate: (WhatIf) -> Unit) {
    val contacts = Links.contacts(ind, s.txns, s.msgs, Links.ownIds(s.profile)).keys
    val w = WhatIf(stop = contacts, secure = Links.needsSecure(ind))
    if (w.isEmpty) return
    SectionCard {
        Text("What could you do?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Muted("Try safe steps in the escape simulator and compare them with today, before you do anything.")
        Button(onClick = { simulate((s.plan?.what ?: WhatIf()) + w) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.AutoMirrored.Rounded.AltRoute, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Try what you could do")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Top(s: AppState, ind: Indicator) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(sevLabel(ind.severity), sevColor(ind.severity))
            Pill(strengthLabel(ind.strength), Cyan)
            if (s.isDemo(ind)) Pill("Demo data", Violet)
            if (ind.id in s.dismissed) Pill("Handled", Emerald)
        }
        Text(ind.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(ind.summary, style = MaterialTheme.typography.bodyLarge)
        Muted(Fmt.time(ind.t) + (ind.amount?.let { " · " + Fmt.inr(it) + " involved" } ?: ""))
    }
}

@Composable
private fun Answer(repo: Repo, s: AppState, ind: Indicator, onBack: () -> Unit, onTrust: (Pair<String, String>) -> Unit, toast: (String) -> Unit) {
    val dismissed = ind.id in s.dismissed
    SectionCard("Your answer") {
        Muted("This only changes what the app shows you. It doesn't contact your bank.")
        s.trustable(ind).forEach { p ->
            OutlinedButton(onClick = { onTrust(p) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Person, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("I know ${p.second}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (ind.kind == IndKind.ACCOUNT_ACCESS) {
            OutlinedButton(onClick = { repo.launch { confirmSecurity(ind.id.removePrefix("AA:")) }; onBack() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("This was me")
            }
        }
        if (s.profile.emailToken.isNotBlank()) {
            OutlinedButton(
                onClick = { repo.launch { emailIndicator(ind) }; toast("Emailing this alert to ${Fmt.maskEmail(s.profile.email)}") },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Email, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Email me this alert")
            }
        }
        if (dismissed) {
            TextButton(onClick = { repo.launch { reopen(ind.id) } }) { Text("Reopen") }
        } else {
            Button(onClick = { repo.launch { dismiss(ind.id) }; onBack() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("I've dealt with this")
            }
        }
    }
}

@Composable
private fun Help(ind: Indicator) {
    val ctx = LocalContext.current
    SectionCard("Get help") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { dial(ctx, "1930") }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Phone, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Call 1930")
            }
            OutlinedButton(onClick = { openUrl(ctx, "https://cybercrime.gov.in") }, modifier = Modifier.weight(1f)) { Text("Report online") }
        }
        if (ind.kind in setOf(IndKind.RETURN_REQUEST, IndKind.RECRUITMENT, IndKind.PHISHING, IndKind.FAKE_CREDIT_SMS)) {
            OutlinedButton(onClick = { openUrl(ctx, "https://sancharsaathi.gov.in") }, modifier = Modifier.fillMaxWidth()) { Text("Report the sender on Sanchar Saathi (Chakshu)") }
        }
        Muted("Shield can't reverse payments or freeze, unfreeze or clear an account. Only your bank can. Never share an OTP, PIN or password with anyone who calls or messages about this.")
    }
}
