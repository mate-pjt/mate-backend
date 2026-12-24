package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

enum class CompanyMembershipInvitationErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "CI001", "회사 초대를 찾을 수 없습니다."),
    PENDING_INVITATION_EXISTS(HttpStatus.CONFLICT, "CI002", "이 회사에서 해당 이메일로 보낸 초대가 이미 있습니다."),
    INVITATION_STATE_CONFLICT(HttpStatus.CONFLICT, "CI003", "회사 초대 상태가 요청과 충돌합니다."),
    STALE_INVITATION_VERSION(HttpStatus.CONFLICT, "CI004", "회사 초대가 이미 변경되었습니다."),
    INVALID_OR_PROCESSED_LINK(HttpStatus.BAD_REQUEST, "CI005", "유효하지 않거나 이미 처리된 초대 링크입니다."),
    GOOGLE_EMAIL_MISMATCH(HttpStatus.FORBIDDEN, "CI006", "초대받은 이메일의 Google 또는 네이버 계정으로 로그인해 주세요."),
    REPRESENTATIVE_INVITATION_FORBIDDEN(HttpStatus.FORBIDDEN, "CI007", "대표자 초대 권한이 없습니다."),
    REPRESENTATIVE_ALREADY_EXISTS(HttpStatus.CONFLICT, "CI008", "이미 대표자가 있는 회사에는 대표자를 초대할 수 없습니다."),
    INVALID_INVITATION_POSITION(HttpStatus.BAD_REQUEST, "CI009", "선택한 직급을 이 회사 초대에 사용할 수 없습니다."),
    SAME_COMPANY_REQUEST_EXISTS(HttpStatus.CONFLICT, "CI010", "이미 이 회사에 소속 신청이 있습니다. 신청 검토에서 처리해 주세요."),
    INVITED_ACCOUNT_AMBIGUOUS(HttpStatus.CONFLICT, "CI011", "이메일에 연결된 가입 계정을 안전하게 확인할 수 없습니다."),
    HANDOFF_REQUIRED(HttpStatus.UNAUTHORIZED, "CI012", "초대 확인을 다시 시작해 주세요."),
}
