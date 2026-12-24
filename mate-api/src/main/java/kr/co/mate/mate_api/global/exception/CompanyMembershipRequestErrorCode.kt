package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 소속 신청 생성·조회·취소에서 예상 가능한 실패를 구분한다. */
enum class CompanyMembershipRequestErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "CR001", "회사 소속 신청을 찾을 수 없습니다."),
    PENDING_REQUEST_EXISTS(HttpStatus.CONFLICT, "CR002", "이미 승인 대기 중인 회사 소속 신청이 있습니다."),
    REQUEST_STATE_CONFLICT(HttpStatus.CONFLICT, "CR003", "회사 소속 신청 상태가 요청과 충돌합니다."),
    STALE_REQUEST_VERSION(HttpStatus.CONFLICT, "CR004", "회사 소속 신청이 이미 변경되었습니다."),
    GOOGLE_VERIFIED_EMAIL_REQUIRED(HttpStatus.CONFLICT, "CR005", "Google 또는 네이버 계정의 이메일이 필요합니다. 다시 로그인해 주세요."),
    INVALID_REQUEST_POSITION(HttpStatus.BAD_REQUEST, "CR006", "선택한 직급을 이 회사의 소속 신청에 사용할 수 없습니다."),
    REPRESENTATIVE_APPROVAL_FORBIDDEN(HttpStatus.FORBIDDEN, "CR007", "대표자 승인 권한이 없습니다."),
    REPRESENTATIVE_PROMOTION_FORBIDDEN(HttpStatus.BAD_REQUEST, "CR008", "일반 구성원 신청을 대표자로 변경해 승인할 수 없습니다."),
    REPRESENTATIVE_ALREADY_EXISTS(HttpStatus.CONFLICT, "CR009", "이미 회사에 대표자가 있습니다."),
}
