package com.wcwdfu.cannect.core

import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

data class AuthUser(
    val accountId: String?, val nickname: String?, val name: String, val email: String,
    val role: String, val accountTier: String, val phoneNumber: String?,
    val nicknameChangeAvailableAt: String? = null,
)

class SessionManager(
    private val api: ApiClient,
    private val platform: PlatformServices,
    private val config: ApiConfig,
    private val scope: CoroutineScope,
) {
    private val mutableUser = MutableStateFlow<AuthUser?>(null)
    val user: StateFlow<AuthUser?> = mutableUser.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()
    private val mutableMessage = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutableMessage.asStateFlow()
    private val authMutex = Mutex()
    private val deletionStatusMutex = Mutex()
    private var deletionReceipt = platform.store.getString(DELETION_RECEIPT_KEY)?.takeIf { RECEIPT_PATTERN.matches(it) }
    private val mutableDeletion = MutableStateFlow(deletionReceipt?.let { AccountDeletionState(AccountDeletionPhase.PENDING) })
    val accountDeletion: StateFlow<AccountDeletionState?> = mutableDeletion.asStateFlow()
    private val mutableDeletionError = MutableStateFlow<AccountDeletionError?>(null)
    val deletionError: StateFlow<AccountDeletionError?> = mutableDeletionError.asStateFlow()
    private val mutableCheckingDeletion = MutableStateFlow(false)
    val checkingDeletion: StateFlow<Boolean> = mutableCheckingDeletion.asStateFlow()
    private val mutablePendingAuthorization = MutableStateFlow<String?>(platform.store.getString("login.purpose"))
    val pendingAuthorization: StateFlow<String?> = mutablePendingAuthorization.asStateFlow()

    init {
        scope.launch {
            api.sessionExpired.collect { expiredGeneration ->
                authMutex.withLock {
                    if (expiredGeneration == api.sessionGeneration) {
                        if (mutableUser.value != null) mutableMessage.value = "로그인이 만료됐습니다. 다시 로그인해 주세요."
                        mutableUser.value = null
                        api.clearSession()
                    }
                }
            }
        }
        scope.launch {
            platform.authCallbacks.collect { callback -> if (callback != null) completeLogin(callback) }
        }
        if (deletionReceipt != null) scope.launch {
            authMutex.withLock { api.clearSession() }
            refreshAccountDeletionStatus()
        }
    }

    suspend fun refresh(): AuthUser? = authMutex.withLock { refreshProfile() }

    private suspend fun refreshProfile(): AuthUser? {
        if (deletionReceipt != null) return null
        return try {
            parseUser(api.get("/api/v1/auth/me")).also { mutableUser.value = it }
        } catch (error: ApiException) {
            if (error.status != 401) throw error
            mutableUser.value = null
            null
        }
    }

    fun beginLogin() {
        if (busy.value) return
        if (mutableDeletion.value != null) {
            mutableMessage.value = "계정 삭제 처리 상태를 확인한 후 접수증을 기기에서 지워 주세요."
            return
        }
        beginAuthorization("login")
    }

    fun beginAccountDeletion(confirmation: String): Boolean {
        if (busy.value || confirmation != "DELETE_MY_ACCOUNT") return false
        val current = mutableUser.value
        if (current?.accountId == null) {
            mutableDeletionError.value = AccountDeletionError(401, "ACCOUNT_SESSION_INVALID", null)
            return false
        }
        if (deletionReceipt != null) return false
        mutableDeletionError.value = null
        return beginAuthorization("account_deletion", current.accountId)
    }

    private fun beginAuthorization(purpose: String, accountId: String? = null): Boolean {
        try {
            val proof = platform.createLoginProof()
            platform.store.putString("login.verifier", proof.verifier)
            platform.store.putString("login.state", proof.state)
            platform.store.putString("login.startedAt", nowMillis().toString())
            platform.store.putString("login.purpose", purpose)
            platform.store.putString("login.accountId", accountId)
            mutablePendingAuthorization.value = purpose
            val url = URLBuilder(config.baseUrl.trimEnd('/') + "/api/v1/auth/mobile/authorize").apply {
                parameters.append("redirect_uri", CALLBACK)
                parameters.append("state", proof.state)
                parameters.append("code_challenge", proof.challenge)
                parameters.append("code_challenge_method", "S256")
                if (purpose != "login") parameters.append("purpose", purpose)
            }.buildString()
            if (!platform.openUrl(url)) throw IllegalStateException("로그인할 브라우저를 찾지 못했습니다.")
            return true
        } catch (_: Exception) {
            clearPendingLogin()
            mutableMessage.value = "로그인을 시작하지 못했습니다. 브라우저가 설치돼 있는지 확인해 주세요."
            return false
        }
    }

    private suspend fun completeLogin(callback: String) = authMutex.withLock {
        platform.consumeAuthCallback()
        if (deletionReceipt != null) { clearPendingLogin(); return@withLock }
        val parsed = runCatching { Url(callback) }.getOrNull() ?: return@withLock
        if (parsed.protocol.name != "com.wcwdfu.cannect" || parsed.host != "auth" || parsed.encodedPath != "/callback") return@withLock
        val state = platform.store.getString("login.state") ?: return@withLock
        val verifier = platform.store.getString("login.verifier") ?: return@withLock
        val started = platform.store.getString("login.startedAt")?.toLongOrNull() ?: return@withLock
        val purpose = platform.store.getString("login.purpose") ?: "login"
        if (parsed.parameters["state"] != state) {
            mutableMessage.value = "로그인 요청을 확인하지 못했습니다. 앱에서 다시 로그인해 주세요."
            return@withLock
        }
        if (nowMillis() - started !in 0..600_000) {
            clearPendingLogin()
            mutableMessage.value = "로그인 요청 시간이 지났습니다. 다시 시도해 주세요."
            return@withLock
        }
        val code = parsed.parameters["code"]
        if (parsed.parameters["error"] != null || code.isNullOrBlank()) {
            clearPendingLogin()
            mutableMessage.value = "로그인이 완료되지 않았습니다. 다시 시도할 수 있습니다."
            return@withLock
        }
        mutableBusy.value = true
        var deletionSubmitted = false
        try {
            if (purpose == "account_deletion") {
                prepareAccountDeletion()
                deletionSubmitted = true
                submitAccountDeletion(code, verifier, state)
            } else if (purpose == "login") exchangeLogin(code, verifier, state)
            else throw ApiException(0, "INVALID_AUTH_PURPOSE", "인증 요청을 다시 시작해 주세요.")
            mutableMessage.value = null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (purpose == "account_deletion") {
                val status = (error as? ApiException)?.status ?: 0
                if (deletionSubmitted && (status == 0 || status >= 500 || status == 408)) withContext(NonCancellable) {
                    mutableDeletion.value = AccountDeletionState(AccountDeletionPhase.UNCONFIRMED, "ACCOUNT_DELETION_OUTCOME_UNKNOWN")
                    mutableUser.value = null
                    api.clearSession()
                }
                mutableDeletionError.value = AccountDeletionError(status, (error as? ApiException)?.code, error.message)
            } else mutableMessage.value = error.message ?: "로그인을 완료하지 못했습니다. 다시 시도해 주세요."
        } finally {
            mutableBusy.value = false
            clearPendingLogin()
        }
    }

    private suspend fun exchangeLogin(code: String, verifier: String, state: String) {
        api.clearSession()
        mutableUser.value = null
        api.refreshCsrf()
        api.post("/api/v1/auth/mobile/exchange", authorizationBody(code, verifier, state))
        api.refreshCsrf()
        refreshProfile()
    }

    private suspend fun prepareAccountDeletion() {
        val expectedAccountId = platform.store.getString("login.accountId")
        val current = mutableUser.value ?: refreshProfile()
        if (expectedAccountId == null || current?.accountId != expectedAccountId) throw ApiException(401, "ACCOUNT_SESSION_CHANGED", "삭제를 요청한 계정과 현재 계정이 다릅니다.")
        api.refreshCsrf()
    }

    private suspend fun submitAccountDeletion(code: String, verifier: String, state: String) {
        val accepted = api.delete("/api/v1/auth/me", authorizationBody(code, verifier, state, "DELETE_MY_ACCOUNT")).objectOrEmpty()
        acceptDeletionReceipt(accepted)
    }

    private suspend fun acceptDeletionReceipt(accepted: JsonObject) = withContext(NonCancellable) {
        val receipt = accepted.optionalText("receipt")?.takeIf { RECEIPT_PATTERN.matches(it) }
        if (accepted.text("status") == "PENDING" && receipt != null) {
            deletionReceipt = receipt
            mutableDeletion.value = AccountDeletionState(AccountDeletionPhase.PENDING)
            try { platform.store.putString(DELETION_RECEIPT_KEY, receipt) } catch (_: Exception) {
                mutableDeletion.value = AccountDeletionState(AccountDeletionPhase.PENDING, "ACCOUNT_DELETION_RECEIPT_STORAGE_FAILED")
            }
        } else mutableDeletion.value = AccountDeletionState(AccountDeletionPhase.UNCONFIRMED, "ACCOUNT_DELETION_INVALID_RESPONSE")
        mutableUser.value = null
        api.clearSession()
    }

    private fun authorizationBody(code: String, verifier: String, state: String, confirmation: String? = null): JsonObject = buildJsonObject {
        if (confirmation != null) put("confirmation", confirmation)
        put("code", code)
        put("codeVerifier", verifier)
        put("redirectUri", CALLBACK)
        put("state", state)
    }

    suspend fun updateProfile(nickname: String, phoneNumber: String?): AuthUser = authMutex.withLock {
        val updated = api.patch("/api/v1/auth/me", buildJsonObject {
            put("nickname", nickname)
            put("phoneNumber", phoneNumber?.let { JsonPrimitive(it) } ?: JsonNull)
        })
        parseUser(updated).also { mutableUser.value = it }
    }

    suspend fun logout() = authMutex.withLock {
        try { api.post("/api/v1/auth/logout") } finally {
            withContext(NonCancellable) {
                api.clearSession()
                mutableUser.value = null
                clearPendingLogin()
            }
        }
    }

    suspend fun refreshAccountDeletionStatus() = deletionStatusMutex.withLock {
        val receipt = deletionReceipt ?: return@withLock
        mutableCheckingDeletion.value = true
        try {
            val response = api.accountDeletionStatus(receipt).objectOrEmpty()
            val phase = when (response.text("status")) {
                "PENDING" -> AccountDeletionPhase.PENDING
                "COMPLETED" -> AccountDeletionPhase.COMPLETED
                else -> throw ApiException(0, "ACCOUNT_DELETION_INVALID_RESPONSE", "삭제 처리 상태를 확인하지 못했습니다.")
            }
            if (deletionReceipt == receipt) mutableDeletion.value = AccountDeletionState(phase)
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            if (deletionReceipt == receipt) mutableDeletion.value = (mutableDeletion.value ?: AccountDeletionState(AccountDeletionPhase.PENDING)).copy(errorCode = (error as? ApiException)?.code ?: "NETWORK_ERROR")
        } finally { mutableCheckingDeletion.value = false }
    }

    suspend fun forgetAccountDeletionReceipt() = authMutex.withLock {
        deletionReceipt = null
        platform.store.putString(DELETION_RECEIPT_KEY, null)
        mutableDeletion.value = null
        mutableDeletionError.value = null
    }

    fun dismissMessage() { mutableMessage.value = null }
    fun dismissDeletionError() { mutableDeletionError.value = null }

    fun cancelPendingAuthorization() { if (!busy.value) clearPendingLogin() }

    private fun clearPendingLogin() {
        platform.store.putString("login.verifier", null)
        platform.store.putString("login.state", null)
        platform.store.putString("login.startedAt", null)
        platform.store.putString("login.purpose", null)
        platform.store.putString("login.accountId", null)
        mutablePendingAuthorization.value = null
    }

    private fun parseUser(value: JsonElement): AuthUser {
        val json = value.objectOrEmpty()
        require(json.text("email").isNotBlank()) { "사용자 정보를 읽지 못했습니다." }
        return AuthUser(json.optionalText("userId"), json.optionalText("nickname"), json.text("name", json.text("email")),
            json.text("email"), json.text("role", "USER"), json.text("accountTier", "FREE"), json.optionalText("phoneNumber"),
            json.optionalText("nicknameChangeAvailableAt"))
    }

    companion object {
        const val CALLBACK = "com.wcwdfu.cannect://auth/callback"
        internal const val DELETION_RECEIPT_KEY = "accountDeletion.receipt"
        private val RECEIPT_PATTERN = Regex("[A-Za-z0-9_-]{43}")
    }
}
