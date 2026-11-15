package com.wcwdfu.cannect.feature.search

import com.wcwdfu.cannect.core.ApiException

internal fun searchErrorMessage(failure: Throwable, english: Boolean = false): String {
    if (english) {
        val api = failure as? ApiException ?: return "Check your connection and try again. Signed-in searches may already be running; check history first."
        if (api.status == 401) return "Your session expired. Please sign in again."
        if (api.status == 413 || api.status == 422) return "The image could not be processed. Choose a clear PNG or JPG chart image."
        return searchCodeMessage(api.code, true)
    }
    val api = failure as? ApiException ?: return "연결을 확인하고 다시 시도해 주세요. 검색이 접수되었을 수 있으니 회원은 검색 기록을 먼저 확인해 주세요."
    if (api.status == 401) return "로그인이 만료되었어요. 다시 로그인해 주세요."
    if (api.status == 413 || api.status == 422) return "이미지를 처리하지 못했어요. PNG 또는 JPG 차트 이미지를 다시 확인해 주세요."
    if (api.status == 429 && api.code == null) return "요청 제한에 도달했어요. 잠시 후 다시 시도해 주세요."
    return searchCodeMessage(api.code)
}

internal fun searchCodeMessage(code: String?, english: Boolean = false): String {
    if (english) return when (code) {
        "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED" -> "The search limit has been reached. Please try again later."
        "GUEST_SEARCH_ALREADY_RUNNING", "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED", "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED" -> "A search is already running. Wait for it to finish."
        "GUEST_SEARCH_SESSION_REQUIRED", "CSRF_TOKEN_UNAVAILABLE", "CSRF_UNAVAILABLE" -> "Your search session expired. Reopen this screen and try again."
        "SEARCH_ENGINE_TIMEOUT" -> "The search timed out. If signed in, check its status in history."
        "IMAGE_ANALYSIS_FAILED", "PATTERN_EXTRACTION_FAILED", "INVALID_REQUEST", "CHAT_INVALID_REQUEST" -> "The chart could not be read. Choose an image with clear candles and symbol information."
        "CHAT_THREAD_LIMIT_EXCEEDED" -> "The search history limit has been reached. Remove an old search to continue."
        else -> "Search could not complete. Check your history or try again later."
    }
    return when (code) {
        "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED" -> "검색 횟수 제한에 도달했어요. 잠시 후 다시 시도해 주세요."
        "GUEST_SEARCH_ALREADY_RUNNING", "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED", "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED" -> "이미 진행 중인 검색이 있어요. 완료 후 다시 시도해 주세요."
        "GUEST_SEARCH_SESSION_REQUIRED", "CSRF_TOKEN_UNAVAILABLE", "CSRF_UNAVAILABLE" -> "검색 세션이 만료되었어요. 화면을 새로 열고 다시 시도해 주세요."
        "SEARCH_CAPACITY_EXCEEDED", "GUEST_SEARCH_INVALID_RESPONSE", "GUEST_SEARCH_INVALID_CLIENT_ADDRESS" -> "검색 서버가 잠시 혼잡해요. 잠시 후 다시 시도해 주세요."
        "SEARCH_ENGINE_TIMEOUT" -> "검색 시간이 초과되었어요. 회원 검색은 기록에서 처리 상태를 확인해 주세요."
        "IMAGE_ANALYSIS_FAILED", "PATTERN_EXTRACTION_FAILED", "INVALID_REQUEST", "CHAT_INVALID_REQUEST" -> "차트 이미지를 분석하지 못했어요. 종목과 캔들이 선명한 이미지로 다시 시도해 주세요."
        "CHAT_THREAD_LIMIT_EXCEEDED" -> "저장 가능한 검색 기록 수를 초과했어요. 기존 기록을 정리한 후 다시 시도해 주세요."
        else -> "검색을 완료하지 못했어요. 잠시 후 기록을 확인하거나 다시 시도해 주세요."
    }
}
