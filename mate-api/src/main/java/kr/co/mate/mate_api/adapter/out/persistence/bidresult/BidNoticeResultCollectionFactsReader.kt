package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetOutcome
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import kr.co.mate.mate_api.adapter.out.persistence.bid.persistenceFactEnum as adminFactEnum
import kr.co.mate.mate_api.adapter.out.persistence.bid.requiredPersistenceFact as requiredAdminFact

/** 최신 BID_RESULT target outcome과 그 target의 마지막 source Job을 현재 facts로 변환한다. */
@Component
internal class BidNoticeResultCollectionFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): Map<Long, BidNoticeResultCollectionFacts> {
        val targetRows =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.`in`(bidNoticeIds))
                .orderBy(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.asc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.desc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.desc(),
                ).fetch()
        val latestTargets =
            targetRows
                .groupBy { requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID], "결과 공고 ID가 없습니다.") }
                .mapValues { (_, rows) ->
                    val latestRunId =
                        requiredAdminFact(rows.first()[BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID], "결과 Run ID가 없습니다.")
                    rows.filter { it[BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID] == latestRunId }
                }
        val targetIds =
            latestTargets.values
                .flatten()
                .map {
                    requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "결과 target ID가 없습니다.")
                }.toSet()
        val jobByTarget = findLastJobStatuses(targetIds)
        val lastSuccessfulAt = findLastResultUpdatedAt(bidNoticeIds)
        return (latestTargets.keys + lastSuccessfulAt.keys).associateWith { bidNoticeId ->
            val rows = latestTargets[bidNoticeId].orEmpty()
            val outcomes =
                rows.map {
                    adminFactEnum<BidNoticeResultTargetOutcome>(
                        requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "결과 outcome이 없습니다."),
                    )
                }
            val jobStatuses =
                rows.mapNotNull {
                    jobByTarget[requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "결과 target ID가 없습니다.")]
                }
            val hasExternalFailure = BidNoticeResultTargetOutcome.EXTERNAL_FAILED in outcomes
            val hasFailure = hasExternalFailure || NaraSourcePayloadJobStatus.FAILED in jobStatuses
            val hasSuccess =
                rows.any { row ->
                    val outcome =
                        adminFactEnum<BidNoticeResultTargetOutcome>(
                            requiredAdminFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "결과 outcome이 없습니다."),
                        )
                    val targetId = requiredAdminFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "결과 target ID가 없습니다.")
                    val jobStatus = jobByTarget[targetId]
                    (
                        outcome == BidNoticeResultTargetOutcome.NO_DATA &&
                            jobStatus !in setOf(NaraSourcePayloadJobStatus.FAILED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
                    ) ||
                        jobStatus == NaraSourcePayloadJobStatus.PROCESSED
                }
            val allSucceeded =
                rows.isNotEmpty() &&
                    rows.all { row ->
                        val outcome =
                            adminFactEnum<BidNoticeResultTargetOutcome>(
                                requiredAdminFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "결과 outcome이 없습니다."),
                            )
                        val targetId = requiredAdminFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "결과 target ID가 없습니다.")
                        (
                            outcome == BidNoticeResultTargetOutcome.NO_DATA &&
                                jobByTarget[targetId] !in
                                setOf(NaraSourcePayloadJobStatus.FAILED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
                        ) ||
                            (
                                outcome == BidNoticeResultTargetOutcome.SOURCE_RECEIVED &&
                                    jobByTarget[targetId] == NaraSourcePayloadJobStatus.PROCESSED
                            )
                    }
            val representativeJobStatus =
                when {
                    hasFailure && hasSuccess -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                    hasFailure -> NaraSourcePayloadJobStatus.FAILED
                    hasSuccess && !allSucceeded -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                    NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED in jobStatuses -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                    NaraSourcePayloadJobStatus.PROCESSING in jobStatuses -> NaraSourcePayloadJobStatus.PROCESSING
                    NaraSourcePayloadJobStatus.RETRY_WAIT in jobStatuses -> NaraSourcePayloadJobStatus.RETRY_WAIT
                    NaraSourcePayloadJobStatus.RECEIVED in jobStatuses -> NaraSourcePayloadJobStatus.RECEIVED
                    allSucceeded ->
                        NaraSourcePayloadJobStatus.PROCESSED
                    else -> null
                }
            val attemptedAt = rows.mapNotNull { it[BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT] }.maxOrNull()
            val successfulAt = lastSuccessfulAt[bidNoticeId] ?: attemptedAt?.takeIf { hasSuccess && !hasFailure }
            BidNoticeResultCollectionFacts(
                hasCurrentFailure = BidNoticeResultTargetOutcome.EXTERNAL_FAILED in outcomes,
                lastSourceJobStatus = representativeJobStatus,
                collectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = rows.isNotEmpty(),
                        sourceJobStatus = representativeJobStatus,
                        currentAttemptHasExternalFailure = hasExternalFailure && !hasSuccess,
                        currentAttemptMatchesContent = allSucceeded,
                        lastAttemptedAt = attemptedAt,
                        lastSuccessfulAt = successfulAt,
                    ),
                hasResults = bidNoticeId in lastSuccessfulAt,
                updatedAt = attemptedAt ?: successfulAt,
            )
        }
    }

    private fun findLastResultUpdatedAt(bidNoticeIds: Set<Long>): Map<Long, OffsetDateTime> {
        val lastUpdatedAt =
            org.jooq.impl.DSL
                .max(BID_NOTICE_RESULTS.UPDATED_AT)
        return dsl
            .select(BID_NOTICE_RESULTS.BID_NOTICE_ID, lastUpdatedAt)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .groupBy(BID_NOTICE_RESULTS.BID_NOTICE_ID)
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_RESULTS.BID_NOTICE_ID], "결과 공고 ID가 없습니다.") },
                { requiredAdminFact(it[lastUpdatedAt], "결과 최종 성공시각이 없습니다.") },
            )
    }

    private fun findLastJobStatuses(targetIds: Set<Long>): Map<Long, NaraSourcePayloadJobStatus> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).distinctOn(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID)
            .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.`in`(targetIds))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.asc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT.desc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.desc(),
            ).fetchMap(
                { requiredAdminFact(it[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID], "결과 target ID가 없습니다.") },
                {
                    adminFactEnum<NaraSourcePayloadJobStatus>(
                        requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "결과 Job 상태가 없습니다."),
                    )
                },
            )
    }
}

internal data class BidNoticeResultCollectionFacts(
    val hasCurrentFailure: Boolean,
    val lastSourceJobStatus: NaraSourcePayloadJobStatus?,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    val hasResults: Boolean,
    val updatedAt: OffsetDateTime?,
)
