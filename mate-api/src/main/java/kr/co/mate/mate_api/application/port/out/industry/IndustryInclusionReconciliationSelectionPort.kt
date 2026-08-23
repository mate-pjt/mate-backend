package kr.co.mate.mate_api.application.port.out.industry

/** 현재 게시된 업종 제한의 요구조건 cursor를 조회하고 공고 잠금 뒤 게시 identity를 다시 확인한다. */
interface IndustryInclusionReconciliationSelectionPort {
    fun findCandidates(
        afterRequirementId: Long?,
        limit: Int,
    ): List<IndustryInclusionReconciliationCandidate>

    fun lockBidNotices(bidNoticeIds: Collection<Long>)

    fun findCurrentCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate>

    fun findCurrentSourceRequirements(bidNoticeIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate>
}

/** 요구조건과 잠금 전후 동일성을 확인할 expected 게시 checkpoint를 함께 보관하는 cursor 후보다. */
data class IndustryInclusionReconciliationCandidate(
    val requirementId: Long,
    val sourcePayloadId: Long,
    val bidNoticeId: Long,
    val collectionRunId: Long,
    val finalIndustryFingerprint: String?,
)
