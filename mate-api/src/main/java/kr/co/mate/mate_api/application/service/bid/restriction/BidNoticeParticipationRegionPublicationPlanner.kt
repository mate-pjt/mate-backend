package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import org.springframework.stereotype.Component

/** 참가가능지역 completion 근거를 첫 저장 전에 검증된 current publication 계획으로 고정한다. */
@Component
class BidNoticeParticipationRegionPublicationPlanner(
    private val transitionPolicy: BidNoticeRestrictionTransitionPolicy,
) {
    fun plan(input: BidNoticeParticipationRegionCompletionInput): BidNoticeParticipationRegionCompletionPlan {
        input.validate()
        val eligibleNoticeIds = input.runNoticeIds - input.staleNoticeIds
        val transitions =
            transitionPolicy.decide(
                BidNoticeRestrictionCompletionEvidence(
                    runNoticeIds = eligibleNoticeIds,
                    confirmedHasRowsNoticeIds =
                        input.itemsByNoticeId
                            .filterValues { it.isNotEmpty() }
                            .keys
                            .intersect(eligibleNoticeIds),
                    identifiedFailureNoticeIds = input.identifiedFailureNoticeIds.intersect(eligibleNoticeIds),
                    hasUnidentifiedFailure = input.hasUnidentifiedFailure,
                    unknownNoticeIds = input.unknownNoticeIds.intersect(eligibleNoticeIds),
                    publishedStates = input.publishedStates.filterKeys { it in eligibleNoticeIds },
                ),
            )
        val plannedItems =
            transitions
                .filter { it.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS }
                .associate { transition ->
                    val items =
                        input.itemsByNoticeId
                            .getValue(transition.bidNoticeId)
                            .groupBy(BidNoticeParticipationRegionItem::semanticIdentity)
                            .map { (identity, duplicates) ->
                                require(duplicates.distinct().size == 1) {
                                    "같은 참가가능지역 semantic identity가 서로 다른 사실을 가리킵니다. identity=$identity"
                                }
                                duplicates.first()
                            }.sortedWith(
                                compareBy<BidNoticeParticipationRegionItem>(
                                    { it.limitSequenceNo == null },
                                    { it.limitSequenceNo },
                                    { it.rawRegionName },
                                    { it.sourcePayloadId },
                                ),
                            ).mapIndexed { index, item -> item.copy(displayOrder = index + 1) }
                    transition.bidNoticeId to items
                }

        val attemptErrors =
            transitions
                .filter {
                    it.currentAttemptStatus == BidNoticeEnrichmentStatus.FETCH_FAILED ||
                        it.currentAttemptStatus == BidNoticeEnrichmentStatus.UNKNOWN
                }.associate { transition ->
                    transition.bidNoticeId to
                        (
                            input.errorMessages[transition.bidNoticeId]
                                ?: when (transition.currentAttemptStatus) {
                                    BidNoticeEnrichmentStatus.FETCH_FAILED ->
                                        "참가가능지역 수집 실패로 마지막 정상 결과를 보존했습니다."
                                    BidNoticeEnrichmentStatus.UNKNOWN ->
                                        "참가가능지역 결과를 확정할 수 없어 마지막 정상 결과를 보존했습니다."
                                    else -> error("오류 메시지가 필요하지 않은 상태입니다.")
                                }
                        )
                }

        return BidNoticeParticipationRegionCompletionPlan(
            collectionRunId = input.collectionRunId,
            transitions = transitions,
            itemsByNoticeId = plannedItems,
            errorMessages = attemptErrors,
            staleNoticeIds = input.staleNoticeIds.sorted(),
        ).also { it.validate() }
    }

    private fun BidNoticeParticipationRegionCompletionInput.validate() {
        require(collectionRunId > 0) { "수집 실행 ID는 양수여야 합니다." }
        require(runNoticeIds.all { it > 0 }) { "수집 공고 ID는 양수여야 합니다." }
        require(staleNoticeIds.all { it in runNoticeIds }) { "stale 공고는 수집 공고에 포함되어야 합니다." }
        require(itemsByNoticeId.keys.all { it in runNoticeIds }) { "참가가능지역 row 공고는 수집 공고에 포함되어야 합니다." }
        require(itemsByNoticeId.values.all { it.isNotEmpty() }) {
            "참가가능지역 row map에는 빈 공고 항목을 둘 수 없습니다."
        }
        require(itemsByNoticeId.all { (bidNoticeId, items) -> items.all { it.bidNoticeId == bidNoticeId } }) {
            "참가가능지역 map key와 row 공고 ID가 일치해야 합니다."
        }
        require(identifiedFailureNoticeIds.all { it in runNoticeIds }) { "실패 공고는 수집 공고에 포함되어야 합니다." }
        require(unknownNoticeIds.all { it in runNoticeIds }) { "미확정 공고는 수집 공고에 포함되어야 합니다." }
        require(!hasUnidentifiedFailure || unknownNoticeIds.isEmpty()) {
            "전체 실패 근거와 판단 불가 근거를 동시에 적용할 수 없습니다."
        }
        require(publishedStates.keys.all { it in runNoticeIds }) {
            "이전 공식 상태는 수집 공고에 포함된 공고만 전달할 수 있습니다."
        }
        require(errorMessages.all { (bidNoticeId, message) -> bidNoticeId in runNoticeIds && message.isNotBlank() }) {
            "시도 오류 메시지는 수집 공고에 속하고 비어 있지 않아야 합니다."
        }
        itemsByNoticeId.values.flatten().forEach(BidNoticeParticipationRegionItem::validate)
    }

    private fun BidNoticeParticipationRegionCompletionPlan.validate() {
        val transitionIds = transitions.map(BidNoticeRestrictionTransition::bidNoticeId)
        require(transitionIds == transitionIds.sorted()) { "저장 계획은 공고 ID 오름차순이어야 합니다." }
        require(transitionIds.distinct().size == transitionIds.size) { "공고별 저장 계획은 하나여야 합니다." }
        transitions.forEach { transition ->
            val itemCount = itemsByNoticeId[transition.bidNoticeId].orEmpty().size
            if (transition.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS) {
                require(itemCount > 0) { "HAS_ROWS 계획에는 참가가능지역 row가 필요합니다." }
            } else {
                require(itemCount == 0) { "HAS_ROWS 이외 계획에는 참가가능지역 row를 저장할 수 없습니다." }
            }
        }
        val preserveNoticeIds =
            transitions
                .filter {
                    it.currentAttemptStatus == BidNoticeEnrichmentStatus.FETCH_FAILED ||
                        it.currentAttemptStatus == BidNoticeEnrichmentStatus.UNKNOWN
                }.map { it.bidNoticeId }
                .toSet()
        require(errorMessages.keys == preserveNoticeIds && errorMessages.values.all(String::isNotBlank)) {
            "실패·미확정 저장 계획에는 공고별 오류 메시지가 필요합니다."
        }
    }
}

/** 한 지역 제한 completion에서 잠금과 source 검증을 마친 전체 근거다. */
data class BidNoticeParticipationRegionCompletionInput(
    val collectionRunId: Long,
    val runNoticeIds: Set<Long>,
    val itemsByNoticeId: Map<Long, List<BidNoticeParticipationRegionItem>>,
    val identifiedFailureNoticeIds: Set<Long>,
    val hasUnidentifiedFailure: Boolean,
    val unknownNoticeIds: Set<Long>,
    val publishedStates: Map<Long, BidNoticeRestrictionPublishedState>,
    val errorMessages: Map<Long, String>,
    val staleNoticeIds: Set<Long>,
)

/** current publication에 복사할 참가가능지역 한 행이다. */
data class BidNoticeParticipationRegionItem(
    val bidNoticeId: Long,
    val regionId: Long?,
    val sourcePayloadId: Long,
    val rawRegionName: String,
    val normalizedRegionName: String?,
    val mappingStatus: BidNoticeParticipationRegionMappingStatus,
    val limitSequenceNo: Int?,
    val displayOrder: Int = 0,
) {
    internal fun semanticIdentity(): Pair<Int?, String> = limitSequenceNo to rawRegionName

    internal fun validate() {
        require(bidNoticeId > 0 && sourcePayloadId > 0) { "참가가능지역 source 참조는 양수여야 합니다." }
        require(regionId == null || regionId > 0) { "참가가능지역 마스터 ID는 양수여야 합니다." }
        require(rawRegionName.isNotBlank()) { "참가가능지역 원문명은 비어 있을 수 없습니다." }
        require(normalizedRegionName == null || normalizedRegionName.isNotBlank()) { "정규화 지역명은 공백일 수 없습니다." }
        require(limitSequenceNo == null || limitSequenceNo > 0) { "참가가능지역 제한 순번은 양수여야 합니다." }
    }
}

/** 저장 collaborator가 한 transaction에서 적용할 검증 완료 계획이다. */
data class BidNoticeParticipationRegionCompletionPlan(
    val collectionRunId: Long,
    val transitions: List<BidNoticeRestrictionTransition>,
    val itemsByNoticeId: Map<Long, List<BidNoticeParticipationRegionItem>>,
    val errorMessages: Map<Long, String>,
    val staleNoticeIds: List<Long>,
)
