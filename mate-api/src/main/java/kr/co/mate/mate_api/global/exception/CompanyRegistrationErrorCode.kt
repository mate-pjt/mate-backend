package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 등록 payload 멱등성과 주력업종 확인 충돌을 나타내는 공개 오류 계약이다. */
enum class CompanyRegistrationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    COMPANY_ALREADY_EXISTS(
        HttpStatus.CONFLICT,
        "COMPANY_ALREADY_EXISTS",
        "이미 등록된 사업자 정보입니다.",
    ),
    BUSINESS_CLOSED(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_BUSINESS_CLOSED",
        "폐업한 사업자예요. 새 번호로 조회해 주세요.",
    ),
    SIGNUP_PROFILE_NOT_READY(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_SIGNUP_PROFILE_NOT_READY",
        "회사 정보 확인이 아직 완료되지 않았습니다.",
    ),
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
    INDUSTRY_LIMIT_EXCEEDED(
        HttpStatus.BAD_REQUEST,
        "COMPANY_REGISTRATION_INDUSTRY_LIMIT_EXCEEDED",
        "기존 업종과 새로 선택한 업종을 합쳐 최대 100개까지 등록할 수 있습니다.",
    ),
    REGISTRATION_CHOICES_MUTUALLY_EXCLUSIVE(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_CHOICES_MUTUALLY_EXCLUSIVE",
        "기존 회사 처리와 사업자번호 정정을 동시에 선택할 수 없습니다.",
    ),
    BUSINESS_NUMBER_CORRECTION_CHOICE_REQUIRED(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_BUSINESS_NUMBER_CORRECTION_CHOICE_REQUIRED",
        "현재 회사의 사업자번호를 바로잡을지 확인해 주세요.",
    ),
    BUSINESS_NUMBER_CORRECTION_CHOICE_NOT_ALLOWED(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_BUSINESS_NUMBER_CORRECTION_CHOICE_NOT_ALLOWED",
        "현재 등록 요청에는 사업자번호 정정 선택을 적용할 수 없습니다.",
    ),
    BUSINESS_NUMBER_CORRECTION_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_BUSINESS_NUMBER_CORRECTION_CONFLICT",
        "현재 회사의 사업자번호를 바로잡을 수 없습니다.",
    ),
}
