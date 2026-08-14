package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 등록 제안의 소유권 masking과 stale snapshot 충돌을 구분하는 안전한 오류 계약이다. */
enum class CompanyRegistrationProposalErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "COMPANY_REGISTRATION_PROPOSAL_NOT_FOUND",
        "회사 등록 제안을 찾을 수 없습니다.",
    ),
    NOT_READY(
        HttpStatus.CONFLICT,
        "COMPANY_REGISTRATION_PROPOSAL_NOT_READY",
        "현재 확정할 수 있는 회사 등록 제안이 아닙니다.",
    ),
}
