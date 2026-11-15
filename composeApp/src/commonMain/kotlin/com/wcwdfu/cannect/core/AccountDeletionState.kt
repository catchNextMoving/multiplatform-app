package com.wcwdfu.cannect.core

enum class AccountDeletionPhase { PENDING, COMPLETED, UNCONFIRMED }

/** Receipt credentials are intentionally never exposed to the UI. */
data class AccountDeletionState(val phase: AccountDeletionPhase, val errorCode: String? = null)

data class AccountDeletionError(val status: Int, val code: String?, val message: String?)
