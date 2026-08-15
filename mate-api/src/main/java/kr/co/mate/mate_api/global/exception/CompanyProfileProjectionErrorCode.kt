package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** report profile projection의 stale write와 source 상태 오류를 안전하게 표현한다. */
enum class CompanyProfileProjectionErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    SNAPSHOT_NOT_AUTHORITATIVE(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_REPORT_NOT_AUTHORITATIVE",
        "완료된 보고서 snapshot만 회사 프로필에 반영할 수 있습니다.",
    ),
    VERSION_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_PROJECTION_VERSION_CONFLICT",
        "회사 프로필 반영 상태가 변경되어 다시 시도해야 합니다.",
    ),
    PENDING_PROPOSAL_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_PENDING_PROPOSAL_CONFLICT",
        "회사 프로필 변경 제안 상태가 변경되어 다시 시도해야 합니다.",
    ),
    SOURCE_LIMIT_EXCEEDED(
        HttpStatus.CONFLICT,
        "COMPANY_PROFILE_PROJECTION_SOURCE_LIMIT_EXCEEDED",
        "회사별 보고서 관측 건수가 프로필 반영 허용 범위를 초과했습니다.",
    ),
}
