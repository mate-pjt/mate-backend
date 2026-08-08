package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

enum class CompanyMembershipErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    COMPANY_MEMBERSHIP_NOT_ACTIVE(
        HttpStatus.CONFLICT,
        "CM001",
        "활성 상태의 회사 소속만 변경할 수 있습니다.",
    ),
    COMPANY_MEMBERSHIP_STATE_CONFLICT(
        HttpStatus.CONFLICT,
        "CM002",
        "회사 소속 상태가 요청과 충돌합니다.",
    ),
    COMPANY_MEMBERSHIP_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "CM003",
        "회사 소속을 찾을 수 없습니다.",
    ),
    ACTIVE_COMPANY_MEMBERSHIP_EXISTS(
        HttpStatus.CONFLICT,
        "CM004",
        "계정에 이미 활성 회사 소속이 있습니다.",
    ),
    COMPANY_ROLE_FORBIDDEN(
        HttpStatus.FORBIDDEN,
        "CM005",
        "요청한 회사 역할 권한이 없습니다.",
    ),
    LAST_ADMIN_REQUIRED(
        HttpStatus.CONFLICT,
        "CM006",
        "마지막 활성 관리자는 강등하거나 소속을 종료할 수 없습니다.",
    ),
    SELF_REMOVE_FORBIDDEN(
        HttpStatus.CONFLICT,
        "CM007",
        "자신의 회사 소속은 제거할 수 없습니다. 탈퇴를 사용해야 합니다.",
    ),
}
