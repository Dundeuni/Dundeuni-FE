package com.dundueni.app.feature.history

import android.content.Context
import com.dundueni.app.data.auth.AccountPreferences
import com.dundueni.app.feature.analysisresult.AiLikelihood
import com.dundueni.app.feature.analysisresult.AnalysisResult
import com.dundueni.app.feature.analysisresult.RiskLevel
import org.json.JSONArray
import org.json.JSONObject

/** Reads PB-05's existing metadata store. No message, URL, or evidence text is persisted. */
class HistoryStore private constructor(context: Context, private val account: AccountPreferences?,
                                       private val legacy: Boolean) {
    internal constructor(context: Context) : this(context, null, true)
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun read(): List<HistoryRecord> = synchronized(lock) {
        val array = JSONArray(readJson())
        (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                val id = item.getString("id").also { require(it.isNotBlank()) }
                HistoryRecord(
                    id = id,
                    riskLevel = RiskLevel.entries.firstOrNull { it.name == item.getString("riskLevel") }
                        ?: throw IllegalArgumentException("Unknown saved risk level"),
                    savedAt = item.getLong("savedAt").also { require(it >= 0) },
                    type = HistoryType.entries.firstOrNull { it.name == item.optString("type") } ?: HistoryType.UNKNOWN,
                    fraudScore = item.score("fraudScore"),
                    aiScore = item.score("aiScore"),
                    aiLikelihood = AiLikelihood.entries.firstOrNull { it.name == item.optString("aiLikelihood") } ?: AiLikelihood.UNKNOWN,
                )
            }.getOrNull()
        }.sortedByDescending { it.savedAt }
    }

    fun save(result: AnalysisResult, savedAt: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val previous = JSONArray(readJson())
        val updated = JSONArray().put(JSONObject().apply {
            put("id", result.id)
            put("riskLevel", result.riskLevel.name)
            put("savedAt", savedAt)
            put("type", result.historyType.name)
            if (result.aiLikelihood != AiLikelihood.UNKNOWN) put("aiLikelihood", result.aiLikelihood.name)
            result.fraudScore?.let { put("fraudScore", it) }
            result.aiScore?.let { put("aiScore", it) }
        })
        for (index in 0 until previous.length()) {
            val item = previous.optJSONObject(index) ?: continue
            if (item.optString("id") != result.id && updated.length() < 50) updated.put(item)
        }
        // Original message, URL and evidence text are never persisted.
        writeJson(updated.toString())
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val current = JSONArray(readJson())
        val remaining = JSONArray()
        for (index in 0 until current.length()) {
            val item = current.optJSONObject(index) ?: continue
            if (item.optString("id") != id) remaining.put(item)
        }
        writeJson(remaining.toString())
    }

    fun clear(): Boolean = synchronized(lock) {
        writeJson("[]")
    }

    private fun readJson(): String = if (legacy) preferences.getString("results", "[]") ?: "[]"
        else account?.read("history") ?: "[]"

    private fun writeJson(value: String): Boolean = if (legacy) preferences.edit().putString("results", value).commit()
        else account?.write("history", value) == true

    private fun JSONObject.score(key: String): Double? =
        if (isNull(key) || !has(key)) null else optDouble(key).takeIf { it.isFinite() && it in 0.0..100.0 }

    companion object {
        internal fun forAccount(context: Context, account: AccountPreferences? = AccountPreferences.current(context)) =
            HistoryStore(context, account, false)
        internal const val PREFERENCES_NAME = "analysis_result_history"
        private val lock = Any()
    }
}
