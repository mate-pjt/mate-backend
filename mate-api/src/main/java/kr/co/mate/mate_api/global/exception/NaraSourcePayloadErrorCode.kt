package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/**
 * 나라장터 원문 JSON 접수와 공통 처리 Job의 도메인 규칙을 위반했을 때 사용하는 오류 코드다.
 */
enum class NaraSourcePayloadErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED(
        HttpStatus.CONFLICT,
        "NSP001",
        "삭제된 나라장터 원문 처리 Job의 requestKey는 재사용할 수 없습니다.",
    ),
}
