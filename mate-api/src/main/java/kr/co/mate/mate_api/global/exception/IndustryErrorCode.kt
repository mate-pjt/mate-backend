package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/**
 * 업종 마스터 도메인 규칙을 위반했을 때 사용하는 에러 코드다.
 *
 * 공통 request 형식 오류가 아니라 업종 코드, 업종명, Mate 대분류 코드처럼
 * 업종 마스터 저장 규칙에 묶인 값이 잘못된 경우에 사용한다.
 */
enum class IndustryErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_INDUSTRY_CODE(HttpStatus.BAD_REQUEST, "I001", "업종 코드가 올바르지 않습니다."),
    INVALID_INDUSTRY_NAME(HttpStatus.BAD_REQUEST, "I002", "업종명이 올바르지 않습니다."),
    INVALID_INDUSTRY_CATEGORY_CODE(HttpStatus.BAD_REQUEST, "I003", "업종 대분류 코드가 올바르지 않습니다."),
}
