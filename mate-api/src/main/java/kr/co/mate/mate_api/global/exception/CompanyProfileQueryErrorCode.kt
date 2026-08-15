package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 profile 조회의 시점·기간 입력과 bounded read 위반을 표현한다. */
enum class CompanyProfileQueryErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    FUTURE_AS_OF(
        HttpStatus.BAD_REQUEST,
        "COMPANY_PROFILE_QUERY_FUTURE_AS_OF",
        "미래 시점의 회사 프로필은 조회할 수 없습니다.",
    ),
    INVALID_PERFORMANCE_YEAR_RANGE(
        HttpStatus.BAD_REQUEST,
        "COMPANY_PROFILE_QUERY_INVALID_PERFORMANCE_YEAR_RANGE",
        "공공조달 공사실적 조회 연도 범위가 올바르지 않습니다.",
    ),
    RESULT_LIMIT_EXCEEDED(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "COMPANY_PROFILE_QUERY_RESULT_LIMIT_EXCEEDED",
        "회사 프로필 조회 결과가 허용 범위를 초과했습니다.",
    ),
}
