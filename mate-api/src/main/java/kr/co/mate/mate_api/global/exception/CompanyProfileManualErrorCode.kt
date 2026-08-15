package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 profile 수기 입력·identity·version 충돌을 공개 HTTP 상태로 표현한다. */
enum class CompanyProfileManualErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_CAPABILITY_INPUT(HttpStatus.BAD_REQUEST, "COMPANY_PROFILE_MANUAL_INVALID_CAPABILITY", "시공능력평가 입력값이 올바르지 않습니다."),
    INVALID_CERTIFICATION_INPUT(HttpStatus.BAD_REQUEST, "COMPANY_PROFILE_MANUAL_INVALID_CERTIFICATION", "기업 인증 입력값이 올바르지 않습니다."),
    INDUSTRY_NOT_FOUND(HttpStatus.NOT_FOUND, "COMPANY_PROFILE_MANUAL_INDUSTRY_NOT_FOUND", "사용 가능한 업종을 찾을 수 없습니다."),
    CAPABILITY_NOT_FOUND(HttpStatus.NOT_FOUND, "CONSTRUCTION_CAPABILITY_NOT_FOUND", "시공능력평가 항목을 찾을 수 없습니다."),
    CAPABILITY_DUPLICATE(HttpStatus.CONFLICT, "COMPANY_PROFILE_MANUAL_CAPABILITY_DUPLICATE", "같은 시공능력평가 항목이 이미 있습니다."),
    CAPABILITY_VERSION_CONFLICT(HttpStatus.CONFLICT, "CONSTRUCTION_CAPABILITY_VERSION_CONFLICT", "시공능력평가 항목이 다른 요청으로 변경되었습니다."),
    CERTIFICATION_VERSION_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_MANUAL_CERTIFICATION_VERSION_CONFLICT",
        "기업 인증 항목이 다른 요청으로 변경되었습니다.",
    ),
}
