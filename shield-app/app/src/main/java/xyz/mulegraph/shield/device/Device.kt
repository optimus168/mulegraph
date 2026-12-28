package xyz.mulegraph.shield.device

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xyz.mulegraph.shield.BuildConfig
import xyz.mulegraph.shield.MainActivity
import xyz.mulegraph.shield.R
import xyz.mulegraph.shield.core.Indicator
import xyz.mulegraph.shield.core.LocSample
import xyz.mulegraph.shield.core.Severity
import kotlin.coroutines.resume

object Perms {
    val SMS = arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
    val CONTACTS = arrayOf(Manifest.permission.READ_CONTACTS)
    val LOCATION = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    val NOTIFY = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    fun all(ctx: Context, ps: Array<String>) = ps.all { has(ctx, it) }
    fun any(ctx: Context, ps: Array<String>) = ps.isEmpty() || ps.any { has(ctx, it) }
}

/** Phone numbers and names from the address book, matched on the phone only ("is this sender someone you know?"). */
object ContactsIndex {
    data class Snapshot(val phones: Set<String>, val names: List<List<String>>)
    private var cache: Pair<Long, Snapshot>? = null

    fun load(ctx: Context): Snapshot {
        if (!Perms.has(ctx, Manifest.permission.READ_CONTACTS)) return Snapshot(emptySet(), emptyList())
        cache?.let { if (System.currentTimeMillis() - it.first < 60_000) return it.second }
        val phones = HashSet<String>()
        val names = ArrayList<List<String>>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.filter { it.isDigit() }?.takeIf { it.length >= 10 }?.let { phones += it.takeLast(10) }
                    c.getString(1)?.lowercase()?.split(' ', '.')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.let { names += it }
                }
            }
        }
        return Snapshot(phones, names.distinct()).also { cache = System.currentTimeMillis() to it }
    }

    fun invalidate() { cache = null }
}

/** City-level location, sampled when a bank message arrives, to compare with card and ATM places in the SMS. Never uploaded. */
object LocationProbe {
    private const val FRESH_MS = 2 * 60_000L

    /** Age-based timestamp: a fix's own clock (GPS time) can be off, the elapsed-realtime age can't. */
    private fun toSample(l: android.location.Location): LocSample {
        val ageMs = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos).coerceAtLeast(0) / 1_000_000
        return LocSample(System.currentTimeMillis() - ageMs, l.latitude, l.longitude)
    }

    @SuppressLint("MissingPermission")
    suspend fun sample(ctx: Context): LocSample? {
        if (Perms.LOCATION.none { Perms.has(ctx, it) }) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        return try {
            val providers = lm.getProviders(true)
            val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }
            val lastAge = last?.let { (android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 }
            val chosen = if (last != null && lastAge != null && lastAge <= FRESH_MS) last else {
                val p = when {
                    LocationManager.GPS_PROVIDER in providers && Perms.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) -> LocationManager.GPS_PROVIDER
                    Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in providers -> LocationManager.FUSED_PROVIDER
                    else -> providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER }
                }
                val fresh = if (Build.VERSION.SDK_INT >= 30 && p != null) withTimeoutOrNull(5_000) {
                    suspendCancellableCoroutine<android.location.Location?> { cont -> lm.getCurrentLocation(p, null, ctx.mainExecutor) { cont.resume(it) } }
                } else null
                fresh ?: last
            }
            if (BuildConfig.DEBUG) android.util.Log.d("Shield", "location sample: ${chosen?.provider} age=${chosen?.let { (android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 }}ms")
            chosen?.let(::toSample)
        } catch (_: SecurityException) { null }
    }
}

object Notifier {
    const val CHANNEL = "mule-risk"

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Mule-risk alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Signs that your account may be getting used to move someone else's money"
        }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    @SuppressLint("MissingPermission")
    fun show(ctx: Context, ind: Indicator) {
        if (Build.VERSION.SDK_INT >= 33 && !Perms.has(ctx, Manifest.permission.POST_NOTIFICATIONS)) return
        val open = Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_INDICATOR, ind.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, ind.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setColor(if (ind.severity == Severity.HIGH) 0xFFFF3B5C.toInt() else 0xFFFFB02E.toInt())
            .setContentTitle(ind.title)
            .setContentText(ind.summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(ind.summary + "\nTap to see what to do."))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(ctx).notify(ind.id.hashCode(), n)
    }
}

/** Reads bank and other SMS already on the phone (last [days] days), oldest first. */
object Inbox {
    data class Sms(val sender: String, val body: String, val t: Long)

    fun read(ctx: Context, days: Int): List<Sms> {
        if (!Perms.has(ctx, Manifest.permission.READ_SMS)) return emptyList()
        val since = System.currentTimeMillis() - days * 86_400_000L
        val out = ArrayList<Sms>()
        runCatching {
            ctx.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} ASC",
            )?.use { c -> while (c.moveToNext()) out += Sms(c.getString(0) ?: "unknown", c.getString(1) ?: "", c.getLong(2)) }
        }
        return out
    }
}
