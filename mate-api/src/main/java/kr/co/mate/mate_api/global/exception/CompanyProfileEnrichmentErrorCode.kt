package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 프로필 보강 run의 공개 요청 충돌과 조회 경계를 표현한다. */
enum class CompanyProfileEnrichmentErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    IDEMPOTENCY_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_ENRICHMENT_IDEMPOTENCY_CONFLICT",
        "같은 요청 키가 다른 회사 프로필 보강 요청에 사용되었습니다.",
    ),
    RUN_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "COMPANY_PROFILE_ENRICHMENT_RUN_NOT_FOUND",
        "회사 프로필 보강 실행을 찾을 수 없습니다.",
    ),
    STATE_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_ENRICHMENT_STATE_CONFLICT",
        "회사 프로필 보강 상태가 변경되어 다시 시도해야 합니다.",
    ),
}
