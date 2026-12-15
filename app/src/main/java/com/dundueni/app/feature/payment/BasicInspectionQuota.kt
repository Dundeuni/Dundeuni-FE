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
import com.dundueni.app.BuildConfig
import java.time.YearMonth
import java.time.ZonedDateTime
import org.json.JSONObject

/** Device-wide allowance shared by screen and photo inspections. */
class BasicInspectionQuota internal constructor(
    context: Context,
    private val now: () -> ZonedDateTime,
) {
    constructor(context: Context) : this(context, { ZonedDateTime.now() })

    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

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
            .putStringSet(KEY_IDS, ids + id)
            .putString(KEY_COMPLETION_TIMES, times.toString())
            .commit()
        return@synchronized charged && saved
    }

    internal fun resetForDebug(): Boolean {
        if (!BuildConfig.DEBUG) return false
        return synchronized(lock) {
            preferences.edit().remove(KEY_IDS).remove(KEY_COMPLETION_TIMES).remove(KEY_LEGACY_CARRY_MONTH).commit()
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
        val carryMonth = preferences.getString(KEY_LEGACY_CARRY_MONTH, null) ?: month.toString().also {
            preferences.edit().putString(KEY_LEGACY_CARRY_MONTH, it).commit()
        }
        return datedUses + if (carryMonth == month.toString()) undatedUses else 0
    }

    private fun completedIds(): Set<String> = preferences.getStringSet(KEY_IDS, emptySet())?.toSet().orEmpty()

    private fun completionTimes(): JSONObject = runCatching {
        JSONObject(preferences.getString(KEY_COMPLETION_TIMES, "{}") ?: "{}")
    }.getOrElse { JSONObject() }

    companion object {
        internal const val PREFERENCES_NAME = "basic_inspection_quota"
        const val LIMIT = 5
        private const val KEY_COMPLETION_TIMES = "completion_times"
        private const val KEY_IDS = "completed_ids"
        private const val KEY_LEGACY_CARRY_MONTH = "legacy_carry_month"
        private const val NOT_CHARGED = -1L
        private val lock = Any()
    }
}

@Composable
internal fun rememberBasicInspectionRemaining(): Int {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val quota = remember(context) { BasicInspectionQuota(context) }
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

/** Opens the shared exhausted-use popup and returns true when inspection must be blocked. */
fun showLimitIfExhausted(context: Context): Boolean {
    if (BasicInspectionQuota(context).canInspect()) return false
    InspectionLimitActivity.show(context)
    return true
}
