package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeParticipationRegionCompletionInput
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeParticipationRegionItem
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionObservationInput
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionObservationPolicy
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublishedState
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionQueryScope
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionResponseObservation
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
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 지역 제한 완료에 필요한 source 근거를 set 단위로 검증하고 공고를 같은 순서로 잠근다. */
@Repository
class BidNoticeParticipationRegionCompletionEvidenceReader(
    private val dsl: DSLContext,
    private val observationReader: BidNoticeRestrictionObservationPersistenceReader,
    private val observationPolicy: BidNoticeRestrictionObservationPolicy,
) {
    /**
     * 공고를 같은 순서로 잠그고 현재 실행의 응답·실패·기존 게시 결과를 완료 판단에 전달한다.
     *
     * @param collectionRunId 완료 transaction이 잠근 수집 실행의 ID
     * @return 미응답 공고를 포함한 완료 근거. 대상 공고가 없으면 공고별 근거도 비어 있다.
     * @throws IllegalArgumentException 원문과 처리 Job의 실행·종류·종료 상태가 일치하지 않는 경우
     * @throws MateException 필수 저장 값 또는 단건 응답의 실행 대상 공고를 찾지 못한 경우
     */
    fun lockAndRead(collectionRunId: Long): BidNoticeParticipationRegionCompletionInput {
        // 같은 공고를 다루는 완료 작업의 순서를 고정한 뒤 원문과 처리 결과의 연결을 검증한다.
        val runNoticeRows = lockRunNotices(collectionRunId)
        val runNoticeIds = runNoticeRows.map(RunNotice::bidNoticeId).toSet()
        val noticeIdByKey = runNoticeRows.associate { (it.bidNtceNo to it.bidNtceOrd) to it.bidNoticeId }
        val payloads = readAndValidatePayloadJobs(collectionRunId)

        val sources = observationReader.readSources(BidNoticeEnrichmentType.PARTICIPATION_REGION, collectionRunId)
        require(sources.keys == payloads.map { it.id }.toSet()) { "지역 관측 원문 범위가 검증된 원문과 다릅니다." }
        val legacyItems = readConfirmedItems(collectionRunId, runNoticeIds)
        val receipts = readReceiptCounts(sources.keys)
        val sourceItems = readSourceItems(sources.keys, runNoticeIds)
        val allItems = sourceItems + legacyItems.filter { it.sourcePayloadId !in receipts }
        val itemsBySource = allItems.groupBy { it.sourcePayloadId }
        sources.values.filter { it.scope == BidNoticeRestrictionQueryScope.BID_NOTICE }.forEach { source ->
            val target = noticeIdByKey[source.rawKey]
            require(itemsBySource[source.key.sourcePayloadId].orEmpty().all { it.bidNoticeId == target }) {
                "단건 요청 공고와 정규화 결과 공고가 다릅니다."
            }
        }
        val missingRecordedItems = receipts.filter { (id, count) -> count > 0 && sourceItems.none { it.sourcePayloadId == id } }.keys
        val failures = readSourceFailures(sources, noticeIdByKey)
        // 과거 전역 행의 일부가 다른 원문으로 이동한 경우에는 축소 집합을 정상 결과로 만들지 않는다.
        val damagedSources =
            sources
                .filter { (id, source) ->
                    id !in receipts && source.succeededItemCount > itemsBySource[id].orEmpty().size
                }.keys
        val damagedNoticeIds =
            sources
                .filterKeys { it in damagedSources }
                .values
                .flatMap { source ->
                    if (source.scope == BidNoticeRestrictionQueryScope.WINDOW) runNoticeIds else listOfNotNull(noticeIdByKey[source.rawKey])
                }.toSet()
        val intactNoticeIds =
            sources
                .filterKeys { it !in damagedSources }
                .values
                .flatMap { source ->
                    if (source.scope == BidNoticeRestrictionQueryScope.WINDOW) runNoticeIds else listOfNotNull(noticeIdByKey[source.rawKey])
                }.toSet()
        val legacyBlocked = damagedNoticeIds - intactNoticeIds
        val eligibleIds = runNoticeIds - legacyBlocked
        val responses =
            sources.values
                .mapNotNull { source ->
                    val directId = noticeIdByKey[source.rawKey]
                    if (source.scope == BidNoticeRestrictionQueryScope.BID_NOTICE && directId == null) {
                        require(source.status == "FAILED" || failures[source.key.sourcePayloadId]?.second == true) {
                            "단건 지역 정상 원문이 실행 대상 공고를 가리키지 않습니다."
                        }
                        null
                    } else if (source.key.sourcePayloadId in damagedSources) {
                        null
                    } else {
                        val ids = if (source.scope == BidNoticeRestrictionQueryScope.BID_NOTICE) setOf(directId!!) else eligibleIds
                        val rows = itemsBySource[source.key.sourcePayloadId].orEmpty().groupBy { it.bidNoticeId }
                        val failure = failures[source.key.sourcePayloadId]
                        BidNoticeRestrictionResponseObservation(
                            source.key,
                            source.group(directId.takeIf { source.scope == BidNoticeRestrictionQueryScope.BID_NOTICE }),
                            source.pageNo,
                            (ids intersect eligibleIds).associateWith { id ->
                                when {
                                    source.status != "FAILED" && rows[id].orEmpty().isNotEmpty() -> BidNoticeEnrichmentStatus.HAS_ROWS
                                    source.status == "FAILED" || id in failure?.first.orEmpty() -> BidNoticeEnrichmentStatus.FETCH_FAILED
                                    failure?.second == true -> BidNoticeEnrichmentStatus.FETCH_FAILED
                                    source.key.sourcePayloadId in missingRecordedItems -> BidNoticeEnrichmentStatus.UNKNOWN
                                    source.status != "FAILED" &&
                                        (source.key.sourcePayloadId in receipts || source.itemCount == 0 || rows.isNotEmpty()) ->
                                        BidNoticeEnrichmentStatus.NO_ROWS
                                    else -> BidNoticeEnrichmentStatus.UNKNOWN
                                }
                            },
                        )
                    }
                }.filter { it.outcomesByNoticeId.isNotEmpty() }
        val currentStates = readCurrentStates(runNoticeIds)
        val keys = observationReader.readKeys(BidNoticeEnrichmentType.PARTICIPATION_REGION, eligibleIds)
        val selection =
            observationPolicy.select(
                BidNoticeRestrictionObservationInput(
                    collectionRunId,
                    observationReader.readStartedAt(collectionRunId),
                    eligibleIds,
                    responses,
                    keys.published,
                    keys.diagnostics,
                    unassignedFailureKeys = failures.filterValues { it.second }.keys.map { sources.getValue(it).key },
                ),
            )
        val completedSelection =
            selection.copy(
                operationOutcomesByNoticeId =
                    selection.operationOutcomesByNoticeId + legacyBlocked.associateWith { BidNoticeEnrichmentStatus.UNKNOWN },
            )
        val selectedItems =
            selection.successesByNoticeId
                .filterValues { it.outcome == BidNoticeEnrichmentStatus.HAS_ROWS }
                .mapValues { (id, success) ->
                    // 페이지 사이 같은 지역은 가장 늦게 관측한 행을 한 번만 게시한다.
                    success.sourcePayloadIds
                        .flatMap { itemsBySource[it].orEmpty() }
                        .filter { it.bidNoticeId == id }
                        .groupBy { it.limitSequenceNo to it.rawRegionName }
                        .values
                        .map { duplicates ->
                            require(duplicates.map { it.copy(sourcePayloadId = 1, displayOrder = 0) }.distinct().size == 1) {
                                "서로 다른 원문의 같은 지역 식별자가 다른 정규화 결과를 가리킵니다."
                            }
                            duplicates.maxBy { sources.getValue(it.sourcePayloadId).key }
                        }
                }
        return BidNoticeParticipationRegionCompletionInput(
            collectionRunId = collectionRunId,
            runNoticeIds = runNoticeIds,
            itemsByNoticeId = selectedItems,
            identifiedFailureNoticeIds = emptySet(),
            hasUnidentifiedFailure = false,
            unknownNoticeIds = emptySet(),
            publishedStates = currentStates.publishedStates,
            errorMessages = emptyMap(),
            staleNoticeIds =
                legacyBlocked +
                    (
                        selection.operationOutcomesByNoticeId
                            .filterValues {
                                it == BidNoticeEnrichmentStatus.HAS_ROWS ||
                                    it == BidNoticeEnrichmentStatus.NO_ROWS
                            }.keys -
                            selection.successesByNoticeId.keys
                    ),
            observations = completedSelection,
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
    private fun readAndValidatePayloadJobs(collectionRunId: Long): List<PayloadFact> {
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
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID,
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_SCOPE,
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO,
                    BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD,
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
        return payloadRows.map { row ->
            PayloadFact(
                id = required(row[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID], "지역 원문 ID가 없습니다."),
                requestScope = required(row[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.REQUEST_SCOPE], "지역 원문 조회 범위가 없습니다."),
                rawBidNtceNo = row[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO],
                rawBidNtceOrd = row[BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD],
                jobStatus = required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "지역 원문 처리 상태가 없습니다."),
            )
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

    /** 정규화 기록이 있는 원문과 없는 과거 원문을 구분한다. 0건 기록도 정상 여부는 Job에서 따로 검증한다. */
    private fun readReceiptCounts(sourceIds: Set<Long>): Map<Long, Int> {
        if (sourceIds.isEmpty()) return emptyMap()
        val placeholders = sourceIds.joinToString(",") { "?" }
        return dsl
            .fetch(
                """
                select source_payload_id, succeeded_item_count
                from bid_notice_participation_region_source_receipts where source_payload_id in ($placeholders)
                """.trimIndent(),
                *sourceIds.toTypedArray(),
            ).associate {
                it.get("source_payload_id", Long::class.javaObjectType)!! to
                    it.get("succeeded_item_count", Int::class.javaObjectType)!!
            }
    }

    /** 원문별 불변 정규화 행을 조회하여 전역 identity upsert가 이동해도 전체 게시 집합을 복원한다. */
    private fun readSourceItems(
        sourceIds: Set<Long>,
        noticeIds: Set<Long>,
    ): List<BidNoticeParticipationRegionItem> {
        if (sourceIds.isEmpty()) return emptyList()
        val placeholders = sourceIds.joinToString(",") { "?" }
        return dsl
            .fetch(
                """
                select bid_notice_id, region_id, source_payload_id, raw_region_name,
                       normalized_region_name, mapping_status, limit_sequence_no
                from bid_notice_participation_region_source_items where source_payload_id in ($placeholders)
                """.trimIndent(),
                *sourceIds.toTypedArray(),
            ).map { row ->
                val id = row.get("bid_notice_id", Long::class.javaObjectType)!!
                require(id in noticeIds) { "지역 불변 원문 행이 실행 공고 범위 밖입니다." }
                BidNoticeParticipationRegionItem(
                    id,
                    row.get("region_id", Long::class.javaObjectType),
                    row.get("source_payload_id", Long::class.javaObjectType)!!,
                    row.get("raw_region_name", String::class.java)!!,
                    row.get("normalized_region_name", String::class.java),
                    parseMappingStatus(row.get("mapping_status", String::class.java)!!),
                    row.get("limit_sequence_no", Int::class.javaObjectType),
                )
            }
    }

    /** 실패를 원문마다 귀속한다. 공고를 찾지 못한 실패와 partial 실패 건수의 누락은 별도 전체 실패 근거다. */
    private fun readSourceFailures(
        sources: Map<Long, RestrictionStoredObservation>,
        noticeIdByKey: Map<Pair<String, String>, Long>,
    ): Map<Long, Pair<Set<Long>, Boolean>> {
        if (sources.isEmpty()) return emptyMap()
        val rows =
            dsl
                .select(
                    BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO,
                    BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD,
                ).from(BID_NOTICE_PARTICIPATION_REGION_FAILURES)
                .where(BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID.`in`(sources.keys))
                .and(BID_NOTICE_PARTICIPATION_REGION_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
                .fetch()
                .groupBy { it[BID_NOTICE_PARTICIPATION_REGION_FAILURES.SOURCE_PAYLOAD_ID]!! }
        return sources.mapValues { (id, source) ->
            val keys =
                rows[id].orEmpty().map {
                    it[BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_NO] to
                        it[BID_NOTICE_PARTICIPATION_REGION_FAILURES.RAW_BID_NTCE_ORD]
                } + if (source.status == "FAILED") listOf(source.rawKey) else emptyList()
            val notices = keys.mapNotNull { noticeIdByKey[it] }.toSet()
            notices to (
                keys.any { noticeIdByKey[it] == null } ||
                    (source.status == "PARTIALLY_PROCESSED" && source.failedItemCount > rows[id].orEmpty().size)
            )
        }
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

    private data class PayloadFact(
        val id: Long,
        val requestScope: String,
        val rawBidNtceNo: String?,
        val rawBidNtceOrd: String?,
        val jobStatus: String,
    )

    private data class RunNotice(
        val bidNoticeId: Long,
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    private data class CurrentStates(
        val publishedStates: Map<Long, BidNoticeRestrictionPublishedState>,
        val publicationRunIds: Map<Long, Long>,
        val attemptRunIds: Map<Long, Long>,
    )

    private companion object {
        private const val OPERATION = "PARTICIPATION_REGION"
        private const val RESOLUTION_OPEN = "OPEN"
        private val SUCCESS_JOB_STATUSES =
            setOf(NaraSourcePayloadJobStatus.PROCESSED, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        private val TERMINAL_JOB_STATUSES = SUCCESS_JOB_STATUSES + NaraSourcePayloadJobStatus.FAILED
    }
}
