package kr.co.mate.mate_api.domain.industry.entity.enums

/**
 * 업종 마스터 원문 snapshot의 처리 상태다.
 *
 * ingest 호환 응답이다. 공통 Job의 PROCESSING/RETRY_WAIT는 접수 응답에서 RECEIVED로 표시한다.
 */
enum class IndustrySourcePayloadStatus {
    /** 원문 snapshot이 저장됐지만 아직 정규화 결과가 확정되지 않은 상태다. */
    RECEIVED,

    /** 원문 snapshot 파싱과 업종 마스터 저장이 정상 완료된 상태다. */
    PROCESSED,

    /** 기본 정보 일부를 저장했거나 정상 항목이 있으나 오류 항목이 남아 있다. */
    PARTIALLY_PROCESSED,

    /** 원문 envelope, 필수 업종 필드, 저장 처리 중 오류로 정규화에 실패한 상태다. */
    FAILED,
}
