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
    INVALID_INDUSTRY_SYNC_CONTRACT(HttpStatus.BAD_REQUEST, "I004", "업종 수집 요청 형식이 올바르지 않습니다."),
    INDUSTRY_SYNC_RUN_NOT_FOUND(HttpStatus.NOT_FOUND, "I005", "업종 수집 회차가 없습니다."),
    INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "I006", "업종 수집 요청이 기존 근거와 충돌합니다."),
    INDUSTRY_SOURCE_PAYLOAD_NOT_FOUND(HttpStatus.NOT_FOUND, "I007", "업종 원문이 없습니다."),
    INDUSTRY_PROCESSING_ATTEMPT_NOT_FOUND(HttpStatus.NOT_FOUND, "I008", "해당 원문의 처리 시도가 없습니다."),
    INDUSTRY_REPROCESS_CONFLICT(HttpStatus.CONFLICT, "I009", "업종 재처리 요청이 현재 시도와 충돌합니다."),
    INDUSTRY_REPROCESS_NOT_ALLOWED(HttpStatus.CONFLICT, "I010", "업종 원문을 재처리할 수 없는 상태입니다."),
    INDUSTRY_SYNC_REVISION_CONFLICT(HttpStatus.CONFLICT, "I011", "업종 수집 검산 입력이 변경되었습니다."),
    INDUSTRY_SYNC_BASELINE_CONFLICT(HttpStatus.CONFLICT, "I012", "업종 관계의 반영 기준 회차가 변경되었습니다."),
    INDUSTRY_LEGACY_BASELINE_UNVERIFIED(HttpStatus.CONFLICT, "I013", "과거 업종 원문의 미반영을 확인할 수 없습니다."),
    INDUSTRY_PROCESSING_HISTORY_INVALID(HttpStatus.CONFLICT, "I014", "업종 처리 이력이 올바르지 않습니다."),
}
