package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPayloadSummary
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPhaseSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceObservationStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetOutcome
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SUMMARY_DISCOVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** BID_RESULT의 immutable target, Job과 durable 업무 증거를 단계별로 집계한다. */
@Repository
class BidNoticeResultReadinessPersistenceAdapter(
    private val dsl: DSLContext,
    private val windowSummaryPageInvariantReader: BidNoticeResultWindowSummaryPageInvariantReader,
) : BidNoticeResultReadinessPort {
    override fun findSnapshot(collectionRunId: Long): BidNoticeResultOperationSnapshot {
        val targets = findTargets(collectionRunId)
        val payloads = findPayloads(collectionRunId, targets.associateBy(TargetRow::id))
        val summary = phaseSnapshot(BidNoticeResultTargetStage.SUMMARY, targets, payloads)
        val detail = phaseSnapshot(BidNoticeResultTargetStage.DETAIL, targets, payloads)
        val totalPayloads = payloadSummary(payloads)
        val recheckMarker = findRecheckMarker(collectionRunId)
        val detailMarker = findDetailMarker(collectionRunId)
        return BidNoticeResultOperationSnapshot(
            recheckMarkerSelectedTargetCount = recheckMarker,
            detailMarkerSelectedTargetCount = detailMarker,
            summary = summary,
            detail = detail,
            totalPayloads = totalPayloads,
            itemCount = payloads.sumOf { it.itemCount.toLong() },
            failedItemCount = payloads.sumOf { it.failedItemCount.toLong() },
            durableBusinessEvidenceCount = durableEvidenceCount(collectionRunId, targets, payloads, recheckMarker, detailMarker),
            failureEvidenceCount =
                totalPayloads.failedPayloadCount +
                    totalPayloads.partiallyProcessedPayloadCount +
                    targets.count { it.effectiveOutcome == BidNoticeResultTargetOutcome.EXTERNAL_FAILED },
            targetlessWindowPayloadCount = payloads.count { it.targetId == null }.toLong(),
            expectedPageInvariantViolationCount =
                expectedPageViolations(targets, payloads) +
                    windowSummaryPageInvariantReader.countViolations(collectionRunId),
        )
    }

    private fun findTargets(collectionRunId: Long): List<TargetRow> =
        dsl
            .select(
                BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.EXPECTED_PAYLOAD_COUNT,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME,
                BID_NOTICES.DELETED_AT,
            ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID))
            .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.eq(collectionRunId))
            .orderBy(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID)
            .fetch { row ->
                val storedOutcome =
                    enumValue<BidNoticeResultTargetOutcome>(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "target outcome")
                TargetRow(
                    id = required(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "target ID가 없습니다."),
                    stage = enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.TARGET_STAGE], "target stage"),
                    sourceOperation = enumValue(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION], "source operation"),
                    bidResultId = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID],
                    expectedPayloadCount = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.EXPECTED_PAYLOAD_COUNT],
                    effectiveOutcome =
                        if (storedOutcome == BidNoticeResultTargetOutcome.PENDING && row[BID_NOTICES.DELETED_AT] != null) {
                            BidNoticeResultTargetOutcome.NOTICE_DELETED
                        } else {
                            storedOutcome
                        },
                )
            }

    private fun findPayloads(
        collectionRunId: Long,
        targets: Map<Long, TargetRow>,
    ): List<PayloadRow> =
        dsl
            .select(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.ENVELOPE_STATUS,
            ).from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .leftJoin(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS)
            .on(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SOURCE_PAYLOAD_ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID))
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .orderBy(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID)
            .fetch { row ->
                val targetId = row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID]
                val sourceOperation =
                    enumValue<BidNoticeResultSourceOperation>(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION], "source operation")
                PayloadRow(
                    id = required(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID], "source payload ID가 없습니다."),
                    targetId = targetId,
                    stage =
                        targetId?.let { targets[it]?.stage ?: persistenceError("source payload target을 찾을 수 없습니다. targetId=$it") }
                            ?: sourceOperation.targetStage,
                    sourceOperation = sourceOperation,
                    pageNo = required(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO], "source payload pageNo가 없습니다."),
                    status = enumValue(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "Job status"),
                    itemCount = required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT], "Job itemCount가 없습니다."),
                    failedItemCount = required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT], "Job failedItemCount가 없습니다."),
                    observation =
                        row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.ENVELOPE_STATUS]?.let {
                            enumValue<BidNoticeResultSourceObservationStatus>(it, "source observation")
                        },
                )
            }

    private fun phaseSnapshot(
        stage: BidNoticeResultTargetStage,
        targets: List<TargetRow>,
        payloads: List<PayloadRow>,
    ) = BidNoticeResultPhaseSnapshot(
        targets = targetSummary(targets.filter { it.stage == stage }),
        payloads = payloadSummary(payloads.filter { it.stage == stage }),
    )

    private fun targetSummary(targets: List<TargetRow>) =
        BidNoticeResultTargetOutcomeSummary(
            selectedTargetCount = targets.size.toLong(),
            pendingTargetCount = targets.count { it.effectiveOutcome == BidNoticeResultTargetOutcome.PENDING }.toLong(),
            sourcePayloadReceivedTargetCount =
                targets
                    .count { it.effectiveOutcome == BidNoticeResultTargetOutcome.SOURCE_RECEIVED }
                    .toLong(),
            noDataTargetCount = targets.count { it.effectiveOutcome == BidNoticeResultTargetOutcome.NO_DATA }.toLong(),
            externalCallFailedTargetCount = targets.count { it.effectiveOutcome == BidNoticeResultTargetOutcome.EXTERNAL_FAILED }.toLong(),
            noticeDeletedTargetCount = targets.count { it.effectiveOutcome == BidNoticeResultTargetOutcome.NOTICE_DELETED }.toLong(),
        )

    private fun payloadSummary(payloads: List<PayloadRow>) =
        BidNoticeResultPayloadSummary(
            sourcePayloadCount = payloads.size.toLong(),
            pendingPayloadCount = payloads.count { it.status.isPending() }.toLong(),
            processedPayloadCount = payloads.count { it.status == NaraSourcePayloadJobStatus.PROCESSED }.toLong(),
            partiallyProcessedPayloadCount = payloads.count { it.status == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED }.toLong(),
            failedPayloadCount = payloads.count { it.status == NaraSourcePayloadJobStatus.FAILED }.toLong(),
        )

    private fun durableEvidenceCount(
        collectionRunId: Long,
        targets: List<TargetRow>,
        payloads: List<PayloadRow>,
        recheckMarker: Long?,
        detailMarker: Long?,
    ): Long {
        var count = countSummaryDiscoveries(collectionRunId)
        count +=
            payloads.count {
                it.targetId == null &&
                    it.status == NaraSourcePayloadJobStatus.PROCESSED &&
                    it.observation == BidNoticeResultSourceObservationStatus.NO_ROWS
            }
        count += targets.count { it.effectiveOutcome == BidNoticeResultTargetOutcome.NO_DATA }
        if (recheckMarker == 0L) count++
        if (detailMarker == 0L) count++

        val normalStates = findNormalSourceStates(targets)
        targets
            .filter { it.effectiveOutcome == BidNoticeResultTargetOutcome.SOURCE_RECEIVED }
            .forEach { target ->
                val targetPayloads = payloads.filter { it.targetId == target.id }
                val jobEvidence =
                    if (target.sourceOperation.semanticGroup.isWholeSet()) {
                        targetPayloads.isNotEmpty() && targetPayloads.all { it.status == NaraSourcePayloadJobStatus.PROCESSED }
                    } else {
                        targetPayloads.any {
                            it.status == NaraSourcePayloadJobStatus.PROCESSED ||
                                it.status == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                        }
                    }
                if (jobEvidence && normalStates[target.id] == true) count++
            }
        return count
    }

    private fun findNormalSourceStates(targets: List<TargetRow>): Map<Long, Boolean> {
        if (targets.isEmpty()) return emptyMap()
        val directResultIds = targets.mapNotNull(TargetRow::bidResultId)
        val relatedResultIds =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID.`in`(targets.map(TargetRow::id)))
                .fetchGroups(
                    BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.TARGET_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGET_RESULTS.BID_RESULT_ID,
                )
        val allResultIds = (directResultIds + relatedResultIds.values.flatten()).distinct()
        if (allResultIds.isEmpty()) return emptyMap()
        val normalStateKeys =
            dsl
                .select(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID, BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION)
                .from(BID_NOTICE_RESULT_SOURCE_STATES)
                .where(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.`in`(allResultIds))
                .and(
                    BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS.`in`(
                        BidNoticeResultSourceObservationStatus.HAS_ROWS.name,
                        BidNoticeResultSourceObservationStatus.NO_ROWS.name,
                    ),
                ).and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull)
                .fetch { row ->
                    required(row[BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID], "source state result ID가 없습니다.") to
                        required(row[BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_OPERATION], "source state operation이 없습니다.")
                }.toSet()
        return targets.associate { target ->
            val resultIds = listOfNotNull(target.bidResultId) + relatedResultIds[target.id].orEmpty()
            target.id to resultIds.any { (it to target.sourceOperation.name) in normalStateKeys }
        }
    }

    private fun expectedPageViolations(
        targets: List<TargetRow>,
        payloads: List<PayloadRow>,
    ): Long =
        targets
            .count { target ->
                if (target.effectiveOutcome !in setOf(BidNoticeResultTargetOutcome.SOURCE_RECEIVED, BidNoticeResultTargetOutcome.NO_DATA)) {
                    return@count false
                }
                val expected = target.expectedPayloadCount ?: return@count true
                val pages = payloads.filter { it.targetId == target.id }.map(PayloadRow::pageNo).sorted()
                pages != (1..expected).toList()
            }.toLong()

    private fun findRecheckMarker(collectionRunId: Long): Long? =
        dsl
            .select(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT)
            .from(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS)
            .where(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.COLLECTION_RUN_ID.eq(collectionRunId))
            .fetchOne(BID_NOTICE_RESULT_RECHECK_RUN_SNAPSHOTS.SELECTED_TARGET_COUNT)
            ?.toLong()

    private fun findDetailMarker(collectionRunId: Long): Long? =
        dsl
            .select(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT)
            .from(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS)
            .where(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.COLLECTION_RUN_ID.eq(collectionRunId))
            .fetchOne(BID_NOTICE_RESULT_DETAIL_TARGET_SNAPSHOTS.SELECTED_TARGET_COUNT)
            ?.toLong()

    private fun countSummaryDiscoveries(collectionRunId: Long): Long =
        dsl
            .fetchCount(
                dsl
                    .selectOne()
                    .from(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES)
                    .where(BID_NOTICE_RESULT_SUMMARY_DISCOVERIES.COLLECTION_RUN_ID.eq(collectionRunId)),
            ).toLong()

    private fun NaraSourcePayloadJobStatus.isPending(): Boolean =
        this in setOf(NaraSourcePayloadJobStatus.RECEIVED, NaraSourcePayloadJobStatus.PROCESSING, NaraSourcePayloadJobStatus.RETRY_WAIT)

    private fun BidNoticeResultSemanticGroup.isWholeSet(): Boolean =
        this == BidNoticeResultSemanticGroup.PARTICIPANT || this == BidNoticeResultSemanticGroup.RESERVE_PRICE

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

    private data class TargetRow(
        val id: Long,
        val stage: BidNoticeResultTargetStage,
        val sourceOperation: BidNoticeResultSourceOperation,
        val bidResultId: Long?,
        val expectedPayloadCount: Int?,
        val effectiveOutcome: BidNoticeResultTargetOutcome,
    )

    private data class PayloadRow(
        val id: Long,
        val targetId: Long?,
        val stage: BidNoticeResultTargetStage,
        val sourceOperation: BidNoticeResultSourceOperation,
        val pageNo: Int,
        val status: NaraSourcePayloadJobStatus,
        val itemCount: Int,
        val failedItemCount: Int,
        val observation: BidNoticeResultSourceObservationStatus?,
    )
}
