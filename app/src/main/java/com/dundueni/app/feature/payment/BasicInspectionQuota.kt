package com.dundueni.app.feature.payment

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import java.time.YearMonth
import java.time.ZonedDateTime
import java.util.UUID
import org.json.JSONObject

/** An account's monthly allowance for screen and photo inspections. */
class BasicInspectionQuota internal constructor(
    context: Context,
    userId: String,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    // The old unprefixed keys have no owner and are left untouched.
    private val prefix = UUID.nameUUIDFromBytes(userId.toByteArray(Charsets.UTF_8)).toString() + ":"
    private val idsKey = prefix + "completed_ids"
    private val timesKey = prefix + "completion_times"
    private val carryMonthKey = prefix + "legacy_carry_month"

    init {
        require(userId.isNotBlank())
    }

    fun remaining(): Int = usage().remaining

    fun canInspect(): Boolean = remaining() > 0

    internal fun usage(): Usage = synchronized(lock) {
        val used = monthlyUsed(completedIds(), completionTimes(), now()).coerceAtMost(LIMIT)
        Usage(LIMIT - used, used)
    }

    internal data class Usage(val remaining: Int, val usedInPeriod: Int)

    /** Accounts for an already accepted result. Delivery is independent of the returned value. */
    fun recordCompleted(id: String): Boolean = synchronized(lock) {
        require(id.isNotBlank())
        val ids = completedIds()
        val times = completionTimes()
        if (id in ids) return@synchronized times.optLong(id) != NOT_CHARGED
        val completedAt = now()
        val charged = monthlyUsed(ids, times, completedAt) < LIMIT
        // Remember overflow IDs too so a redelivery cannot charge them in a later month.
        times.put(id, if (charged) completedAt.toInstant().toEpochMilli() else NOT_CHARGED)
        val saved = preferences.edit()
            .putStringSet(idsKey, ids + id)
            .putString(timesKey, times.toString())
            .commit()
        return@synchronized charged && saved
    }

    internal fun resetForDebug(): Boolean {
        if (!BuildConfig.DEBUG) return false
        return synchronized(lock) {
            preferences.edit().remove(idsKey).remove(timesKey).remove(carryMonthKey).commit()
        }
    }

    private fun monthlyUsed(ids: Set<String>, times: JSONObject, at: ZonedDateTime): Int {
        val month = YearMonth.from(at)
        val start = month.atDay(1).atStartOfDay(at.zone).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(at.zone).toInstant().toEpochMilli()
        val timestamps = ids.asSequence().filterNot { it.startsWith("link-phone-scan-") }.map { times.optLong(it) }.toList()
        val datedUses = timestamps.count { it in start until end }
        val undatedUses = timestamps.count { it <= 0L && it != NOT_CHARGED }
        if (undatedUses == 0) return datedUses

        // Carry undated usage through the first observed month without assigning completion dates.
        val carryMonth = preferences.getString(carryMonthKey, null) ?: month.toString().also {
            preferences.edit().putString(carryMonthKey, it).commit()
        }
        return datedUses + if (carryMonth == month.toString()) undatedUses else 0
    }

    private fun completedIds(): Set<String> = preferences.getStringSet(idsKey, emptySet())?.toSet().orEmpty()

    private fun completionTimes(): JSONObject = runCatching {
        JSONObject(preferences.getString(timesKey, "{}") ?: "{}")
    }.getOrElse { JSONObject() }

    companion object {
        internal const val PREFERENCES_NAME = "basic_inspection_quota"
        const val LIMIT = 5
        private const val NOT_CHARGED = -1L
        private val lock = Any()

        internal fun current(context: Context, owner: String? = null): BasicInspectionQuota? {
            val session = AuthSessionRuntime.store(context).read() ?: return null
            if (session.source != AuthSessionSource.BACKEND || (owner != null && session.localId != owner)) return null
            val userId = session.userId?.takeIf(String::isNotBlank) ?: return null
            return BasicInspectionQuota(context, userId)
        }
    }
}

@Composable
internal fun rememberBasicInspectionRemaining(): Int? {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val revision = AuthSessionRuntime.sessionRevision.collectAsStateWithLifecycle().value
    val quota = remember(context, revision) { BasicInspectionQuota.current(context) } ?: return null
    val remaining = remember(quota) { mutableIntStateOf(quota.remaining()) }
    DisposableEffect(context, lifecycle, quota) {
        fun refresh() { remaining.intValue = quota.remaining() }
        val preferences = context.getSharedPreferences(BasicInspectionQuota.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        val clock = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val clockChanges = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        lifecycle.addObserver(observer)
        ContextCompat.registerReceiver(context, clock, clockChanges, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            context.unregisterReceiver(clock)
            lifecycle.removeObserver(observer)
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    return remaining.intValue
}

/** Blocks inspection without an account and shows the popup when its allowance is exhausted. */
internal fun showLimitIfExhausted(
    context: Context,
    owner: String? = AuthSessionRuntime.owner(context),
): Boolean {
    if (owner == null) return true
    val quota = BasicInspectionQuota.current(context, owner) ?: return true
    if (quota.canInspect()) return false
    InspectionLimitActivity.show(context, owner)
    return true
}
