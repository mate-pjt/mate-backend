package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 등록 payload 멱등성과 주력업종 확인 충돌을 나타내는 공개 오류 계약이다. */
enum class CompanyRegistrationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    IDEMPOTENCY_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_IDEMPOTENCY_CONFLICT",
        "같은 멱등 키로 다른 회사 등록 요청을 처리할 수 없습니다.",
    ),
    PRIMARY_INDUSTRY_MISMATCH(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_PRIMARY_INDUSTRY_MISMATCH",
        "확인된 주력업종과 요청한 업종이 일치하지 않습니다.",
    ),
    PRIMARY_INDUSTRY_NOT_AVAILABLE(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_PRIMARY_INDUSTRY_NOT_AVAILABLE",
        "현재 선택할 수 없는 주력업종입니다.",
    ),
}
