package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 profile 변경 제안 조회·결정의 공개 오류 계약이다. */
enum class CompanyProfileProposalErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_QUERY(HttpStatus.BAD_REQUEST, "COMPANY_PROFILE_PROPOSAL_INVALID_QUERY", "변경 제안 조회 조건이 올바르지 않습니다."),
    INVALID_DECISION(HttpStatus.BAD_REQUEST, "COMPANY_PROFILE_PROPOSAL_INVALID_DECISION", "변경 제안 결정 요청이 올바르지 않습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "COMPANY_PROFILE_PROPOSAL_NOT_FOUND", "변경 제안을 찾을 수 없습니다."),
    CONFLICT(HttpStatus.CONFLICT, "COMPANY_PROFILE_PROPOSAL_CONFLICT", "변경 제안 상태가 다른 요청으로 변경되었습니다."),
    RESULT_LIMIT_EXCEEDED(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "COMPANY_PROFILE_PROPOSAL_RESULT_LIMIT_EXCEEDED",
        "변경 제안 조회 결과가 허용 범위를 초과했습니다.",
    ),
}
