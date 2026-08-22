package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetOutcome
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import kr.co.mate.mate_api.adapter.out.persistence.bid.persistenceFactEnum as factEnum
import kr.co.mate.mate_api.adapter.out.persistence.bid.requiredPersistenceFact as requiredFact

/** 최신 결과 수집 run의 notice·분류별 성공과 실패 근거를 bounded set query로 조립한다. */
@Component
internal class BidNoticeResultCollectionFactsReader(
    private val dsl: DSLContext,
) {
    /** 기존 관리자와 top-level 결과 소비자를 위해 notice 단위 facts 계약을 유지한다. */
    fun read(bidNoticeIds: Set<Long>): Map<Long, BidNoticeResultCollectionFacts> =
        readByClassification(bidNoticeIds.associateWith { emptySet() })
            .mapNotNull { (noticeId, snapshot) ->
                snapshot.notice.takeIf { it.collectionFacts.requestExists || it.hasResults }?.let { noticeId to it }
            }.toMap()

    /** target·OPEN failure·targetless source state가 가리키는 최신 run에서 canonical 분류별 현재 evidence를 합성한다. */
    fun readByClassification(canonicalClassifications: Map<Long, Set<String>>): Map<Long, BidNoticeResultCollectionFactsSnapshot> {
        if (canonicalClassifications.isEmpty()) return emptyMap()
        val noticeIds = canonicalClassifications.keys
        val candidateTargetRows = findLatestTargetRows(noticeIds)
        val candidateTargetIds = candidateTargetRows.map(TargetRow::id).toSet()
        val failures = findCurrentFailures(noticeIds, candidateTargetIds)
        val resultEvidence = findResultEvidence(noticeIds)
        val latestRunByNotice =
            noticeIds.associateWith { noticeId ->
                (
                    candidateTargetRows.asSequence().filter { it.bidNoticeId == noticeId }.map(TargetRow::collectionRunId) +
                        failures.asSequence().filter { it.bidNoticeId == noticeId }.map(FailureEvidence::sourceCollectionRunId) +
                        resultEvidence
                            .asSequence()
                            .filter { it.bidNoticeId == noticeId && it.collectionTargetId == null }
                            .mapNotNull(ResultEvidence::sourceCollectionRunId)
                ).maxOrNull()
            }
        val targetRows = candidateTargetRows.filter { it.collectionRunId == latestRunByNotice[it.bidNoticeId] }
        val targetIds = targetRows.map(TargetRow::id).toSet()
        val jobByTarget = findLastJobStatuses(targetIds)
        val resultById = resultEvidence.associateBy(ResultEvidence::resultId)

        return noticeIds.associateWith { noticeId ->
            val canonical = canonicalClassifications.getValue(noticeId)
            val notice = EvidenceAccumulator()
            val wide = EvidenceAccumulator()
            val exact = canonical.associateWith { EvidenceAccumulator() }.toMutableMap()
            var diagnostic = false

            resultEvidence.filter { it.bidNoticeId == noticeId }.forEach { result ->
                val evidence = exact[result.bidClassificationNo]
                val isCurrentTargetlessEvidence =
                    result.collectionTargetId == null &&
                        result.sourceCollectionRunId != null &&
                        result.sourceCollectionRunId == latestRunByNotice[noticeId]
                notice.hasResults = true
                notice.contentSuccess(result.resultUpdatedAt)
                if (evidence != null) {
                    evidence.hasResults = true
                    evidence.contentSuccess(result.resultUpdatedAt)
                }
                when (result.observationStatus) {
                    SOURCE_HAS_ROWS ->
                        if (isCurrentTargetlessEvidence) {
                            notice.request(result.observedAt)
                            notice.currentSuccess(result.observedAt)
                            evidence?.request(result.observedAt)
                            evidence?.currentSuccess(result.observedAt)
                        } else {
                            evidence?.contentSuccess(result.observedAt)
                        }
                    SOURCE_NO_ROWS ->
                        if (isCurrentTargetlessEvidence) {
                            notice.request(result.observedAt)
                            notice.currentSuccess(result.observedAt, noData = true)
                            evidence?.request(result.observedAt)
                            evidence?.currentSuccess(result.observedAt, noData = true)
                        } else {
                            evidence?.contentSuccess(result.observedAt, noData = true)
                        }
                    SOURCE_FETCH_FAILED -> if (result.collectionTargetId in targetIds) evidence?.failure(result.observedAt, full = true)
                }
                if (result.observationStatus == SOURCE_FETCH_FAILED && result.collectionTargetId in targetIds) {
                    notice.failure(result.observedAt, full = true)
                    if (evidence == null) diagnostic = true
                }
            }

            targetRows.filter { it.bidNoticeId == noticeId }.forEach { target ->
                val jobStatus = jobByTarget[target.id]
                val evidence =
                    target.bidResultId?.let(resultById::get)?.let { exact[it.bidClassificationNo] }
                        ?: wide.takeIf { target.isNoticeWide() }
                notice.request(target.updatedAt, jobStatus)
                evidence?.request(target.updatedAt, jobStatus)
                val outcome = factEnum<BidNoticeResultTargetOutcome>(target.outcome)
                val fullFailure =
                    outcome == BidNoticeResultTargetOutcome.EXTERNAL_FAILED || jobStatus == NaraSourcePayloadJobStatus.FAILED
                val failed = fullFailure || jobStatus == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                val noData = outcome == BidNoticeResultTargetOutcome.NO_DATA && !failed
                val succeeded =
                    noData || (outcome == BidNoticeResultTargetOutcome.SOURCE_RECEIVED && jobStatus == NaraSourcePayloadJobStatus.PROCESSED)
                if (succeeded) {
                    notice.currentSuccess(target.updatedAt, noData)
                    evidence?.currentSuccess(target.updatedAt, noData)
                }
                if (failed) {
                    notice.failure(
                        target.updatedAt,
                        external = outcome == BidNoticeResultTargetOutcome.EXTERNAL_FAILED,
                        full = fullFailure,
                    )
                    evidence?.failure(
                        target.updatedAt,
                        external = outcome == BidNoticeResultTargetOutcome.EXTERNAL_FAILED,
                        full = fullFailure,
                    )
                }
                if (failed && evidence == null && target.bidResultId != null) diagnostic = true
            }

            failures.filter { it.bidNoticeId == noticeId && it.isCurrent(targetIds, latestRunByNotice[noticeId]) }.forEach { failure ->
                notice.failure(failure.updatedAt)
                val targetResult = failure.targetBidResultId?.let(resultById::get)
                when {
                    targetResult != null -> {
                        val accumulator = exact[targetResult.bidClassificationNo]
                        if (accumulator == null) diagnostic = true else accumulator.failure(failure.updatedAt)
                    }
                    failure.bidClassificationNo != null && failure.bidClassificationNo in canonical ->
                        exact.getValue(failure.bidClassificationNo).failure(failure.updatedAt)
                    failure.bidClassificationNo != null -> diagnostic = true
                    failure.isStructurallyNoticeWide() -> wide.failure(failure.updatedAt)
                    else -> diagnostic = true
                }
            }

            val classificationFacts =
                canonical.associateWith { classificationNo ->
                    exact.getValue(classificationNo).merge(wide).toClassificationFacts(classificationNo)
                }
            BidNoticeResultCollectionFactsSnapshot(
                notice = notice.toNoticeFacts(),
                classifications = classificationFacts,
                hasUnattributedOrOutOfCatalogFailure = diagnostic,
            )
        }
    }

    /** 공고별 가장 큰 run ID 하나의 모든 target을 선택한다. */
    private fun findLatestTargetRows(bidNoticeIds: Set<Long>): List<TargetRow> {
        val rows =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT,
                ).from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.`in`(bidNoticeIds))
                .orderBy(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.asc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.desc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.desc(),
                ).fetch { row ->
                    TargetRow(
                        bidNoticeId = requiredFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID], "결과 공고 ID가 없습니다."),
                        id = requiredFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "결과 target ID가 없습니다."),
                        outcome = requiredFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "결과 outcome이 없습니다."),
                        collectionRunId = requiredFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID], "결과 Run ID가 없습니다."),
                        sourceOperation =
                            factEnum(
                                requiredFact(row[BID_NOTICE_RESULT_COLLECTION_TARGETS.SOURCE_OPERATION], "결과 operation이 없습니다."),
                            ),
                        bidResultId = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID],
                        updatedAt = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT],
                    )
                }
        return rows.groupBy(TargetRow::bidNoticeId).values.flatMap { noticeRows ->
            val latestRunId = noticeRows.first().collectionRunId
            noticeRows.filter { it.collectionRunId == latestRunId }
        }
    }

    /** 모든 target의 마지막 source Job을 한 query에서 선택한다. */
    private fun findLastJobStatuses(targetIds: Set<Long>): Map<Long, NaraSourcePayloadJobStatus> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .select(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID, NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS)
            .distinctOn(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID)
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
                { requiredFact(it[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID], "결과 target ID가 없습니다.") },
                { factEnum<NaraSourcePayloadJobStatus>(requiredFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "결과 Job 상태가 없습니다.")) },
            )
    }

    /** active result와 source state 및 active payload run을 result identity별로 한 query에서 읽는다. */
    private fun findResultEvidence(bidNoticeIds: Set<Long>): List<ResultEvidence> =
        dsl
            .select(
                BID_NOTICE_RESULTS.ID,
                BID_NOTICE_RESULTS.BID_NOTICE_ID,
                BID_NOTICE_RESULTS.BID_CLSFC_NO,
                BID_NOTICE_RESULTS.UPDATED_AT,
                BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS,
                BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT,
                BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
            ).from(BID_NOTICE_RESULTS)
            .leftJoin(BID_NOTICE_RESULT_SOURCE_STATES)
            .on(BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.eq(BID_NOTICE_RESULTS.ID))
            .and(BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull)
            .leftJoin(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .on(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_RESULT_SOURCE_STATES.SOURCE_PAYLOAD_ID))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .fetch { row ->
                ResultEvidence(
                    resultId = requiredFact(row[BID_NOTICE_RESULTS.ID], "결과 ID가 없습니다."),
                    bidNoticeId = requiredFact(row[BID_NOTICE_RESULTS.BID_NOTICE_ID], "결과 공고 ID가 없습니다."),
                    bidClassificationNo = requiredFact(row[BID_NOTICE_RESULTS.BID_CLSFC_NO], "결과 분류번호가 없습니다."),
                    resultUpdatedAt = requiredFact(row[BID_NOTICE_RESULTS.UPDATED_AT], "결과 수정시각이 없습니다."),
                    observationStatus = row[BID_NOTICE_RESULT_SOURCE_STATES.OBSERVATION_STATUS],
                    observedAt = row[BID_NOTICE_RESULT_SOURCE_STATES.OBSERVED_AT],
                    collectionTargetId = row[BID_NOTICE_RESULT_SOURCE_STATES.COLLECTION_TARGET_ID],
                    sourceCollectionRunId = row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                )
            }

    /** latest target 또는 요청 공고에 연결된 OPEN failure를 attribution join 한 번으로 읽는다. */
    private fun findCurrentFailures(
        bidNoticeIds: Set<Long>,
        targetIds: Set<Long>,
    ): List<FailureEvidence> {
        val targetCondition =
            if (targetIds.isEmpty()) DSL.falseCondition() else BID_NOTICE_RESULT_SOURCE_FAILURES.COLLECTION_TARGET_ID.`in`(targetIds)
        return dsl
            .select(
                BID_NOTICE_RESULT_SOURCE_FAILURES.BID_NOTICE_ID,
                BID_NOTICE_RESULT_SOURCE_FAILURES.BID_CLSFC_NO,
                BID_NOTICE_RESULT_SOURCE_FAILURES.RBID_NO,
                BID_NOTICE_RESULT_SOURCE_FAILURES.UPDATED_AT,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_SCOPE,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID,
            ).from(BID_NOTICE_RESULT_SOURCE_FAILURES)
            .join(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .on(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_RESULT_SOURCE_FAILURES.SOURCE_PAYLOAD_ID))
            .leftJoin(BID_NOTICE_RESULT_COLLECTION_TARGETS)
            .on(BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.eq(BID_NOTICE_RESULT_SOURCE_FAILURES.COLLECTION_TARGET_ID))
            .where(BID_NOTICE_RESULT_SOURCE_FAILURES.RESOLUTION_STATUS.eq(OPEN))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(BID_NOTICE_RESULT_SOURCE_FAILURES.BID_NOTICE_ID.`in`(bidNoticeIds).or(targetCondition))
            .fetch { row ->
                val failureNoticeId = row[BID_NOTICE_RESULT_SOURCE_FAILURES.BID_NOTICE_ID]
                val targetNoticeId = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID]
                FailureEvidence(
                    bidNoticeId = failureNoticeId ?: requiredFact(targetNoticeId, "failure 귀속 공고 ID가 없습니다."),
                    bidClassificationNo = row[BID_NOTICE_RESULT_SOURCE_FAILURES.BID_CLSFC_NO],
                    updatedAt = row[BID_NOTICE_RESULT_SOURCE_FAILURES.UPDATED_AT],
                    requestScope =
                        factEnum(
                            requiredFact(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_SCOPE], "failure request scope가 없습니다."),
                        ),
                    sourceOperation =
                        factEnum(
                            requiredFact(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION], "failure operation이 없습니다."),
                        ),
                    sourceCollectionRunId =
                        requiredFact(
                            row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                            "failure run ID가 없습니다.",
                        ),
                    collectionTargetId = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID],
                    targetBidResultId = row[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_RESULT_ID],
                    targetNoticeMatches = targetNoticeId != null && targetNoticeId == (failureNoticeId ?: targetNoticeId),
                )
            }
    }

    /** 최신 run target의 공고 귀속, operation 범위, 정확한 결과 회차 연결을 함께 보존한다. */
    private data class TargetRow(
        val bidNoticeId: Long,
        val id: Long,
        val outcome: String,
        val collectionRunId: Long,
        val sourceOperation: BidNoticeResultSourceOperation,
        val bidResultId: Long?,
        val updatedAt: OffsetDateTime?,
    ) {
        /** 결과 회차에 귀속되지 않고 operation 자체가 공고 전체를 대상으로 할 때만 전체 분류 근거로 인정한다. */
        fun isNoticeWide(): Boolean = bidResultId == null && sourceOperation.targetBinding == BidNoticeResultTargetBinding.NOTICE
    }

    /** active 결과의 저장 성공과 source observation의 target·active payload run 귀속을 함께 보존한다. */
    private data class ResultEvidence(
        val resultId: Long,
        val bidNoticeId: Long,
        val bidClassificationNo: String,
        val resultUpdatedAt: OffsetDateTime,
        val observationStatus: String?,
        val observedAt: OffsetDateTime?,
        val collectionTargetId: Long?,
        val sourceCollectionRunId: Long?,
    )

    /** OPEN failure가 최신 run·target·분류 또는 구조적으로 공고 전체에 귀속되는지 판단할 원시 근거다. */
    private data class FailureEvidence(
        val bidNoticeId: Long,
        val bidClassificationNo: String?,
        val updatedAt: OffsetDateTime?,
        val requestScope: BidNoticeResultRequestScope,
        val sourceOperation: BidNoticeResultSourceOperation,
        val sourceCollectionRunId: Long,
        val collectionTargetId: Long?,
        val targetBidResultId: Long?,
        val targetNoticeMatches: Boolean,
    ) {
        /** target이 있으면 최신 run의 target인지, 없으면 failure payload가 공고의 최신 run에서 나온 것인지 판정한다. */
        fun isCurrent(
            latestTargetIds: Set<Long>,
            latestRunId: Long?,
        ): Boolean = collectionTargetId?.let { it in latestTargetIds } ?: (latestRunId != null && sourceCollectionRunId == latestRunId)

        /** identity가 없는 legacy failure를 단순 null이 아니라 공고 전체 요청 구조가 증명된 경우에만 전체 분류에 귀속한다. */
        fun isStructurallyNoticeWide(): Boolean =
            targetNoticeMatches &&
                requestScope == BidNoticeResultRequestScope.BID_NOTICE &&
                targetBidResultId == null &&
                sourceOperation.targetBinding == BidNoticeResultTargetBinding.NOTICE
    }

    /** 한 공고 또는 분류에 적용되는 현재 요청과 과거 내용 근거를 분리해 합성한다. */
    private class EvidenceAccumulator {
        var requestExists: Boolean = false
        var hasSuccessfulEvidence: Boolean = false
        var hasNoDataEvidence: Boolean = false
        var hasFailureEvidence: Boolean = false
        var hasFullFailureEvidence: Boolean = false
        var hasExternalFailure: Boolean = false
        var hasResults: Boolean = false
        var lastAttemptedAt: OffsetDateTime? = null
        var lastSuccessfulAt: OffsetDateTime? = null
        var currentRequestCount: Int = 0
        var currentSuccessfulRequestCount: Int = 0
        val jobStatuses: MutableSet<NaraSourcePayloadJobStatus> = linkedSetOf()

        /** 현재 run에서 이 범위에 적용되는 target 수와 마지막 시도 시각·Job 상태를 함께 누적한다. */
        fun request(
            at: OffsetDateTime?,
            jobStatus: NaraSourcePayloadJobStatus? = null,
        ) {
            requestExists = true
            currentRequestCount += 1
            lastAttemptedAt = maxOfNullable(lastAttemptedAt, at)
            if (jobStatus != null) jobStatuses += jobStatus
        }

        /** 과거 active 결과와 source observation을 현재 시도 성공과 분리해 저장 내용의 성공 근거로 누적한다. */
        fun contentSuccess(
            at: OffsetDateTime?,
            noData: Boolean = false,
        ) {
            hasSuccessfulEvidence = true
            hasNoDataEvidence = hasNoDataEvidence || noData
            lastSuccessfulAt = maxOfNullable(lastSuccessfulAt, at)
        }

        /** 최신 run의 성공 target 수를 세어 모든 적용 target이 성공했는지 판정할 수 있게 한다. */
        fun currentSuccess(
            at: OffsetDateTime?,
            noData: Boolean = false,
        ) {
            currentSuccessfulRequestCount += 1
            contentSuccess(at, noData)
        }

        /** 실제 요청에서 나온 실패임을 표시하고 부분·전체·외부 실패를 구분해 현재 상태와 legacy 의미를 유지한다. */
        fun failure(
            at: OffsetDateTime?,
            external: Boolean = false,
            full: Boolean = false,
        ) {
            requestExists = true
            hasFailureEvidence = true
            hasFullFailureEvidence = hasFullFailureEvidence || full
            hasExternalFailure = hasExternalFailure || external
            lastAttemptedAt = maxOfNullable(lastAttemptedAt, at)
        }

        /** 한 분류의 exact 근거와 공고 전체 근거를 OR 합성하되 적용 target 수는 합산해 완료 조건을 보존한다. */
        fun merge(other: EvidenceAccumulator): EvidenceAccumulator =
            EvidenceAccumulator().also { merged ->
                merged.requestExists = requestExists || other.requestExists
                merged.hasSuccessfulEvidence = hasSuccessfulEvidence || other.hasSuccessfulEvidence
                merged.hasNoDataEvidence = hasNoDataEvidence || other.hasNoDataEvidence
                merged.hasFailureEvidence = hasFailureEvidence || other.hasFailureEvidence
                merged.hasFullFailureEvidence = hasFullFailureEvidence || other.hasFullFailureEvidence
                merged.hasExternalFailure = hasExternalFailure || other.hasExternalFailure
                merged.hasResults = hasResults || other.hasResults
                merged.lastAttemptedAt = maxOfNullable(lastAttemptedAt, other.lastAttemptedAt)
                merged.lastSuccessfulAt = maxOfNullable(lastSuccessfulAt, other.lastSuccessfulAt)
                merged.currentRequestCount = currentRequestCount + other.currentRequestCount
                merged.currentSuccessfulRequestCount = currentSuccessfulRequestCount + other.currentSuccessfulRequestCount
                merged.jobStatuses += jobStatuses
                merged.jobStatuses += other.jobStatuses
            }

        /** 합성된 한 분류 근거를 notice aggregate와 섞지 않고 분류 전용 raw facts로 변환한다. */
        fun toClassificationFacts(classificationNo: String): BidNoticeResultClassificationFacts =
            BidNoticeResultClassificationFacts(
                classificationNo,
                requestExists,
                hasSuccessfulEvidence,
                hasNoDataEvidence,
                hasFailureEvidence,
                hasResults,
                toSectionFacts(),
                maxOfNullable(lastAttemptedAt, lastSuccessfulAt),
            )

        /** notice 소비자의 기존 외부 실패 의미를 유지하면서 공고 전체 수집 facts를 만든다. */
        fun toNoticeFacts(): BidNoticeResultCollectionFacts =
            BidNoticeResultCollectionFacts(
                // Legacy top-level boolean은 일반 Job/item 실패가 아닌 latest target 외부 실패만 뜻한다.
                hasExternalFailure,
                representativeStatus(),
                toSectionFacts(),
                hasResults,
                maxOfNullable(lastAttemptedAt, lastSuccessfulAt),
            )

        /** 현재 적용 target이 모두 성공하고 실패 근거가 없을 때만 저장 내용과 현재 시도가 일치한다고 표시한다. */
        private fun toSectionFacts(): BidNoticeSectionCollectionFacts =
            BidNoticeSectionCollectionFacts(
                requestExists = requestExists,
                sourceJobStatus = representativeStatus(),
                currentAttemptHasExternalFailure = hasExternalFailure && !hasCurrentSuccessfulRequest,
                currentAttemptMatchesContent = allCurrentRequestsSucceeded,
                lastAttemptedAt = lastAttemptedAt,
                lastSuccessfulAt = lastSuccessfulAt,
            )

        /** 전체 실패, 성공과 실패의 병존, 부분 실패, 진행 상태 순으로 현재 run의 대표 Job 상태를 결정한다. */
        private fun representativeStatus(): NaraSourcePayloadJobStatus? =
            when {
                hasFullFailureEvidence && !hasCurrentSuccessfulRequest -> NaraSourcePayloadJobStatus.FAILED
                hasFailureEvidence && hasCurrentSuccessfulRequest -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                hasCurrentSuccessfulRequest && !allCurrentRequestsSucceeded -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED in jobStatuses -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                hasFailureEvidence -> NaraSourcePayloadJobStatus.FAILED
                NaraSourcePayloadJobStatus.PROCESSING in jobStatuses -> NaraSourcePayloadJobStatus.PROCESSING
                NaraSourcePayloadJobStatus.RETRY_WAIT in jobStatuses -> NaraSourcePayloadJobStatus.RETRY_WAIT
                NaraSourcePayloadJobStatus.RECEIVED in jobStatuses -> NaraSourcePayloadJobStatus.RECEIVED
                allCurrentRequestsSucceeded -> NaraSourcePayloadJobStatus.PROCESSED
                else -> null
            }

        private val hasCurrentSuccessfulRequest: Boolean
            get() = currentSuccessfulRequestCount > 0

        private val allCurrentRequestsSucceeded: Boolean
            get() = currentRequestCount > 0 && currentSuccessfulRequestCount == currentRequestCount && !hasFailureEvidence
    }

    private companion object {
        const val OPEN = "OPEN"
        const val SOURCE_HAS_ROWS = "HAS_ROWS"
        const val SOURCE_NO_ROWS = "NO_ROWS"
        const val SOURCE_FETCH_FAILED = "FETCH_FAILED"

        fun maxOfNullable(
            left: OffsetDateTime?,
            right: OffsetDateTime?,
        ): OffsetDateTime? = listOfNotNull(left, right).maxOrNull()
    }
}

/** notice aggregate와 canonical 분류 facts 및 격리 진단을 함께 반환한다. */
internal data class BidNoticeResultCollectionFactsSnapshot(
    val notice: BidNoticeResultCollectionFacts,
    val classifications: Map<String, BidNoticeResultClassificationFacts>,
    val hasUnattributedOrOutOfCatalogFailure: Boolean,
)

/** 한 canonical 분류에 적용되는 request/success/no-data/failure 원시 근거다. */
internal data class BidNoticeResultClassificationFacts(
    val bidClassificationNo: String,
    val requestExists: Boolean,
    val hasSuccessfulEvidence: Boolean,
    val hasNoDataEvidence: Boolean,
    val hasFailureEvidence: Boolean,
    val hasResults: Boolean,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    val updatedAt: OffsetDateTime?,
)

internal data class BidNoticeResultCollectionFacts(
    val hasCurrentFailure: Boolean,
    val lastSourceJobStatus: NaraSourcePayloadJobStatus?,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    val hasResults: Boolean,
    val updatedAt: OffsetDateTime?,
)
