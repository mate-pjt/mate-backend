package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceObservationStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetOutcome
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SUMMARY_DISCOVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 이번 Run의 공식 업무 증거와 기술 실패를 구분해 예약된 recheck state를 수렴시킨다. */
@Component
class BidNoticeResultRecheckCompletionCoordinator(
    private val dsl: DSLContext,
    private val stateStore: BidNoticeResultRecheckStateStore,
) {
    fun apply(
        collectionRunId: Long,
        reservations: List<BidNoticeResultReservationRecord>,
        completedAt: OffsetDateTime,
    ) {
        val technicalFailures = findTechnicalFailures(collectionRunId)
        val noticeIds =
            (
                reservations.map(BidNoticeResultReservationRecord::noticeId) +
                    findDiscoveredNoticeIds(collectionRunId) +
                    technicalFailures.map(BidNoticeResultTechnicalFailure::noticeId)
            ).distinct()
                .sorted()
        val notices = stateStore.findNotices(noticeIds)
        val technicallyFailedTargetIds = technicalFailures.map(BidNoticeResultTechnicalFailure::targetId).toSet()
        stateStore.ensureResultStates(noticeIds, completedAt)
        val states = stateStore.findStates(reservations.map(BidNoticeResultReservationRecord::stateId))
        val failedRecheckContexts = findFailedRecheckContexts(technicalFailures)
        val reservedRecheckContexts = mutableSetOf<BidNoticeResultFailedRecheckContext>()
        reservations.forEach { reservation ->
            val state = required(states[reservation.stateId], "recheck state를 찾을 수 없습니다.")
            val notice = required(notices[reservation.noticeId], "recheck 공고 상태를 찾을 수 없습니다.")
            val recheckContext = state.toFailedRecheckContext()
            if (recheckContext != null) reservedRecheckContexts += recheckContext
            when {
                notice.unavailable -> stateStore.complete(state, completedAt)
                reservation.targetId in technicallyFailedTargetIds || recheckContext in failedRecheckContexts ->
                    stateStore.advance(state, completedAt)
                state.bidResultId == null -> applyDiscoveryState(collectionRunId, state, completedAt)
                else -> applyResultState(state, completedAt)
            }
        }
        rescheduleUnreservedDetailFailures(
            failedRecheckContexts - reservedRecheckContexts,
            notices,
            completedAt,
        )
    }

    /** 예약이 없던 상세 실패도 결과와 원천 종류에 맞는 정기 재확인 단계로 연결한다. */
    private fun rescheduleUnreservedDetailFailures(
        failures: Set<BidNoticeResultFailedRecheckContext>,
        notices: Map<Long, BidNoticeResultCompletionNotice>,
        completedAt: OffsetDateTime,
    ) {
        failures
            .filter { notices[it.noticeId]?.unavailable == false }
            .sortedWith(compareBy(BidNoticeResultFailedRecheckContext::resultId, { it.phase.name }))
            .forEach { failure ->
                stateStore.rescheduleAfterTechnicalFailure(failure.resultId, failure.phase, completedAt)
            }
    }

    private fun findFailedRecheckContexts(failures: List<BidNoticeResultTechnicalFailure>): Set<BidNoticeResultFailedRecheckContext> {
        val resultStatuses = findResultStatuses(failures.flatMap(BidNoticeResultTechnicalFailure::resultIds).distinct())
        return failures
            .asSequence()
            .filter { it.sourceOperation.targetStage == BidNoticeResultTargetStage.DETAIL }
            .flatMap { failure ->
                val phase = failure.sourceOperation.recheckPhase()
                failure.resultIds
                    .asSequence()
                    .filter { resultId -> phase.supports(required(resultStatuses[resultId], "기술 실패 result 상태가 없습니다.")) }
                    .map { resultId -> BidNoticeResultFailedRecheckContext(failure.noticeId, resultId, phase) }
            }.toSet()
    }

    private fun applyDiscoveryState(
        collectionRunId: Long,
        state: BidNoticeResultCompletionRecheckState,
        completedAt: OffsetDateTime,
    ) {
        val discovered =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
                    .where(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.COLLECTION_RUN_ID.eq(collectionRunId))
                    .and(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_NOTICE_ID.eq(state.bidNoticeId)),
            )
        if (discovered) stateStore.complete(state, completedAt) else stateStore.advance(state, completedAt)
    }

    private fun applyResultState(
        state: BidNoticeResultCompletionRecheckState,
        completedAt: OffsetDateTime,
    ) {
        when (state.resultStatus ?: persistenceError("result-level recheck state의 결과 상태가 없습니다.")) {
            BidNoticeResultStatus.AWARDED,
            BidNoticeResultStatus.REBID,
            -> stateStore.complete(state, completedAt)

            BidNoticeResultStatus.UNSUCCESSFUL -> {
                if (hasNormalRebidNoRows(state.bidResultId ?: persistenceError("result-level recheck state의 result ID가 없습니다."))) {
                    stateStore.complete(state, completedAt)
                } else {
                    stateStore.advance(state, completedAt)
                }
            }

            BidNoticeResultStatus.OPENED,
            BidNoticeResultStatus.AWARD_PENDING,
            -> {
                if (state.phase == BidNoticeResultRecheckPhase.OPENING_RESULT) {
                    stateStore.complete(state, completedAt)
                } else {
                    stateStore.advance(state, completedAt)
                }
            }

            BidNoticeResultStatus.NOT_PUBLISHED -> stateStore.advance(state, completedAt)
        }
    }

    /** 부분 item 실패도 공식 NO_ROWS로 취급하지 않고 해당 예약을 다음 고정 slot로 전진시킨다. */
    private fun findTechnicalFailures(collectionRunId: Long): List<BidNoticeResultTechnicalFailure> {
        val externalFailedTargetIds =
            dsl
                .select(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
                .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME.eq(BidNoticeResultTargetOutcome.EXTERNAL_FAILED.name))
                .fetch(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
                .filterNotNull()
        val failedJobTargetIds =
            dsl
                .select(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID)
                .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.isNotNull)
                .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(
                        NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name,
                        NaraSourcePayloadJobStatus.FAILED.name,
                    ),
                ).fetch(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID)
                .filterNotNull()
        val failedTargetIds = (externalFailedTargetIds + failedJobTargetIds).toSet()
        if (failedTargetIds.isEmpty()) return emptyList()
        val linkedResultIds =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID.`in`(failedTargetIds))
                .fetch { row ->
                    required(row[BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID], "실패 target-result target ID가 없습니다.") to
                        required(row[BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID], "실패 target-result result ID가 없습니다.")
                }.groupBy({ it.first }, { it.second })
        return dsl
            .select(
                BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
            ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.`in`(failedTargetIds))
            .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            .fetch { row ->
                val targetId = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "기술 실패 target ID가 없습니다.")
                BidNoticeResultTechnicalFailure(
                    targetId = targetId,
                    noticeId = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID], "기술 실패 공고 ID가 없습니다."),
                    sourceOperation = sourceOperation(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION]),
                    resultIds =
                        (listOfNotNull(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID]) + linkedResultIds[targetId].orEmpty())
                            .distinct()
                            .sorted(),
                )
            }
    }

    private fun findResultStatuses(resultIds: List<Long>): Map<Long, BidNoticeResultStatus> {
        if (resultIds.isEmpty()) return emptyMap()
        return dsl
            .select(BID_NOTICE_RESULTS.ID, BID_NOTICE_RESULTS.RESULT_STATUS)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.ID.`in`(resultIds))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .fetch { row ->
                required(row[BID_NOTICE_RESULTS.ID], "기술 실패 result ID가 없습니다.") to
                    enumValue<BidNoticeResultStatus>(row[BID_NOTICE_RESULTS.RESULT_STATUS], "기술 실패 result 상태")
            }.toMap()
    }

    private fun BidNoticeResultSourceOperation.recheckPhase(): BidNoticeResultRecheckPhase =
        if (semanticGroup == BidNoticeResultSemanticGroup.FINAL_AWARD) {
            BidNoticeResultRecheckPhase.FINAL_AWARD
        } else {
            BidNoticeResultRecheckPhase.OPENING_RESULT
        }

    private fun BidNoticeResultRecheckPhase.supports(status: BidNoticeResultStatus): Boolean =
        this == BidNoticeResultRecheckPhase.OPENING_RESULT || status in FINAL_AWARD_RESULT_STATUSES

    private fun BidNoticeResultCompletionRecheckState.toFailedRecheckContext(): BidNoticeResultFailedRecheckContext? =
        bidResultId?.let { BidNoticeResultFailedRecheckContext(bidNoticeId, it, phase) }

    private fun findDiscoveredNoticeIds(collectionRunId: Long): List<Long> =
        dsl
            .select(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_NOTICE_ID)
            .from(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
            .where(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.COLLECTION_RUN_ID.eq(collectionRunId))
            .orderBy(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_NOTICE_ID)
            .fetch(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.BID_NOTICE_ID)
            .filterNotNull()

    private fun hasNormalRebidNoRows(resultId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICE_RESULT_SOURCE_STATES)
                .where(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.eq(resultId))
                .and(
                    BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION.eq(
                        BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID.name,
                    ),
                ).and(BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS.eq(BidNoticeResultSourceObservationStatus.NO_ROWS.name))
                .and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull),
        )

    private fun sourceOperation(value: String?): BidNoticeResultSourceOperation = enumValue(value, "source operation")

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        val FINAL_AWARD_RESULT_STATUSES =
            setOf(
                BidNoticeResultStatus.OPENED,
                BidNoticeResultStatus.AWARD_PENDING,
                BidNoticeResultStatus.AWARDED,
            )
    }
}

private data class BidNoticeResultTechnicalFailure(
    val targetId: Long,
    val noticeId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val resultIds: List<Long>,
)

private data class BidNoticeResultFailedRecheckContext(
    val noticeId: Long,
    val resultId: Long,
    val phase: BidNoticeResultRecheckPhase,
)
