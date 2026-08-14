package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 번호-only 회사 연결 API가 회사나 다른 Account 정보를 노출하지 않고 반환하는 오류 계약이다. */
enum class AccountBusinessConnectionErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "ACCOUNT_BUSINESS_CONNECTION_NOT_FOUND",
        "연결된 사업자 정보를 찾을 수 없습니다.",
    ),
    IDEMPOTENCY_CONFLICT(
        HttpStatus.CONFLICT,
        "ACCOUNT_BUSINESS_CONNECTION_IDEMPOTENCY_CONFLICT",
        "같은 멱등 키로 다른 사업자 연결 요청을 처리할 수 없습니다.",
    ),
    CONNECTION_CONFLICT(
        HttpStatus.CONFLICT,
        "ACCOUNT_BUSINESS_CONNECTION_CONFLICT",
        "이미 다른 사업자 정보가 연결되어 있습니다.",
    ),
    COMPANY_ALREADY_VERIFIED(
        HttpStatus.CONFLICT,
        "COMPANY_ALREADY_VERIFIED",
        "이미 인증된 사업자 정보입니다.",
    ),
    ACCOUNT_ALREADY_HAS_COMPANY(
        HttpStatus.CONFLICT,
        "ACCOUNT_ALREADY_HAS_COMPANY",
        "이미 활성 회사에 소속된 계정입니다.",
    ),
}
