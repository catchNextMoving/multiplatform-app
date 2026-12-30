package com.wcwdfu.cannect.feature.journal

import com.wcwdfu.cannect.core.ApiClient
import com.wcwdfu.cannect.core.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal class JournalRepository(private val api: ApiClient) {
    suspend fun connectionOrNull(): JournalConnection? = try { connection() } catch (error: ApiException) {
        if (error.code != "TRADING_CONNECTION_NOT_FOUND") throw error
        null
    }

    suspend fun latestSync(connection: JournalConnection, previous: JournalSync?): JournalSync? {
        val jobId = connection.latestSyncId ?: return null
        return try { syncStatus(jobId) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { previous?.takeIf { it.id == jobId } }
    }

    suspend fun connection(): JournalConnection = JournalParser.connection(api.get("$ROOT/connection"))
    suspend fun connect(key: String, secret: String): JournalConnection = JournalParser.connection(api.post("$ROOT/connection", buildJsonObject {
        put("apiKey", key.trim())
        put("apiSecret", secret.trim())
    }))
    suspend fun disconnect() { api.delete("$ROOT/connection") }
    suspend fun sync(history: Boolean = false): JournalSync = JournalParser.sync(api.post(if (history) "$ROOT/sync/history" else "$ROOT/sync"))
    suspend fun syncStatus(id: String): JournalSync = JournalParser.sync(api.get("$ROOT/sync/$id"))
    suspend fun episodes(filters: JournalFilters, page: Int): JournalPage = JournalParser.page(api.get("$ROOT/episodes", filters.query(page)))
    suspend fun detail(id: Long): JournalDetail = JournalParser.detail(api.get("$ROOT/episodes/$id", mapOf("includeEventCharts" to "false")))
    suspend fun memo(id: Long, value: String) { api.patch("$ROOT/episodes/$id/memo", buildJsonObject { put("memo", value) }) }
    suspend fun state(id: Long, important: Boolean? = null, hidden: Boolean? = null) {
        api.patch("$ROOT/episodes/$id", buildJsonObject {
            if (important != null) put("important", important)
            if (hidden != null) put("hidden", hidden)
        })
    }
    suspend fun summary(fromEpochMs: Long, toEpochMs: Long): JournalSummary {
        require(fromEpochMs < toEpochMs)
        return JournalParser.summary(api.get("$ROOT/summary", mapOf("from" to fromEpochMs.toString(), "to" to toEpochMs.toString())))
    }
    private companion object { const val ROOT = "/api/v1/trading-journal" }
}
