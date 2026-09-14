package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 테스트 환경에서 외부 작업을 실행할 수 없음을 API 호출자에게 구분해 전달한다. */
enum class RuntimeFeatureErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    MANUAL_COLLECTION_DISABLED(HttpStatus.SERVICE_UNAVAILABLE, "RT001", "현재 환경에서는 외부 수집을 실행할 수 없습니다."),
}
