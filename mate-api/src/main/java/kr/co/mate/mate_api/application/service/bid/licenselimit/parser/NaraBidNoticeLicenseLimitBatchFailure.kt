package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

/**
 * payload 전체를 파싱할 수 없을 때 사용하는 batch 실패 정보다.
 *
 * envelope가 깨졌거나 나라장터 응답 코드가 실패인 경우처럼 item 단위로 나눌 수 없는 오류를 표현한다.
 */
data class NaraBidNoticeLicenseLimitBatchFailure(
    val errorCode: NaraBidNoticeLicenseLimitParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
)
