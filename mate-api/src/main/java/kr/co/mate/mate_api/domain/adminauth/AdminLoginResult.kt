package kr.co.mate.mate_api.domain.adminauth

/** 로그인 시도 기록에 남기는 결과. FAILED와 LOCKED만 IP별 실패 수에 센다. */
enum class AdminLoginResult(
    val countsAsFailure: Boolean,
) {
    SUCCEEDED(false),
    FAILED(true),
    LOCKED(true),
    RATE_LIMITED(false),
    PASSWORD_CHANGE_REQUIRED(false),
    TEMPORARY_EXPIRED(false),
}
