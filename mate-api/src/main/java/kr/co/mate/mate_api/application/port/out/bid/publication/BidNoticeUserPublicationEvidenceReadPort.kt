package kr.co.mate.mate_api.application.port.out.bid.publication

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/**
 * 종료된 나라장터 수집 작업이 공고별 실제 시도 기록을 남겼는지 원본 저장 상태에서 확인한다.
 *
 * 작업 전체의 종료 상태만으로 결과를 추측하지 않고, 요청한 수집 실행과 작업에 직접 연결된 공고별 최종 기록만 반환한다.
 * 같은 공고와 필수 수집 항목에 여러 기록이 있으면 실제 시도 시각이 가장 이른 한 건을 항상 같은 기준으로 선택한다.
 */
fun interface BidNoticeUserPublicationEvidenceReadPort {
    /**
     * 요청한 수집 실행과 작업에서 사용자 공개 여부에 반영할 수 있는 공고별 실제 시도 완료 기록을 조회한다.
     *
     * 아직 끝나지 않았거나 연결 근거가 부족한 시도, 삭제된 실행, 공개 조건과 무관한 공고 목록·개찰 결과 작업은
     * 정상적으로 빈 목록을 반환한다. 이미 종료된 작업을 다시 요청해도 현재 저장된 원본 근거를 다시 검증한다.
     *
     * @param collectionRunId 실제 시도 기록이 속한 서버 내부 나라장터 수집 실행 ID
     * @param operation 종료 처리 후 검증할 수집 작업
     * @return 공고와 필수 수집 항목별로 가장 이른 신뢰 가능한 시도 완료 기록. 없으면 빈 목록
     */
    fun findFacts(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): List<BidNoticeUserPublicationFact>
}
