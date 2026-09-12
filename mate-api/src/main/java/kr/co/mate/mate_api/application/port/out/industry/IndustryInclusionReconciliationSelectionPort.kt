package kr.co.mate.mate_api.application.port.out.industry

/** 현재 게시된 업종 제한의 요구조건 cursor를 조회하고 공고 잠금 뒤 게시 identity를 다시 확인한다. */
interface IndustryInclusionReconciliationSelectionPort {
    /**
     * 게시 전체 선택 원문을 포함하는 요구조건 cursor 후보를 읽는다.
     * @param afterRequirementId 제외할 마지막 요구조건 ID. NULL이면 처음부터 조회한다.
     * @param limit 반환할 최대 요구조건 수. 선택 원문 수는 이 제한에 포함하지 않는다.
     * @return 동일 조회 시점의 게시 identity와 전체 선택 집합을 가진 후보. 빈 목록은 다음 후보가 없음을 뜻한다.
     * 기록된 집합이나 요구조건 원문 연결이 손상되면 일부 원문만 반환하지 않고 거절한다.
     */
    fun findCandidates(
        afterRequirementId: Long?,
        limit: Int,
    ): List<IndustryInclusionReconciliationCandidate>

    /**
     * 이후 재조회·저장 동안 게시 교체가 겹치지 않도록 공고를 잠근다.
     * @param bidNoticeIds 같은 트랜잭션에서 갱신할 공고. 빈 집합은 아무 작업도 하지 않는다.
     */
    fun lockBidNotices(bidNoticeIds: Collection<Long>)

    /**
     * 잠금 전에 읽은 후보가 아직 같은 게시에 속하는지 확인한다.
     * @param requirementIds 비교할 후보 요구조건 집합
     * @return 현재 게시에 속하는 후보. 교체되어 더 이상 속하지 않는 후보는 포함하지 않는다.
     */
    fun findCurrentCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate>

    /**
     * cursor에 일부만 포함됐어도 게시 전체 선택 원문의 요구조건을 확장한다.
     * @param bidNoticeIds 현재 트랜잭션에서 잠근 공고 집합
     * @return 선택 원문들의 전체 요구조건과 게시 identity. 손상된 원문 연결은 거절한다.
     */
    fun findCurrentSourceRequirements(bidNoticeIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate>
}

/** 요구조건과 잠금 전후 동일성을 확인할 expected 게시 checkpoint를 함께 보관하는 cursor 후보다. */
data class IndustryInclusionReconciliationCandidate(
    val requirementId: Long,
    val sourcePayloadId: Long,
    val bidNoticeId: Long,
    val collectionRunId: Long,
    val finalIndustryFingerprint: String?,
    /** 요구조건 자체의 원문과 달리, 게시 전체를 식별하는 대표 원문이다. */
    val publicationSourcePayloadId: Long = sourcePayloadId,
    /** NULL은 선택 집합을 기록하지 않은 과거 게시다. */
    val selectedSourceCount: Int? = null,
    val selectedSourcePayloadIds: Set<Long> = setOf(publicationSourcePayloadId),
)
