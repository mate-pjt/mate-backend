package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 구매품목 자동 수집 계약에서 Pipeline이 operation failure로 종결해야 하는 오류다. */
enum class BidNoticePurchaseItemErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    UNRESOLVED_TARGET_LIMIT_EXCEEDED(
        HttpStatus.CONFLICT,
        "BPI001",
        "미해결 구매품목 target 수가 자동 Run 처리 상한을 초과했습니다.",
    ),
}
