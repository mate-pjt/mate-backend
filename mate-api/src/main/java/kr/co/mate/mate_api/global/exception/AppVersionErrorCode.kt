package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 관리자가 저장하려는 앱 버전 값이 형식이나 최소·최신 순서 규칙에 맞지 않을 때 돌려주는 오류다. */
enum class AppVersionErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_VERSION_FORMAT(HttpStatus.BAD_REQUEST, "APV001", "버전은 숫자 1~3마디(예: 1.2.0)여야 합니다."),
    MINIMUM_ABOVE_LATEST(HttpStatus.BAD_REQUEST, "APV002", "최소 지원 버전은 최신 버전보다 높을 수 없습니다."),
}
