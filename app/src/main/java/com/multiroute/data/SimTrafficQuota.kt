package com.multiroute.data

import org.json.JSONObject
import kotlin.math.roundToInt

enum class QuotaAlertLevel {
    NONE,
    NORMAL,
    WARNING,
    EXCEEDED
}

data class SimTrafficQuota(
    val billingStartDay: Int = 1,
    val monthlyQuotaMb: Long = 0L,
    val warnPercent: Int = 80
)

data class SimQuotaEvaluation(
    val level: QuotaAlertLevel,
    val usedBytes: Long,
    val quotaBytes: Long,
    val usedPercent: Int
)

/**
 * Pure JVM policy & JSON codec for per-SIM billing cycle start day and monthly traffic quota.
 */
object SimTrafficQuotaPolicy {
    const val DEFAULT_KEY = "default"
    private const val MB_BYTES = 1024L * 1024L

    fun sanitizeQuota(quota: SimTrafficQuota): SimTrafficQuota = SimTrafficQuota(
        billingStartDay = quota.billingStartDay.coerceIn(1, 31),
        monthlyQuotaMb = quota.monthlyQuotaMb.coerceAtLeast(0L),
        warnPercent = quota.warnPercent.coerceIn(50, 99)
    )

    fun encodeJson(quotas: Map<String, SimTrafficQuota>): String {
        val root = JSONObject()
        quotas.entries
            .filter { it.key.isNotBlank() }
            .sortedBy { it.key }
            .forEach { (key, raw) ->
                val q = sanitizeQuota(raw)
                root.put(
                    key.trim(),
                    JSONObject()
                        .put("startDay", q.billingStartDay)
                        .put("quotaMb", q.monthlyQuotaMb)
                        .put("warnPct", q.warnPercent)
                )
            }
        return root.toString()
    }

    fun decodeJson(raw: String?): Map<String, SimTrafficQuota> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, SimTrafficQuota>()
            root.keys().forEach { key ->
                val trimmedKey = key.trim()
                if (trimmedKey.isEmpty()) return@forEach
                val obj = root.optJSONObject(key) ?: return@forEach
                result[trimmedKey] = sanitizeQuota(
                    SimTrafficQuota(
                        billingStartDay = obj.optInt("startDay", 1),
                        monthlyQuotaMb = obj.optLong("quotaMb", 0L),
                        warnPercent = obj.optInt("warnPct", 80)
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun evaluate(usedBytes: Long, quota: SimTrafficQuota): SimQuotaEvaluation {
        val safeUsed = usedBytes.coerceAtLeast(0L)
        val q = sanitizeQuota(quota)
        val quotaBytes = q.monthlyQuotaMb * MB_BYTES
        if (quotaBytes <= 0L) {
            return SimQuotaEvaluation(
                level = QuotaAlertLevel.NONE,
                usedBytes = safeUsed,
                quotaBytes = 0L,
                usedPercent = 0
            )
        }
        val pct = ((safeUsed.toDouble() * 100.0) / quotaBytes.toDouble()).roundToInt().coerceAtLeast(0)
        val level = when {
            safeUsed >= quotaBytes -> QuotaAlertLevel.EXCEEDED
            pct >= q.warnPercent -> QuotaAlertLevel.WARNING
            else -> QuotaAlertLevel.NORMAL
        }
        return SimQuotaEvaluation(
            level = level,
            usedBytes = safeUsed,
            quotaBytes = quotaBytes,
            usedPercent = pct
        )
    }

    fun effectiveBillingStartDay(
        quotas: Map<String, SimTrafficQuota>,
        preferredKey: String? = null
    ): Int {
        val q = preferredKey?.let { quotas[it] }
            ?: quotas[DEFAULT_KEY]
            ?: quotas.values.firstOrNull()
        return q?.billingStartDay?.coerceIn(1, 31) ?: 1
    }

    fun findQuotaForChannel(
        quotas: Map<String, SimTrafficQuota>,
        channelKey: String,
        simSubId: Int
    ): SimTrafficQuota? = quotas[channelKey]
        ?: simSubId.takeIf { it > 0 }?.let { quotas["sim:sub:$it"] }

    fun billingStartDayForChannel(
        quotas: Map<String, SimTrafficQuota>,
        channelKey: String,
        simSubId: Int,
        fallbackStartDay: Int = effectiveBillingStartDay(quotas)
    ): Int {
        val perChannel = findQuotaForChannel(quotas, channelKey, simSubId)
        return (perChannel?.billingStartDay ?: fallbackStartDay).coerceIn(1, 31)
    }
}
