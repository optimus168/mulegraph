package xyz.mulegraph.shield.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mulegraph.shield.data.AppState
import xyz.mulegraph.shield.data.Repo

@Composable
fun Onboarding(repo: Repo, s: AppState) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val last = 3
    Scaffold { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Dots(step, last + 1)
                when (step) {
                    0 -> Welcome()
                    1 -> { StepTitle("What Shield can read", "Each one is optional and can be changed later in Settings."); SourcesCard(repo, s, title = null) }
                    2 -> { StepTitle("Your accounts", "So Shield can tell your own accounts and UPI IDs apart from strangers and fake alerts."); AccountsCard(repo, s); UpiCard(repo, s) }
                    else -> { StepTitle("Email alerts (optional)", "High-risk alerts can also be emailed to you, from alerts@example.com."); EmailCard(repo, s) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (step == 0) TextButton(onClick = { repo.launch { useDemoProfile(); finishOnboarding(import = false) } }) { Text("Explore with demo data") }
                else TextButton(onClick = { step-- }) { Text("Back") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { if (step < last) step++ else repo.launch { finishOnboarding(import = true) } }) {
                    Text(when { step == 0 -> "Get started"; step < last -> "Next"; else -> "Finish" })
                }
            }
        }
    }
}

@Composable
private fun Dots(step: Int, n: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(n) { i ->
            Box(Modifier.height(4.dp).width(if (i == step) 28.dp else 14.dp).clip(RoundedCornerShape(2.dp))
                .background(if (i <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

@Composable
private fun StepTitle(title: String, sub: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Muted(sub)
    }
}

@Composable
private fun Welcome() {
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)).background(Cyan.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Shield, null, tint = Cyan, modifier = Modifier.size(40.dp))
    }
    Text("MuleHunter Shield", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Text(
        "Scammers move stolen money through ordinary people's bank accounts: a \"wrong transfer\" you're asked to send back, or a part-time job that pays you to forward payments. " +
            "If that money passes through your account, the account can be frozen.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Text("Shield checks the bank SMS on this phone and warns you early, with clear steps.", style = MaterialTheme.typography.bodyLarge)
    SectionCard("It will") {
        Bullet("Check each new bank SMS as it arrives", Emerald)
        Bullet("Treat money from your contacts as known, matched on the phone", Emerald)
        Bullet("Email you high-risk alerts, if you turn that on", Emerald)
    }
    SectionCard("It will never") {
        Bullet("Ask for passwords, PINs, OTPs or card numbers", Crimson)
        Bullet("Freeze, unfreeze or clear anything at your bank", Crimson)
        Bullet("Upload your SMS. Data stays encrypted on this phone; with email alerts on, only the alert text is sent so it can be emailed to you", Crimson)
    }
    Muted("Alerts are pattern checks, not a judgement about you. Research prototype.")
}
