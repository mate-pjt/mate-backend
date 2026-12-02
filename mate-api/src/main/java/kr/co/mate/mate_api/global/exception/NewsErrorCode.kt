package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 소식 글과 버전 충돌에 대해 본문·개인정보 없이 돌려주는 오류다. */
enum class NewsErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "NEWS001", "메이트 소식 입력이 유효하지 않습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "NEWS002", "볼 수 있는 메이트 소식을 찾을 수 없습니다."),
    REVISION_CONFLICT(HttpStatus.CONFLICT, "NEWS003", "글이 변경되었습니다. 다시 조회해 주세요."),
    NOT_PUBLISHED(HttpStatus.CONFLICT, "NEWS004", "발행되지 않은 글은 내릴 수 없습니다."),
}
