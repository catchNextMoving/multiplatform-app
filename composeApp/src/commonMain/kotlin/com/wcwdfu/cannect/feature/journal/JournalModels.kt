package com.wcwdfu.cannect.feature.journal

import kotlinx.serialization.json.*

/** Decimal values stay as JSON text: a large position must not lose precision in a Double. */
internal data class JournalConnection(
    val status: String, val fingerprint: String, val lastSyncedAt: String?, val tier: String,
    val historyYears: Int, val maxFills: Long, val maxFinancialEvents: Long,
    val storedFills: Long?, val storedFinancialEvents: Long?, val activeSyncId: String?,
    val resumableSyncId: String?, val lastSyncId: String?, val historyStatus: String?, val historyRetryAt: String?,
)

internal data class JournalSync(
    val id: String, val status: String, val completedWindows: Int, val totalWindows: Int,
    val importedFills: Long, val importedFinancialEvents: Long, val errorCode: String?, val retryAt: String?,
) {
    val running: Boolean get() = status in setOf("QUEUED", "PENDING", "RUNNING", "IN_PROGRESS", "WAITING_RATE_LIMIT")
}

internal data class JournalEpisode(
    val id: Long, val symbol: String, val direction: String, val status: String,
    val openedAt: String?, val closedAt: String?, val entryPrice: String, val exitPrice: String,
    val entryQuantity: String, val exitQuantity: String, val fillCount: Int, val realizedPnl: String,
    val commission: String, val fundingFee: String, val netPnl: String, val asset: String,
    val financialsComplete: Boolean, val outcome: String, val memo: String, val important: Boolean,
    val hidden: Boolean, val commissionByAsset: Map<String, String>,
)

internal data class JournalPage(
    val items: List<JournalEpisode>, val page: Int, val totalPages: Long, val totalItems: Long,
    val hasPrevious: Boolean, val hasNext: Boolean,
)

internal data class JournalFill(
    val sequence: Int, val type: String, val time: String?, val side: String,
    val price: String, val quantity: String, val commission: String, val commissionAsset: String,
)

internal data class JournalDetail(val episode: JournalEpisode, val fills: List<JournalFill>)
internal data class JournalPerformance(val count: Long, val wins: Long, val losses: Long, val winRate: String?, val incomplete: Long)
internal data class JournalSummary(
    val realizedPnl: String, val commission: String, val fundingFee: String,
    val deposits: String, val withdrawals: String, val netChange: String,
    val total: JournalPerformance?, val long: JournalPerformance?, val short: JournalPerformance?,
)

internal data class JournalFilters(val symbol: String = "", val side: String = "", val outcome: String = "", val important: Boolean = false, val visibility: String = "VISIBLE") {
    fun query(page: Int): Map<String, String> = buildMap {
        put("page", page.coerceAtLeast(1).toString())
        put("size", "15")
        put("visibility", visibility)
        if (symbol.isNotBlank()) put("symbol", symbol.trim().uppercase())
        if (side.isNotEmpty()) put("positionSide", side)
        if (outcome.isNotEmpty()) put("outcome", outcome)
        if (important) put("important", "true")
    }
}

internal object JournalParser {
    fun connection(value: JsonElement): JournalConnection {
        val o = value.jsonObject
        val limits = o["limits"] as? JsonObject ?: JsonObject(emptyMap())
        val history = o["historyBackfill"] as? JsonObject
        return JournalConnection(o.text("status"), o.text("apiKeyFingerprint"), o.optional("lastSyncedAt"), o.text("journalTier"),
            limits.int("historyYears"), limits.long("maxFills"), limits.long("maxLedgerEvents"),
            o.optionalLong("storedFills"), o.optionalLong("storedFinancialEvents"), o.optional("activeSyncId"),
            o.optional("resumableSyncId"), o.optional("lastSyncId"), history?.optional("status"), history?.optional("retryAt"))
    }

    fun sync(value: JsonElement): JournalSync {
        val o = value.jsonObject
        return JournalSync(o.text("syncId"), o.text("status"), o.int("completedWindows"), o.int("totalWindows"),
            o.long("importedFills"), o.long("importedLedgerEvents"), o.optional("errorCode"), o.optional("retryAt"))
    }

    fun episode(value: JsonElement): JournalEpisode {
        val o = value.jsonObject
        return JournalEpisode(o.long("id"), o.text("symbol"), o.optional("direction") ?: o.text("positionSide"), o.text("status"),
            o.optional("openedAt"), o.optional("closedAt"), o.decimal("averageEntryPrice"), o.decimal("averageExitPrice"),
            o.decimal("entryQuantity"), o.decimal("exitQuantity"), o.int("fillCount"), o.decimal("realizedPnl"),
            o.decimal("commission"), o.decimal("fundingFee"), o.decimal("netPnl"), o.text("pnlAsset"),
            o.bool("financialsComplete"), o.text("outcome"), o.text("memo"), o.bool("important"), o.bool("hidden"),
            (o["commissionByAsset"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap())
    }

    fun page(value: JsonElement): JournalPage {
        val o = value.jsonObject
        return JournalPage(o.array("items").map(::episode), o.int("page", 1), o.long("totalPages"), o.long("totalItems"), o.bool("hasPrevious"), o.bool("hasNext"))
    }

    fun detail(value: JsonElement): JournalDetail {
        val o = value.jsonObject
        return JournalDetail(episode(requireNotNull(o["episode"])), o.array("events").map { event ->
            val e = event.jsonObject
            val f = e["fill"] as? JsonObject ?: JsonObject(emptyMap())
            JournalFill(e.int("sequence"), e.text("type"), f.optional("executedAt"), f.text("side"), f.decimal("price"), f.decimal("quantity"), f.decimal("commission"), f.text("commissionAsset"))
        })
    }

    fun summary(value: JsonElement): JournalSummary {
        val o = value.jsonObject
        val stats = o["tradeStatistics"] as? JsonObject
        return JournalSummary(o.decimal("realizedPnl"), o.decimal("commission"), o.decimal("fundingFee"),
            o.decimal("deposits"), o.decimal("withdrawals"), o.decimal("netChange"),
            performance(stats?.get("total")), performance(stats?.get("longTrades")), performance(stats?.get("shortTrades")))
    }

    private fun performance(value: JsonElement?): JournalPerformance? {
        val o = value as? JsonObject ?: return null
        return JournalPerformance(o.long("tradeCount"), o.long("winningTradeCount"), o.long("losingTradeCount"), o.optional("winRate"), o.long("incompleteFinancialTradeCount"))
    }
}

private fun JsonObject.optional(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.text(name: String): String = optional(name).orEmpty()
private fun JsonObject.decimal(name: String): String = optional(name) ?: "—"
private fun JsonObject.int(name: String, default: Int = 0): Int = optional(name)?.toIntOrNull() ?: default
private fun JsonObject.long(name: String): Long = optionalLong(name) ?: 0L
private fun JsonObject.optionalLong(name: String): Long? = optional(name)?.toLongOrNull()
private fun JsonObject.bool(name: String): Boolean = optional(name)?.toBooleanStrictOrNull() ?: false
private fun JsonObject.array(name: String): List<JsonElement> = (get(name) as? JsonArray).orEmpty()
