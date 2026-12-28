package xyz.mulegraph.shield.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.mulegraph.shield.core.Decision
import xyz.mulegraph.shield.core.DisputeReason
import xyz.mulegraph.shield.core.KnowReason
import xyz.mulegraph.shield.core.SafeText

/** Free text the user types: refused when it looks like a password, PIN, OTP, CVV or card number (the app never needs one). */
@Composable
private fun SafeNote(note: String, onChange: (String) -> Unit, label: String): Boolean {
    val problem = SafeText.problem(note)
    OutlinedTextField(
        note, { onChange(it.take(300)) }, label = { Text(label) }, isError = problem != null, minLines = 2, modifier = Modifier.fillMaxWidth(),
        supportingText = { Text(problem ?: "Never type a password, PIN, OTP or card number here.") },
    )
    return problem == null
}

@Composable
private fun <T> Choices(options: List<T>, selected: T?, label: (T) -> String, onSelect: (T) -> Unit) {
    Column {
        options.forEach { o ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = o == selected, onClick = { onSelect(o) }, role = Role.RadioButton),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = o == selected, onClick = null)
                Text(label(o), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 10.dp))
            }
        }
    }
}

@Composable
fun NoteDialog(title: String, text: String, label: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var note by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                ok = SafeNote(note, { note = it }, label)
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onConfirm(note) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun DisputeDialog(what: String, onDismiss: () -> Unit, onConfirm: (DisputeReason, String) -> Unit) {
    var reason by remember { mutableStateOf<DisputeReason?>(null) }
    var note by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dispute this transaction") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(what, style = MaterialTheme.typography.titleSmall)
                Muted("Your statement is saved next to the transaction and goes into your case file. The transaction itself stays exactly as your bank reported it. Your bank decides.")
                Choices(DisputeReason.entries, reason, { it.label }) { reason = it }
                ok = SafeNote(note, { note = it }, "What happened (optional)")
            }
        },
        confirmButton = { TextButton(enabled = ok && reason != null, onClick = { onConfirm(reason!!, note) }) { Text("Save dispute") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun KnowDialog(label: String, onDismiss: () -> Unit, onConfirm: (KnowReason, String) -> Unit) {
    var reason by remember { mutableStateOf<KnowReason?>(null) }
    var note by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Do you know $label?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Family, work, gig and shared-phone payments can look like a mule pattern. Only say yes if you know them and expected this money: " +
                        "payments with them won't be flagged again, and your reason goes into your case file.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Muted("A stranger who says they sent money \"by mistake\" is not someone you know.")
                Choices(KnowReason.entries, reason, { it.label }) { reason = it }
                ok = SafeNote(note, { note = it }, "Note (optional)")
            }
        },
        confirmButton = { TextButton(enabled = ok && reason != null, onClick = { onConfirm(reason!!, note) }) { Text("Yes, I know them") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun DecisionDialog(onDismiss: () -> Unit, onConfirm: (Decision, String) -> Unit) {
    var d by remember { mutableStateOf<Decision?>(null) }
    var note by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record the bank's decision") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Muted("Write down what your bank told you. The app records it as reported by you; it can't check it, and your history stays as it is.")
                Choices(Decision.entries, d, { it.label }) { d = it }
                ok = SafeNote(note, { note = it }, "What the bank said (optional)")
            }
        },
        confirmButton = { TextButton(enabled = ok && d != null, onClick = { onConfirm(d!!, note) }) { Text("Record") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
