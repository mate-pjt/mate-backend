package kr.co.mate.mate_api.application.port.out.industry

/** Backfill cursor 후보를 조회하고 공고 잠금 뒤 최신 요구조건을 다시 확인한다. */
interface IndustryInclusionReconciliationSelectionPort {
    fun findCandidates(
        afterRequirementId: Long?,
        limit: Int,
    ): List<IndustryInclusionReconciliationCandidate>

    fun lockBidNotices(bidNoticeIds: Collection<Long>)

    fun findLatestCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate>
}

/** 요구조건이 어떤 공고와 면허제한 원문에서 파생됐는지 식별하는 cursor 후보다. */
data class IndustryInclusionReconciliationCandidate(
    val requirementId: Long,
    val sourcePayloadId: Long,
    val bidNoticeId: Long,
)
