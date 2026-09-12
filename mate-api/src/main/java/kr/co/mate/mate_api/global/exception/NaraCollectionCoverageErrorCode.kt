package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 실행의 완료 증거 입력과 멱등성 충돌을 공개된 HTTP 오류로 표현한다. */
enum class NaraCollectionCoverageErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    INVALID_PLAN(HttpStatus.BAD_REQUEST, "NCC001", "수집 완료 증거 계획의 버전, 그룹, 기간 또는 페이지 크기가 올바르지 않습니다."),
    CONTRACT_CONFLICT(HttpStatus.CONFLICT, "NCC002", "같은 실행 키의 수집 계획은 변경할 수 없습니다."),
    PAGE_CONFLICT(HttpStatus.CONFLICT, "NCC003", "이미 접수한 페이지 원문은 변경하거나 다른 요청 키로 바꿀 수 없습니다."),
    INCOMPLETE_EVIDENCE(HttpStatus.CONFLICT, "NCC004", "수집 페이지 또는 정상 저장 완료 근거가 아직 부족합니다."),
    INVALID_EVIDENCE(HttpStatus.CONFLICT, "NCC005", "수집 완료 근거가 유효하지 않습니다. 실행 실패를 보고하고 새 실행으로 재수집해야 합니다."),
    PAYLOAD_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "NCC006", "수집 증거 원문이 허용된 크기, 깊이 또는 노드 수를 초과했습니다."),
    INVALID_QUERY(HttpStatus.BAD_REQUEST, "NCC007", "조회 날짜는 2000~9998년 범위에서 시작일부터 종료일까지 최대 93일이어야 합니다."),
    QUERY_LIMIT_EXCEEDED(HttpStatus.BAD_REQUEST, "NCC008", "조회 근거가 너무 많습니다. 날짜 범위나 업무 대상을 좁혀 다시 조회해 주세요."),
    SCOPE_CONFLICT(HttpStatus.CONFLICT, "NCC009", "같은 접수 식별자의 관리 범위는 변경할 수 없습니다."),
}
