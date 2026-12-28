package xyz.mulegraph.shield.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import xyz.mulegraph.shield.repo

/** New SMS are parsed on the phone as they arrive. Multi-part messages are joined per sender before parsing. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val pending = goAsync()
        val repo = context.repo
        CoroutineScope(Dispatchers.IO).launch {
            try {
                parts.filterNotNull().groupBy { it.displayOriginatingAddress ?: it.originatingAddress ?: "unknown" }.forEach { (sender, ps) ->
                    val t = ps.minOf { it.timestampMillis }.takeIf { it > 0 } ?: System.currentTimeMillis()
                    repo.ingestSms(sender, ps.joinToString("") { it.displayMessageBody ?: it.messageBody ?: "" }, t)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
