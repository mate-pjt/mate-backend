package kr.co.mate.mate_api.domain.industry.entity.enums

/**
 * 업종 마스터 원문 snapshot의 처리 상태다.
 *
 * 업종 마스터는 공고 source payload처럼 별도 비동기 process API를 두지 않고,
 * ingest 요청 안에서 원문 저장과 정규화를 함께 처리하므로 1차 상태를 단순하게 유지한다.
 */
enum class IndustrySourcePayloadStatus {
    /** 원문 snapshot이 저장됐지만 아직 정규화 결과가 확정되지 않은 상태다. */
    RECEIVED,

    /** 원문 snapshot 파싱과 업종 마스터 저장이 정상 완료된 상태다. */
    PROCESSED,

    /** 원문 envelope, 필수 업종 필드, 저장 처리 중 오류로 정규화에 실패한 상태다. */
    FAILED,
}
