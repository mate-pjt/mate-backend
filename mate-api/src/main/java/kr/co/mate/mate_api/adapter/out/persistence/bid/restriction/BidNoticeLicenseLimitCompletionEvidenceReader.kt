package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeLicenseLimitCompletionInput
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionObservationInput
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionObservationPolicy
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublishedState
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionQueryScope
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionResponseObservation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 업종 제한 작업을 끝내기 전에 이번 실행의 원문·업종 계층·실패·이전 공식 결과를 한꺼번에 검증한다. */
@Repository
class BidNoticeLicenseLimitCompletionEvidenceReader(
    private val dsl: DSLContext,
    private val finalIndustryReader: BidNoticeLicenseLimitSourceFinalIndustryReader,
    private val observationReader: BidNoticeRestrictionObservationPersistenceReader,
    private val observationPolicy: BidNoticeRestrictionObservationPolicy,
) {
    /**
     * 공고 잠금 뒤 원문·계층을 검증하여 실제 수집 시각에 따른 게시와 진단 변경을 만든다.
     *
     * @param collectionRunId 완료 transaction이 잠근 수집 실행
     * @return 선택한 원문들의 전체 업종 및 독립적인 게시·진단·실행 결과. 미응답은 정상 부재가 아니다.
     * @throws IllegalArgumentException 원문·작업·업종 부모 연결 또는 관측 기준이 일치하지 않는 경우
     * @throws MateException 필수 저장 값이나 실행 대상 공고를 찾지 못한 경우
     */
    fun lockAndRead(collectionRunId: Long): BidNoticeLicenseLimitCompletionInput {
        val runNotices = lockRunNotices(collectionRunId)
        val runNoticeIds = runNotices.map(RunNotice::bidNoticeId).toSet()
        val noticeIdByKey = runNotices.associate { (it.bidNtceNo to it.bidNtceOrd) to it.bidNoticeId }
        val payloads = readAndValidatePayloadJobs(collectionRunId)
        val hierarchy = readAndValidateHierarchy(payloads, noticeIdByKey)
        val sources = observationReader.readSources(BidNoticeEnrichmentType.LICENSE_LIMIT, collectionRunId)
        require(sources.keys == payloads.map { it.id }.toSet()) { "업종 관측 원문 범위가 검증된 원문과 다릅니다." }
        val failures = readSourceFailures(sources, noticeIdByKey)
        val completePairs =
            hierarchy.groups
                .filter {
                    it.mappedToNotice &&
                        (it.bidNoticeId to it.sourcePayloadId) !in hierarchy.incompletePairs &&
                        sources.getValue(it.sourcePayloadId).status != "FAILED"
                }.groupBy { it.bidNoticeId }
                .mapValues { (_, groups) -> groups.map { it.sourcePayloadId }.toSet() }
        val individualIndustries = finalIndustryReader.readIndividualSources(completePairs)
        val emptyFinalPairs = individualIndustries.filterValues { it.isEmpty() }.keys
        val incompletePairs = hierarchy.incompletePairs + emptyFinalPairs
        val groupsBySource = hierarchy.groups.groupBy { it.sourcePayloadId }
        sources.values.filter { it.scope == BidNoticeRestrictionQueryScope.BID_NOTICE }.forEach { source ->
            val target = noticeIdByKey[source.rawKey]
            require(groupsBySource[source.key.sourcePayloadId].orEmpty().all { it.bidNoticeId == target }) {
                "단건 요청 공고와 정규화 결과 공고가 다릅니다."
            }
        }
        val responses =
            sources.values.mapNotNull { source ->
                val directId = noticeIdByKey[source.rawKey]
                if (source.scope == BidNoticeRestrictionQueryScope.BID_NOTICE && directId == null) {
                    require(source.status == "FAILED" || failures[source.key.sourcePayloadId]?.second == true) {
                        "단건 업종 정상 원문이 실행 대상 공고를 가리키지 않습니다."
                    }
                    null
                } else {
                    val ids = if (source.scope == BidNoticeRestrictionQueryScope.BID_NOTICE) setOf(directId!!) else runNoticeIds
                    val groups = groupsBySource[source.key.sourcePayloadId].orEmpty().groupBy { it.bidNoticeId }
                    val failure = failures[source.key.sourcePayloadId]
                    BidNoticeRestrictionResponseObservation(
                        source.key,
                        source.group(directId.takeIf { source.scope == BidNoticeRestrictionQueryScope.BID_NOTICE }),
                        source.pageNo,
                        ids.associateWith { id ->
                            when {
                                source.status != "FAILED" &&
                                    groups[id].orEmpty().isNotEmpty() &&
                                    (id to source.key.sourcePayloadId) !in incompletePairs -> BidNoticeEnrichmentStatus.HAS_ROWS
                                source.status == "FAILED" || id in failure?.first.orEmpty() || failure?.second == true ->
                                    BidNoticeEnrichmentStatus.FETCH_FAILED
                                (id to source.key.sourcePayloadId) in incompletePairs -> BidNoticeEnrichmentStatus.UNKNOWN
                                source.status != "FAILED" && (source.itemCount == 0 || groups.isNotEmpty()) ->
                                    BidNoticeEnrichmentStatus.NO_ROWS
                                else -> BidNoticeEnrichmentStatus.UNKNOWN
                            }
                        },
                    )
                }
            }
        val currentStates = readCurrentStates(runNoticeIds)
        val keys = observationReader.readKeys(BidNoticeEnrichmentType.LICENSE_LIMIT, runNoticeIds)
        val observationInput =
            BidNoticeRestrictionObservationInput(
                collectionRunId,
                observationReader.readStartedAt(collectionRunId),
                runNoticeIds,
                responses,
                keys.published,
                keys.diagnostics,
                unassignedFailureKeys = failures.filterValues { it.second }.keys.map { sources.getValue(it).key },
            )
        val selection = observationPolicy.select(observationInput)
        val finalHas = selection.successesByNoticeId.filterValues { it.outcome == BidNoticeEnrichmentStatus.HAS_ROWS }
        // 선택된 모든 페이지의 업종 후보를 합친 뒤 기존 표시 규칙을 한 번 적용한다.
        val finalIndustries = finalIndustryReader.readSources(finalHas.mapValues { it.value.sourcePayloadIds })
        require(finalIndustries.values.all { it.isNotEmpty() }) { "선택한 정상 업종 원문의 표시 목록이 비었습니다." }
        return BidNoticeLicenseLimitCompletionInput(
            collectionRunId = collectionRunId,
            runNoticeIds = runNoticeIds,
            sourcePayloadIdByNoticeId = finalHas.mapValues { it.value.key.sourcePayloadId },
            finalIndustriesByNoticeId = finalIndustries,
            identifiedFailureNoticeIds = emptySet(),
            hasUnidentifiedFailure = false,
            unknownNoticeIds = emptySet(),
            publishedStates = currentStates.publishedStates,
            errorMessages =
                selection.diagnosticsByNoticeId
                    .filter { (id, diagnostic) ->
                        diagnostic.status == BidNoticeEnrichmentStatus.UNKNOWN &&
                            (id to diagnostic.key.sourcePayloadId) in emptyFinalPairs
                    }.mapValues { "면허제한 원문에서 공개 가능한 최종 업종을 구성하지 못했습니다." },
            staleNoticeIds =
                selection.operationOutcomesByNoticeId
                    .filterValues {
                        it == BidNoticeEnrichmentStatus.HAS_ROWS ||
                            it == BidNoticeEnrichmentStatus.NO_ROWS
                    }.keys -
                    selection.successesByNoticeId.keys,
            observations = selection,
        )
    }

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
                    required(row[BID_NOTICES.ID], "잠근 공고 ID가 없습니다."),
                    required(row[BID_NOTICES.BID_NTCE_NO], "잠근 공고 번호가 없습니다."),
                    required(row[BID_NOTICES.BID_NTCE_ORD], "잠근 공고 차수가 없습니다."),
                )
            }

    /** 이번 실행의 업종 원문과 공통 처리 Job이 같은 실행·작업을 가리키고 모두 종료됐는지 확인한다. */
    private fun readAndValidatePayloadJobs(collectionRunId: Long): List<PayloadFact> {
        val jobs =
            dsl
                .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID, NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS)
                .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq(OPERATION))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .fetch()
        val rows =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_SCOPE,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_NO,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD,
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FETCHED_AT,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT,
                ).from(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
                .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                .where(
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID
                        .eq(collectionRunId)
                        .or(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(collectionRunId)),
                ).and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .fetch()
        val terminalStatuses =
            NaraSourcePayloadJobStatus.entries
                .filter { it.isTerminal() }
                .map(NaraSourcePayloadJobStatus::name)
                .toSet()
        require(jobs.all { it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS] in terminalStatuses }) {
            "업종 제한 completion에는 terminal Job만 포함할 수 있습니다."
        }
        val jobIds = jobs.map { required(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID], "업종 제한 Job ID가 없습니다.") }.toSet()
        val payloadFacts =
            rows.map { row ->
                require(row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID] == collectionRunId) {
                    "업종 제한 payload와 Job의 collection run이 다릅니다."
                }
                require(row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION] == OPERATION) {
                    "업종 제한 payload operation이 LICENSE_LIMIT이 아닙니다."
                }
                require(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID] == collectionRunId) {
                    "업종 제한 payload와 Job의 collection run이 다릅니다."
                }
                require(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION] == OPERATION) {
                    "업종 제한 Job operation이 LICENSE_LIMIT이 아닙니다."
                }
                require(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE] == OPERATION) {
                    "업종 제한 Job payload type이 LICENSE_LIMIT이 아닙니다."
                }
                val status = parseJobStatus(required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "업종 제한 Job 상태가 없습니다."))
                require(status.isTerminal()) { "업종 제한 payload Job이 terminal 상태가 아닙니다." }
                PayloadFact(
                    id = required(row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID], "업종 제한 payload ID가 없습니다."),
                    processingJobId =
                        required(
                            row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSING_JOB_ID],
                            "업종 제한 payload Job ID가 없습니다.",
                        ),
                    requestScope = required(row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_SCOPE], "업종 제한 요청 범위가 없습니다."),
                    rawBidNtceNo = row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_NO],
                    rawBidNtceOrd = row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD],
                    fetchedAt = required(row[BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FETCHED_AT], "업종 제한 수집 시각이 없습니다."),
                    jobStatus = status,
                    failedItemCount = required(row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT], "업종 제한 실패 건수가 없습니다."),
                )
            }
        require(jobIds == payloadFacts.map(PayloadFact::processingJobId).toSet()) {
            "업종 제한 payload와 공통 Job의 run 범위가 일치하지 않습니다. jobs=$jobIds"
        }
        return payloadFacts
    }

    /** 원문별 그룹·요구조건·허용 업종의 부모와 원천이 끊기거나 서로 다른 원문을 가리키지 않는지 확인한다. */
    private fun readAndValidateHierarchy(
        payloads: List<PayloadFact>,
        noticeIdByKey: Map<Pair<String, String>, Long>,
    ): HierarchyFacts {
        if (payloads.isEmpty()) return HierarchyFacts(emptyList(), emptySet())
        val payloadIds = payloads.map(PayloadFact::id).toSet()
        val groups =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.ID,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_NO,
                    BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_ORD,
                ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
                .where(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.`in`(payloadIds))
                .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
                .fetch { row ->
                    val rawKey =
                        required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_NO], "면허제한 그룹 공고 번호가 없습니다.") to
                            required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_ORD], "면허제한 그룹 공고 차수가 없습니다.")
                    val expectedNoticeId =
                        noticeIdByKey[rawKey]
                            ?: persistenceError("면허제한 그룹이 현재 run 공고 집합 밖을 가리킵니다. key=$rawKey")
                    val storedNoticeId = row[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID]
                    require(storedNoticeId == null || storedNoticeId == expectedNoticeId) {
                        "면허제한 그룹 공고 ID와 원문 key가 일치하지 않습니다. key=$rawKey"
                    }
                    GroupFact(
                        id = required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.ID], "면허제한 그룹 ID가 없습니다."),
                        bidNoticeId = expectedNoticeId,
                        sourcePayloadId = required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID], "면허제한 그룹 root payload가 없습니다."),
                        mappedToNotice = storedNoticeId != null,
                    )
                }
        val requirements =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID,
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT,
                ).from(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
                .where(
                    BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID
                        .`in`(groups.map(GroupFact::id))
                        .or(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID.`in`(payloadIds)),
                ).fetch { row ->
                    RequirementFact(
                        id = required(row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID], "면허제한 요구조건 ID가 없습니다."),
                        groupId = required(row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID], "면허제한 요구조건 parent가 없습니다."),
                        sourcePayloadId = required(row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID], "면허제한 요구조건 root가 없습니다."),
                        active = row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT] == null,
                    )
                }
        val groupsById = groups.associateBy(GroupFact::id)
        requirements.filter(RequirementFact::active).forEach { requirement ->
            val group = groupsById[requirement.groupId] ?: persistenceError("활성 면허제한 요구조건의 활성 parent group이 없습니다.")
            require(requirement.sourcePayloadId == group.sourcePayloadId) {
                "면허제한 요구조건과 parent group의 source root가 다릅니다. requirementId=${requirement.id}"
            }
        }
        val requirementById = requirements.associateBy(RequirementFact::id)
        val activeAllowed =
            dsl
                .select(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID)
                .from(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES)
                .where(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID.`in`(requirementById.keys))
                .and(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.DELETED_AT.isNull)
                .fetch(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID)
                .filterNotNull()
        activeAllowed.forEach { requirementId ->
            require(requirementById[requirementId]?.active == true) {
                "활성 허용 업종의 활성 parent requirement가 없습니다. requirementId=$requirementId"
            }
        }
        val activeRequirementGroupIds = requirements.filter(RequirementFact::active).map(RequirementFact::groupId).toSet()
        val incompletePairs =
            groups
                .filter { !it.mappedToNotice || it.id !in activeRequirementGroupIds }
                .map { it.bidNoticeId to it.sourcePayloadId }
                .toSet()
        return HierarchyFacts(groups, incompletePairs)
    }

    /** 원문마다 실패를 귀속하며, 공고 미식별 또는 partial 건수 누락은 별도 전체 실패 근거로 전달한다. */
    private fun readSourceFailures(
        sources: Map<Long, RestrictionStoredObservation>,
        noticeIdByKey: Map<Pair<String, String>, Long>,
    ): Map<Long, Pair<Set<Long>, Boolean>> {
        if (sources.isEmpty()) return emptyMap()
        val rows =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO,
                    BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD,
                ).from(BID_NOTICE_LICENSE_LIMIT_FAILURES)
                .where(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID.`in`(sources.keys))
                .and(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
                .fetch()
                .groupBy { it[BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID]!! }
        return sources.mapValues { (id, source) ->
            val failureKeys =
                rows[id].orEmpty().map {
                    it[BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO] to it[BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD]
                } + if (source.status == "FAILED") listOf(source.rawKey) else emptyList()
            failureKeys.mapNotNull { noticeIdByKey[it] }.toSet() to
                (
                    failureKeys.any { noticeIdByKey[it] == null } ||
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
                    BID_NOTICES.IS_INDUSTRY_RESTRICTED,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID,
                    BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID,
                ).from(BID_NOTICES)
                .leftJoin(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                .on(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .leftJoin(BID_NOTICE_ENRICHMENT_STATUSES)
                .on(
                    BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID
                        .eq(BID_NOTICES.ID)
                        .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(BidNoticeEnrichmentType.LICENSE_LIMIT.name))
                        .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull),
                ).where(BID_NOTICES.ID.`in`(runNoticeIds))
                .fetch()
        val publishedStates = mutableMapOf<Long, BidNoticeRestrictionPublishedState>()
        val publicationRunIds = mutableMapOf<Long, Long>()
        val attemptRunIds = mutableMapOf<Long, Long>()
        rows.forEach { row ->
            val bidNoticeId = required(row[BID_NOTICES.ID], "현재 업종 상태 공고 ID가 없습니다.")
            val booleanValue = required(row[BID_NOTICES.IS_INDUSTRY_RESTRICTED], "업종 제한 boolean이 없습니다.")
            val outcome = row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME]
            if (outcome == null) {
                require(!booleanValue) { "공식 업종 publication 없이 제한 boolean이 true일 수 없습니다. bidNoticeId=$bidNoticeId" }
            } else {
                val parsedOutcome = parsePublishedOutcome(outcome)
                publishedStates[bidNoticeId] = BidNoticeRestrictionPublishedState(parsedOutcome, booleanValue)
                publicationRunIds[bidNoticeId] =
                    required(row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID], "업종 publication run ID가 없습니다.")
            }
            row[BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID]?.let { attemptRunIds[bidNoticeId] = it }
        }
        return CurrentStates(publishedStates, publicationRunIds, attemptRunIds)
    }

    /** 저장된 작업 상태가 지원 enum인지 검증하고 손상은 내부 저장 오류로 거절한다. */
    private fun parseJobStatus(value: String): NaraSourcePayloadJobStatus =
        runCatching { NaraSourcePayloadJobStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 업종 원문 작업 상태입니다.") }

    private fun parsePublishedOutcome(value: String): BidNoticeEnrichmentStatus =
        runCatching { BidNoticeEnrichmentStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 업종 publication outcome입니다. outcome=$value") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun NaraSourcePayloadJobStatus.isSuccessful(): Boolean =
        this == NaraSourcePayloadJobStatus.PROCESSED || this == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED

    private fun NaraSourcePayloadJobStatus.isTerminal(): Boolean = isSuccessful() || this == NaraSourcePayloadJobStatus.FAILED

    private data class RunNotice(
        val bidNoticeId: Long,
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    private data class PayloadFact(
        val id: Long,
        val processingJobId: Long,
        val requestScope: String,
        val rawBidNtceNo: String?,
        val rawBidNtceOrd: String?,
        val fetchedAt: OffsetDateTime,
        val jobStatus: NaraSourcePayloadJobStatus,
        val failedItemCount: Int,
    )

    private data class GroupFact(
        val id: Long,
        val bidNoticeId: Long,
        val sourcePayloadId: Long,
        val mappedToNotice: Boolean,
    )

    private data class RequirementFact(
        val id: Long,
        val groupId: Long,
        val sourcePayloadId: Long,
        val active: Boolean,
    )

    private data class HierarchyFacts(
        val groups: List<GroupFact>,
        val incompletePairs: Set<Pair<Long, Long>>,
    )

    private data class CurrentStates(
        val publishedStates: Map<Long, BidNoticeRestrictionPublishedState>,
        val publicationRunIds: Map<Long, Long>,
        val attemptRunIds: Map<Long, Long>,
    )

    private companion object {
        const val OPERATION = "LICENSE_LIMIT"
        const val RESOLUTION_OPEN = "OPEN"
        const val WINDOW_SCOPE = "WINDOW"
        const val BID_NOTICE_SCOPE = "BID_NOTICE"
    }
}
