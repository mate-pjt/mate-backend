package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 인증 충돌의 선택 오류와 검토 중 변경 제한을 표현하는 공개 오류 계약이다. */
enum class CompanyMergeErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    CONFLICT_CHOICE_REQUIRED(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_CONFLICT_CHOICE_REQUIRED",
        "기존 회사를 이어 쓸지 새 인증 회사로 시작할지 선택해 주세요.",
    ),
    CONFLICT_CHOICE_NOT_ALLOWED(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_CONFLICT_CHOICE_NOT_ALLOWED",
        "현재 회사 상태에서는 선택한 인증 방식을 사용할 수 없습니다.",
    ),
    COMPANY_CHANGE_LOCKED(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_COMPANY_CHANGE_LOCKED",
        "회사 인증 충돌을 검토하는 동안 회사 정보를 변경할 수 없습니다.",
    ),
    CASE_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "COMPANY_MERGE_CASE_NOT_FOUND",
        "회사 합치기 검토를 찾을 수 없습니다.",
    ),
    REVIEW_FORBIDDEN(
        HttpStatus.FORBIDDEN,
        "COMPANY_MERGE_REVIEW_FORBIDDEN",
        "회사 합치기 검토를 처리할 권한이 없습니다.",
    ),
    CONTACT_FORBIDDEN(
        HttpStatus.FORBIDDEN,
        "COMPANY_MERGE_CONTACT_FORBIDDEN",
        "이 회사 합치기 건에 이의제기나 문의를 접수할 수 없습니다.",
    ),
    CONTACT_REQUEST_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_CONTACT_REQUEST_CONFLICT",
        "같은 요청 키로 다른 이의제기나 문의를 접수할 수 없습니다.",
    ),
    DISPUTE_DECISION_REQUEST_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_DISPUTE_DECISION_REQUEST_CONFLICT",
        "같은 요청 키로 다른 운영 판정을 저장할 수 없습니다.",
    ),
    REVISION_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_REVISION_CONFLICT",
        "다른 사용자가 먼저 검토 내용을 변경했습니다. 최신 내용을 다시 확인해 주세요.",
    ),
    STATE_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_STATE_CONFLICT",
        "현재 회사 합치기 상태에서는 이 작업을 처리할 수 없습니다.",
    ),
    INVALID_REVIEW_DECISION(
        HttpStatus.BAD_REQUEST,
        "COMPANY_MERGE_INVALID_REVIEW_DECISION",
        "구성원 검토 내용을 확인해 주세요.",
    ),
    REPRESENTATIVE_APPROVAL_REQUIRED(
        HttpStatus.CONFLICT,
        "COMPANY_MERGE_REPRESENTATIVE_APPROVAL_REQUIRED",
        "새 공동대표를 추가하려면 기존 대표자 한 명의 승인이 필요합니다.",
    ),
}
