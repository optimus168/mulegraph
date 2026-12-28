package xyz.mulegraph.shield.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import xyz.mulegraph.shield.core.IndKind
import xyz.mulegraph.shield.core.MsgKind
import xyz.mulegraph.shield.core.Strength
import xyz.mulegraph.shield.device.Perms
import xyz.mulegraph.shield.net.ShieldApi
import java.io.IOException

class PermHandle(val granted: Boolean, val denied: Boolean, val request: () -> Unit)

/** Permission state that refreshes when the user comes back from system settings. */
@Composable
fun rememberGranted(ps: Array<String>): Boolean {
    val ctx = LocalContext.current
    var g by remember { mutableStateOf(Perms.any(ctx, ps)) }
    LifecycleResumeEffect(Unit) { g = Perms.any(ctx, ps); onPauseOrDispose { } }
    return g
}

@Composable
fun rememberPerm(ps: Array<String>, onGranted: () -> Unit = {}): PermHandle {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(Perms.any(ctx, ps)) }
    var denied by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { granted = Perms.any(ctx, ps); onPauseOrDispose { } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = Perms.any(ctx, ps)
        denied = !granted
        if (granted) onGranted()
    }
    return PermHandle(granted, denied) { if (ps.isEmpty()) onGranted() else launcher.launch(ps) }
}

fun openAppSettings(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${ctx.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
fun openUrl(ctx: Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
fun dial(ctx: Context, number: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, "tel:$number".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

fun kindLabel(k: IndKind) = when (k) {
    IndKind.RECEIVE_FORWARD -> "Money in, straight out"
    IndKind.FAN_IN -> "Many new senders"
    IndKind.RETURN_REQUEST -> "Asked to send money back"
    IndKind.FAKE_CREDIT_SMS -> "Fake credit SMS"
    IndKind.RECRUITMENT -> "Job offer to move money"
    IndKind.PHISHING -> "Suspicious message"
    IndKind.ACCOUNT_ACCESS -> "Account access"
    IndKind.IMPOSSIBLE_TRAVEL -> "Card used far away"
    IndKind.SPIKE -> "Unusual inflow"
    IndKind.STOPPED_CONTACT -> "Stop-list contact"
}

fun msgLabel(kinds: Set<MsgKind>) = when {
    MsgKind.REFUND_REQUEST in kinds -> "Asks you to send money back"
    MsgKind.RECRUITMENT in kinds -> "Job offer: receive and forward money"
    MsgKind.PHISHING in kinds -> "Suspicious link or request"
    MsgKind.SECURITY in kinds -> "Bank security notice"
    else -> "Message"
}

fun strengthNote(s: Strength) = when (s) {
    Strength.OBSERVED -> "Based on SMS from your bank's sender ID."
    Strength.INFERRED -> "Based on the wording of messages. The app can't confirm who really sent them."
    Strength.UNVERIFIED -> "This \"bank\" message came from an ordinary mobile number. Real banks don't send alerts from personal numbers."
    Strength.REPORTED -> "Based on what you told the app."
}

fun maskSender(s: String) = if (s.count { it.isDigit() } >= 10) "mobile number ending ${s.filter { it.isDigit() }.takeLast(4)}" else s

fun friendly(e: Throwable): String = when (e) {
    is ShieldApi.ApiError -> when (e.code) {
        429 -> "Too many attempts. Wait a few minutes and try again."
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Server error ${e.code}"
    }
    is IOException -> "Couldn't reach the alert server. Check the internet connection."
    else -> e.message ?: e.toString()
}

val EMAIL_RE = Regex("""^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,190}\.[A-Za-z]{2,24}$""")
val UPI_RE = Regex("""^[a-z0-9._-]{2,64}@[a-z][a-z0-9]{1,30}$""")

@Composable
fun Header(title: String, sub: String? = null) {
    Column(Modifier.padding(top = 4.dp, bottom = 2.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (sub != null) Muted(sub)
    }
}

@Composable
fun ListTitle(title: String, n: Int) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Pill("$n", MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
