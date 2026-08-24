package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

enum class CompanyPositionErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    POSITION_NOT_FOUND(HttpStatus.NOT_FOUND, "CP001", "회사 직급을 찾을 수 없습니다."),
    ACTIVE_POSITION_NAME_CONFLICT(HttpStatus.CONFLICT, "CP002", "같은 이름의 활성 회사 직급이 이미 있습니다."),
    SYSTEM_POSITION_IMMUTABLE(HttpStatus.CONFLICT, "CP003", "대표자 시스템 직급은 변경하거나 삭제할 수 없습니다."),
    POSITION_IN_USE(HttpStatus.CONFLICT, "CP004", "사용 중인 회사 직급은 삭제할 수 없습니다."),
    STALE_POSITION_VERSION(HttpStatus.CONFLICT, "CP005", "회사 직급 정보가 이미 변경되었습니다."),
}
