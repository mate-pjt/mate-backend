package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import org.springframework.stereotype.Component

/** 이번 수집의 정상 업종·실패·미확정 근거를 공고별 공식 결과 교체 또는 보존 계획으로 계산한다. */
@Component
class BidNoticeLicenseLimitPublicationPlanner(
    private val transitionPolicy: BidNoticeRestrictionTransitionPolicy,
    private val finalIndustryFingerprint: BidNoticeLicenseLimitFinalIndustryFingerprint,
) {
    /**
     * 선택된 정상 원문 집합을 게시할 행으로 고정하고 최근 진단·실행 집계를 별도로 전달한다.
     *
     * @param input 잠금과 원문 검증을 마친 공고별 관측 선택 및 게시할 전체 행
     * @return 게시 변경, 진단 변경, 실행 결과를 구분한 계획. 변경 없는 경로는 빈 집합이다.
     * @throws IllegalArgumentException 공고 범위, 행 식별자 또는 관측과 게시 집합이 다른 경우
     */
    fun plan(input: BidNoticeLicenseLimitCompletionInput): BidNoticeLicenseLimitCompletionPlan {
        input.validate()
        // 게시 변경만 전이 목록에 넣고, 시도 진단과 이번 실행 집계는 별도 계획으로 보존한다.
        val transitions =
            input.observations.successesByNoticeId.toSortedMap().map { (id, success) ->
                BidNoticeRestrictionTransition.publish(id, success.outcome)
            }
        val sourcePayloadIds =
            transitions
                .filter { it.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS }
                .associate { transition ->
                    transition.bidNoticeId to input.sourcePayloadIdByNoticeId.getValue(transition.bidNoticeId)
                }
        val industriesByNoticeId =
            transitions
                .filter { it.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS }
                .associate { transition ->
                    val industries =
                        input.finalIndustriesByNoticeId
                            .getValue(transition.bidNoticeId)
                            .groupBy(BidNoticeLicenseLimitFinalIndustry::industryKey)
                            .map { (industryKey, duplicates) ->
                                require(duplicates.distinct().size == 1) {
                                    "같은 최종 업종 key가 서로 다른 사실을 가리킵니다. industryKey=$industryKey"
                                }
                                duplicates.first()
                            }.sortedWith(
                                compareBy<BidNoticeLicenseLimitFinalIndustry>(
                                    BidNoticeLicenseLimitFinalIndustry::displayOrder,
                                    BidNoticeLicenseLimitFinalIndustry::industryKey,
                                ),
                            ).mapIndexed { index, item -> item.copy(displayOrder = index + 1) }
                    transition.bidNoticeId to industries
                }
        val finalFingerprints = industriesByNoticeId.mapValues { (_, industries) -> finalIndustryFingerprint.calculate(industries) }
        val attemptErrors =
            input.observations.diagnosticsByNoticeId
                .filterValues { it.status == BidNoticeEnrichmentStatus.FETCH_FAILED || it.status == BidNoticeEnrichmentStatus.UNKNOWN }
                .mapValues { (id, diagnostic) ->
                    input.errorMessages[id] ?: if (diagnostic.status == BidNoticeEnrichmentStatus.FETCH_FAILED) {
                        "수집 또는 정규화 실패로 마지막 정상 결과를 보존했습니다."
                    } else {
                        "정상 응답 근거가 없어 마지막 정상 결과를 보존했습니다."
                    }
                }

        return BidNoticeLicenseLimitCompletionPlan(
            collectionRunId = input.collectionRunId,
            transitions = transitions,
            sourcePayloadIdByNoticeId = sourcePayloadIds,
            industriesByNoticeId = industriesByNoticeId,
            finalFingerprintByNoticeId = finalFingerprints,
            errorMessages = attemptErrors,
            staleNoticeIds = input.staleNoticeIds.sorted(),
            observations = input.observations,
        ).also { it.validate() }
    }

    private fun BidNoticeLicenseLimitCompletionInput.validate() {
        require(collectionRunId > 0) { "수집 실행 ID는 양수여야 합니다." }
        require(runNoticeIds.all { it > 0 }) { "수집 공고 ID는 양수여야 합니다." }
        require(staleNoticeIds.all { it in runNoticeIds }) { "stale 공고는 수집 공고에 포함되어야 합니다." }
        require(sourcePayloadIdByNoticeId.keys.all { it in runNoticeIds }) { "source payload 공고는 수집 공고에 포함되어야 합니다." }
        require(sourcePayloadIdByNoticeId.values.all { it > 0 }) { "source payload ID는 양수여야 합니다." }
        require(finalIndustriesByNoticeId.keys.all { it in runNoticeIds }) { "최종 업종 공고는 수집 공고에 포함되어야 합니다." }
        require(finalIndustriesByNoticeId.values.all { it.isNotEmpty() }) { "최종 업종 map에는 빈 공고 항목을 둘 수 없습니다." }
        require(sourcePayloadIdByNoticeId.keys == finalIndustriesByNoticeId.keys) {
            "canonical source와 최종 업종 공고 집합이 일치해야 합니다."
        }
        require(identifiedFailureNoticeIds.all { it in runNoticeIds }) { "실패 공고는 수집 공고에 포함되어야 합니다." }
        require(unknownNoticeIds.all { it in runNoticeIds }) { "미확정 공고는 수집 공고에 포함되어야 합니다." }
        require(publishedStates.keys.all { it in runNoticeIds }) { "이전 공식 상태는 수집 공고에 포함되어야 합니다." }
        require(errorMessages.all { (id, message) -> id in runNoticeIds && message.isNotBlank() }) {
            "시도 오류는 수집 공고에 속하고 비어 있지 않아야 합니다."
        }
        finalIndustriesByNoticeId.values.flatten().forEach(BidNoticeLicenseLimitFinalIndustry::validate)
    }

    private fun BidNoticeLicenseLimitCompletionPlan.validate() {
        require(collectionRunId > 0) { "업종 publication run ID는 양수여야 합니다." }
        val transitionIds = transitions.map(BidNoticeRestrictionTransition::bidNoticeId)
        require(transitionIds == transitionIds.sorted() && transitionIds.distinct().size == transitionIds.size) {
            "업종 publication 계획은 공고 ID 오름차순의 유일한 계획이어야 합니다."
        }
        require(staleNoticeIds.none { it in transitionIds }) { "stale 공고에는 저장 계획을 만들 수 없습니다." }
        val hasRowsIds =
            transitions.filter { it.currentAttemptStatus == BidNoticeEnrichmentStatus.HAS_ROWS }.map { it.bidNoticeId }.toSet()
        require(sourcePayloadIdByNoticeId.keys == hasRowsIds) { "HAS_ROWS와 canonical source 공고 집합이 일치해야 합니다." }
        require(industriesByNoticeId.keys == hasRowsIds && industriesByNoticeId.values.all { it.isNotEmpty() }) {
            "HAS_ROWS와 non-empty final industry 공고 집합이 일치해야 합니다."
        }
        require(finalFingerprintByNoticeId.keys == hasRowsIds && finalFingerprintByNoticeId.values.all { it.length == 64 }) {
            "HAS_ROWS에는 SHA-256 최종 업종 fingerprint가 필요합니다."
        }
        val preserveIds =
            observations.diagnosticsByNoticeId
                .filterValues {
                    it.status == BidNoticeEnrichmentStatus.FETCH_FAILED || it.status == BidNoticeEnrichmentStatus.UNKNOWN
                }.keys
        require(errorMessages.keys == preserveIds && errorMessages.values.all(String::isNotBlank)) {
            "실패·미확정 진단에는 공고별 오류 메시지가 필요합니다."
        }
        require(observations.successesByNoticeId.keys == transitionIds.toSet()) { "선택 정상 관측과 게시 계획이 일치해야 합니다." }
    }

    private fun BidNoticeEnrichmentStatus.isPreserveAttempt(): Boolean =
        this == BidNoticeEnrichmentStatus.FETCH_FAILED || this == BidNoticeEnrichmentStatus.UNKNOWN
}

data class BidNoticeLicenseLimitCompletionInput(
    val collectionRunId: Long,
    val runNoticeIds: Set<Long>,
    val sourcePayloadIdByNoticeId: Map<Long, Long>,
    val finalIndustriesByNoticeId: Map<Long, List<BidNoticeLicenseLimitFinalIndustry>>,
    val identifiedFailureNoticeIds: Set<Long>,
    val hasUnidentifiedFailure: Boolean,
    val unknownNoticeIds: Set<Long>,
    val publishedStates: Map<Long, BidNoticeRestrictionPublishedState>,
    val errorMessages: Map<Long, String>,
    val staleNoticeIds: Set<Long>,
    val observations: BidNoticeRestrictionObservationSelection,
)

data class BidNoticeLicenseLimitCompletionPlan(
    val collectionRunId: Long,
    val transitions: List<BidNoticeRestrictionTransition>,
    val sourcePayloadIdByNoticeId: Map<Long, Long>,
    val industriesByNoticeId: Map<Long, List<BidNoticeLicenseLimitFinalIndustry>>,
    val finalFingerprintByNoticeId: Map<Long, String>,
    val errorMessages: Map<Long, String>,
    val staleNoticeIds: List<Long>,
    val observations: BidNoticeRestrictionObservationSelection,
)
