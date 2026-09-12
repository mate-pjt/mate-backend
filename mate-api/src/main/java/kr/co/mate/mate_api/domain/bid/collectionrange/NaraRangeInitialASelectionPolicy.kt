package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/** 이번 BASE 대상의 worker 결과와 실제 A 적용 판정이다. null은 아직 확인되지 않은 값이다. */
data class NaraRangeInitialASelectionFact(
    val noticeId: Long,
    val baseJobStatus: NaraSourcePayloadJobStatus?,
    val baseExternalFailure: Boolean,
    val applicable: Boolean?,
    val acquisitionStatus: BidNoticeAValueAcquisitionStatus?,
)

/** A 호출 대상과 정상 제외할 수 없는 공고 수를 분리한 선택 결과다. */
data class NaraRangeInitialASelection(
    val selectedNoticeIds: Set<Long>,
    val blockedCount: Int,
)

/** BASE 정상 확정 뒤 명시 적용인 공고만 A 대상으로 고르며 실패·미확인은 정상 제외와 구별한다. */
object NaraRangeInitialASelectionPolicy {
    /**
     * 미종료 BASE가 하나라도 있으면 A snapshot을 아직 확정하지 않는다.
     * @param facts 이번 BASE target의 worker 결과와 현재 A 적용 판정이다. 공고 집합 검산은 호출자가 소유한다.
     * @return null은 대기, 완료된 선택의 blockedCount는 실패/판정 불명 수다. NOT_APPLICABLE만 정상 제외다.
     */
    fun select(facts: List<NaraRangeInitialASelectionFact>): NaraRangeInitialASelection? {
        val pending =
            setOf(NaraSourcePayloadJobStatus.RECEIVED, NaraSourcePayloadJobStatus.PROCESSING, NaraSourcePayloadJobStatus.RETRY_WAIT)
        if (facts.any { it.baseJobStatus in pending || (it.baseJobStatus == null && !it.baseExternalFailure) }) return null
        val selected =
            facts
                .filter {
                    it.baseJobStatus == NaraSourcePayloadJobStatus.PROCESSED &&
                        !it.baseExternalFailure &&
                        it.applicable == true &&
                        it.acquisitionStatus != null &&
                        it.acquisitionStatus !in
                        setOf(
                            BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
                            BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN,
                        )
                }.map { it.noticeId }
                .toSet()
        val excluded =
            facts.count {
                it.baseJobStatus == NaraSourcePayloadJobStatus.PROCESSED &&
                    !it.baseExternalFailure &&
                    it.applicable == false &&
                    it.acquisitionStatus == BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE
            }
        return NaraRangeInitialASelection(selected, facts.size - selected.size - excluded)
    }
}
