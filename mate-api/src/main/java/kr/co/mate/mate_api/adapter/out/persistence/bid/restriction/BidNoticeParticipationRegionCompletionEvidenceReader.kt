package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeParticipationRegionCompletionInput
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeParticipationRegionItem
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublishedState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 지역 제한 완료에 필요한 source 근거를 set 단위로 검증하고 공고를 같은 순서로 잠근다. */
@Repository
class BidNoticeParticipationRegionCompletionEvidenceReader(
    private val dsl: DSLContext,
) {
    fun lockAndRead(collectionRunId: Long): BidNoticeParticipationRegionCompletionInput {
        val runNoticeRows = lockRunNotices(collectionRunId)
        val runNoticeIds = runNoticeRows.map(RunNotice::bidNoticeId).toSet()
        val noticeIdByKey = runNoticeRows.associate { (it.bidNtceNo to it.bidNtceOrd) to it.bidNoticeId }
        validatePayloadJobCorrelation(collectionRunId)

        val itemsByNoticeId = readConfirmedItems(collectionRunId, runNoticeIds).groupBy(BidNoticeParticipationRegionItem::bidNoticeId)
        val failures = readFailures(collectionRunId, noticeIdByKey)
        val currentStates = readCurrentStates(runNoticeIds)
        val activeItemRunIdsByNoticeId = readActiveItemRunIdsByNoticeId(runNoticeIds)
        val staleNoticeIds = findStaleNoticeIds(collectionRunId, runNoticeIds, currentStates, activeItemRunIdsByNoticeId)

        return BidNoticeParticipationRegionCompletionInput(
            collectionRunId = collectionRunId,
            runNoticeIds = runNoticeIds,
            itemsByNoticeId = itemsByNoticeId,
            identifiedFailureNoticeIds = failures.identifiedNoticeIds,
            hasUnidentifiedFailure = failures.hasUnidentifiedFailure,
            unknownNoticeIds = emptySet(),
            publishedStates = currentStates.publishedStates,
            errorMessages = failures.errorMessages,
            staleNoticeIds = staleNoticeIds,
        )
    }

    /** 동일 공고를 다루는 완료 transaction들이 언제나 공고 ID 오름차순으로 경쟁하게 한다. */
    private fun lockRunNotices(collectionRunId: Long): List<RunNotice> =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICES)
            .where(
                BID_NOTICES.ID.`in`(
                    dsl
                        .select(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
                        .from(NARA_COLLECTION_RUN_NOTICES)
                        .where(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(collectionRunId))
                        .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull),
                ),
            ).and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.ID.asc())
            .forUpdate()
            .fetch { row ->
                RunNotice(
                    bidNoticeId = required(row[BID_NOTICES.ID], "잠근 공고 ID가 없습니다."),
                    bidNtceNo = required(row[BID_NOTICES.BID_NTCE_NO], "잠근 공고 번호가 없습니다."),
                    bidNtceOrd = required(row[BID_NOTICES.BID_NTCE_ORD], "잠근 공고 차수가 없습니다."),
                )
            }

    /** payload와 공통 Job이 같은 run·operation의 1:1 terminal 근거인지 첫 계획 전에 확인한다. */
    private fun validatePayloadJobCorrelation(collectionRunId: Long) {
        val jobRows =
            dsl
                .select(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                ).from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .fetch()
        val payloadRows =
            dsl
                .select(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                ).from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(OPERATION))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetch()

        val terminalStatuses = TERMINAL_JOB_STATUSES.map(NaraSourcePayloadJobStatus::name).toSet()
        val jobIds = jobRows.map { required(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID], "지역 Job ID가 없습니다.") }.toSet()
        val payloadJobIds =
            payloadRows
                .map { row ->
                    require(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID] == collectionRunId) {
                        "참가가능지역 payload와 Job의 collection run이 다릅니다."
                    }
                    require(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION] == OPERATION) {
                        "참가가능지역 payload와 Job의 operation이 다릅니다."
                    }
                    require(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE] == OPERATION) {
                        "참가가능지역 payload와 Job의 payload type이 다릅니다."
                    }
                    required(row[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID], "지역 payload Job ID가 없습니다.")
                }.toSet()

        require(jobRows.all { it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS] in terminalStatuses }) {
            "참가가능지역 completion에는 terminal Job만 포함할 수 있습니다."
        }
        require(jobIds == payloadJobIds) {
            "참가가능지역 payload와 공통 Job의 run 범위가 일치하지 않습니다. jobs=$jobIds, payloadJobs=$payloadJobIds"
        }
    }

    private fun readConfirmedItems(
        collectionRunId: Long,
        runNoticeIds: Set<Long>,
    ): List<BidNoticeParticipationRegionItem> {
        if (runNoticeIds.isEmpty()) return emptyList()
        return dsl
            .select(
                BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID,
                BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID,
                BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME,
                BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME,
                BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS,
                BID_NOTICE_PARTICIPATION_REGIONS.LIMIT_SEQUENCE_NO,
            ).from(BID_NOTICE_PARTICIPATION_REGIONS)
            .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID))
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.`in`(runNoticeIds))
            .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(OPERATION))
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(OPERATION))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(OPERATION))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(SUCCESS_JOB_STATUSES.map(NaraSourcePayloadJobStatus::name)))
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.asc(),
                BID_NOTICE_PARTICIPATION_REGIONS.LIMIT_SEQUENCE_NO.asc().nullsLast(),
                BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME.asc(),
                BID_NOTICE_PARTICIPATION_REGIONS.ID.asc(),
            ).fetch { row ->
                BidNoticeParticipationRegionItem(
                    bidNoticeId = required(row[BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID], "지역 row 공고 ID가 없습니다."),
                    regionId = row[BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID],
                    sourcePayloadId = required(row[BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID], "지역 row source payload ID가 없습니다."),
                    rawRegionName = required(row[BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME], "지역 row 원문명이 없습니다."),
                    normalizedRegionName = row[BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME],
                    mappingStatus =
                        parseMappingStatus(
                            required(row[BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS], "지역 row 매핑 상태가 없습니다."),
                        ),
                    limitSequenceNo = row[BID_NOTICE_PARTICIPATION_REGIONS.LIMIT_SEQUENCE_NO],
                )
            }
    }

    private fun readFailures(
        collectionRunId: Long,
        noticeIdByKey: Map<Pair<String, String>, Long>,
    ): FailureEvidence {
        val failedPayloadKeys =
            dsl
                .select(
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO,
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD,
                ).from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(OPERATION))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(NaraSourcePayloadJobStatus.FAILED.name))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .fetch {
                    it[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO] to
                        it[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD]
                }
        val failureRows =
            dsl
                .select(
                    BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO,
                    BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                ).from(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
                .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID))
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(OPERATION))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(TERMINAL_JOB_STATUSES.map(NaraSourcePayloadJobStatus::name)))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .fetch { row ->
                    FailureKey(
                        rawBidNtceNo = row[BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO],
                        rawBidNtceOrd = row[BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD],
                        jobStatus = required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "지역 실패 Job 상태가 없습니다."),
                    )
                }
        val partialFailedWorkCount =
            dsl
                .select(
                    org.jooq.impl.DSL
                        .coalesce(
                            org.jooq.impl.DSL
                                .sum(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT),
                            0,
                        ),
                ).from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(OPERATION))
                .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .fetchOne(0, Int::class.java) ?: 0

        val failureKeys = failureRows.map { it.rawBidNtceNo to it.rawBidNtceOrd }
        val allKeys = failedPayloadKeys + failureKeys
        val identifiedNoticeIds =
            allKeys
                .mapNotNull { (number, order) ->
                    if (number == null || order == null) null else noticeIdByKey[number to order]
                }.toSet()
        val hasUnidentifiedFailure =
            allKeys.any { (number, order) -> number == null || order == null || noticeIdByKey[number to order] == null } ||
                partialFailedWorkCount >
                failureRows.count { it.jobStatus == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name }
        val errorMessages =
            identifiedNoticeIds.associateWith { "참가가능지역 수집 또는 정규화 실패 근거가 확인되었습니다." }

        return FailureEvidence(identifiedNoticeIds, hasUnidentifiedFailure, errorMessages)
    }

    private fun readCurrentStates(runNoticeIds: Set<Long>): CurrentStates {
        if (runNoticeIds.isEmpty()) return CurrentStates(emptyMap(), emptyMap(), emptyMap())
        val rows =
            dsl
                .select(
                    BID_NOTICES.ID,
                    BID_NOTICES.IS_LOCAL_RESTRICTED,
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME,
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID,
                    BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID,
                ).from(BID_NOTICES)
                .leftJoin(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
                .on(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .leftJoin(BID_NOTICE_ENRICHMENT_STATUSES)
                .on(
                    BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID
                        .eq(BID_NOTICES.ID)
                        .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(BidNoticeEnrichmentType.PARTICIPATION_REGION.name))
                        .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull),
                ).where(BID_NOTICES.ID.`in`(runNoticeIds))
                .fetch()
        val publishedStates = mutableMapOf<Long, BidNoticeRestrictionPublishedState>()
        val publicationRunIds = mutableMapOf<Long, Long>()
        val attemptRunIds = mutableMapOf<Long, Long>()
        rows.forEach { row ->
            val bidNoticeId = required(row[BID_NOTICES.ID], "현재 상태 공고 ID가 없습니다.")
            val booleanValue = required(row[BID_NOTICES.IS_LOCAL_RESTRICTED], "지역 제한 boolean이 없습니다.")
            val outcome = row[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME]
            if (outcome == null) {
                require(!booleanValue) { "공식 지역 publication 없이 제한 boolean이 true일 수 없습니다. bidNoticeId=$bidNoticeId" }
            } else {
                val parsedOutcome = parsePublishedOutcome(outcome)
                publishedStates[bidNoticeId] = BidNoticeRestrictionPublishedState(parsedOutcome, booleanValue)
                publicationRunIds[bidNoticeId] =
                    required(
                        row[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID],
                        "공식 지역 publication run ID가 없습니다.",
                    )
            }
            row[BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID]?.let { attemptRunIds[bidNoticeId] = it }
        }
        return CurrentStates(publishedStates, publicationRunIds, attemptRunIds)
    }

    /** semantic identity upsert로 일부 행이 더 최신 source에 넘어갔으면 이전 run의 축소 집합을 게시하지 않는다. */
    private fun readActiveItemRunIdsByNoticeId(runNoticeIds: Set<Long>): Map<Long, Set<Long>> {
        if (runNoticeIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID,
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
            ).from(BID_NOTICE_PARTICIPATION_REGIONS)
            .join(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.SOURCE_PAYLOAD_ID))
            .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.`in`(runNoticeIds))
            .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.eq(OPERATION))
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetch { row ->
                required(row[BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID], "active 지역 row 공고 ID가 없습니다.") to
                    required(
                        row[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                        "active 지역 row source run ID가 없습니다.",
                    )
            }.groupBy({ it.first }, { it.second })
            .mapValues { (_, runIds) -> runIds.toSet() }
    }

    private fun findStaleNoticeIds(
        collectionRunId: Long,
        runNoticeIds: Set<Long>,
        states: CurrentStates,
        activeItemRunIdsByNoticeId: Map<Long, Set<Long>>,
    ): Set<Long> {
        val comparedRunIds =
            (
                states.publicationRunIds.values +
                    states.attemptRunIds.values +
                    activeItemRunIdsByNoticeId.values.flatten() +
                    collectionRunId
            ).toSet()
        val runOrders = readRunOrders(comparedRunIds)
        val incoming = required(runOrders[collectionRunId], "현재 지역 completion run 순서를 찾을 수 없습니다.")
        return runNoticeIds.filterTo(mutableSetOf()) { bidNoticeId ->
            (
                sequenceOf(states.publicationRunIds[bidNoticeId], states.attemptRunIds[bidNoticeId]).filterNotNull() +
                    activeItemRunIdsByNoticeId[bidNoticeId].orEmpty().asSequence()
            ).map { required(runOrders[it], "기존 지역 상태 run 순서를 찾을 수 없습니다. runId=$it") }
                .any { it > incoming }
        }
    }

    private fun readRunOrders(collectionRunIds: Set<Long>): Map<Long, CollectionRunOrder> {
        if (collectionRunIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                NARA_COLLECTION_RUNS.ID,
                NARA_COLLECTION_RUNS.WINDOW_END,
                NARA_COLLECTION_RUNS.WINDOW_START,
                NARA_COLLECTION_RUNS.STARTED_AT,
            ).from(NARA_COLLECTION_RUNS)
            .where(NARA_COLLECTION_RUNS.ID.`in`(collectionRunIds))
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .fetchMap(
                { required(it[NARA_COLLECTION_RUNS.ID], "수집 실행 ID가 없습니다.") },
                {
                    CollectionRunOrder(
                        windowEnd = required(it[NARA_COLLECTION_RUNS.WINDOW_END], "수집 실행 windowEnd가 없습니다."),
                        windowStart = required(it[NARA_COLLECTION_RUNS.WINDOW_START], "수집 실행 windowStart가 없습니다."),
                        startedAt = required(it[NARA_COLLECTION_RUNS.STARTED_AT], "수집 실행 startedAt이 없습니다."),
                        collectionRunId = required(it[NARA_COLLECTION_RUNS.ID], "수집 실행 ID가 없습니다."),
                    )
                },
            )
    }

    private fun parsePublishedOutcome(value: String): BidNoticeEnrichmentStatus =
        runCatching { BidNoticeEnrichmentStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 지역 publication outcome입니다. outcome=$value") }

    private fun parseMappingStatus(value: String): BidNoticeParticipationRegionMappingStatus =
        runCatching { BidNoticeParticipationRegionMappingStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 참가가능지역 매핑 상태입니다. status=$value") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class RunNotice(
        val bidNoticeId: Long,
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    private data class FailureEvidence(
        val identifiedNoticeIds: Set<Long>,
        val hasUnidentifiedFailure: Boolean,
        val errorMessages: Map<Long, String>,
    )

    private data class FailureKey(
        val rawBidNtceNo: String?,
        val rawBidNtceOrd: String?,
        val jobStatus: String,
    )

    private data class CurrentStates(
        val publishedStates: Map<Long, BidNoticeRestrictionPublishedState>,
        val publicationRunIds: Map<Long, Long>,
        val attemptRunIds: Map<Long, Long>,
    )

    private data class CollectionRunOrder(
        val windowEnd: OffsetDateTime,
        val windowStart: OffsetDateTime,
        val startedAt: OffsetDateTime,
        val collectionRunId: Long,
    ) : Comparable<CollectionRunOrder> {
        override fun compareTo(other: CollectionRunOrder): Int =
            compareValuesBy(
                this,
                other,
                CollectionRunOrder::windowEnd,
                CollectionRunOrder::windowStart,
                CollectionRunOrder::startedAt,
                CollectionRunOrder::collectionRunId,
            )
    }

    private companion object {
        private const val OPERATION = "PARTICIPATION_REGION"
        private const val RESOLUTION_OPEN = "OPEN"
        private val SUCCESS_JOB_STATUSES =
            setOf(NaraSourcePayloadJobStatus.PROCESSED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        private val TERMINAL_JOB_STATUSES = SUCCESS_JOB_STATUSES + NaraSourcePayloadJobStatus.FAILED
    }
}
