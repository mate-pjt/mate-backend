package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeLicenseLimitCompletionInput
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeRestrictionPublishedState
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
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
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
) {
    /** 대상 공고를 ID 순서로 잠근 뒤 저장 판단에 필요한 정상·실패·미확정 근거를 만든다. */
    fun lockAndRead(collectionRunId: Long): BidNoticeLicenseLimitCompletionInput {
        val runNotices = lockRunNotices(collectionRunId)
        val runNoticeIds = runNotices.map(RunNotice::bidNoticeId).toSet()
        val noticeIdByKey = runNotices.associate { (it.bidNtceNo to it.bidNtceOrd) to it.bidNoticeId }
        val payloads = readAndValidatePayloadJobs(collectionRunId)
        val hierarchy = readAndValidateHierarchy(payloads, noticeIdByKey)
        val failures = readFailures(collectionRunId, payloads, noticeIdByKey)
        val currentStates = readCurrentStates(runNoticeIds)
        val staleNoticeIds = findStaleNoticeIds(collectionRunId, runNoticeIds, currentStates)

        val canonicalSources = chooseCanonicalSources(payloads, hierarchy)
        val finalIndustries = finalIndustryReader.read(canonicalSources)
        val emptyFinalNoticeIds = finalIndustries.filterValues(List<*>::isEmpty).keys
        val confirmedSources = canonicalSources - emptyFinalNoticeIds
        val confirmedIndustries = finalIndustries - emptyFinalNoticeIds
        val coveredNoticeIds = coveredNoticeIds(payloads, noticeIdByKey, runNoticeIds)
        val incompleteOnlyNoticeIds = hierarchy.groups.map(GroupFact::bidNoticeId).toSet() - canonicalSources.keys
        val baseUnknown = (runNoticeIds - coveredNoticeIds) + incompleteOnlyNoticeIds + emptyFinalNoticeIds
        val unknownNoticeIds =
            if (failures.hasUnidentifiedFailure) {
                emptySet()
            } else {
                baseUnknown - failures.identifiedNoticeIds - confirmedSources.keys
            }
        val errorMessages =
            buildMap {
                failures.identifiedNoticeIds.forEach {
                    put(it, "업종 제한 수집 또는 정규화 실패 근거가 확인되었습니다.")
                }
                unknownNoticeIds.forEach {
                    put(
                        it,
                        if (it in emptyFinalNoticeIds) {
                            "면허제한 source hierarchy에서 공개 가능한 최종 업종을 구성하지 못했습니다."
                        } else {
                            "면허제한 정상 run coverage 또는 완전한 source hierarchy를 확인하지 못했습니다."
                        },
                    )
                }
            }

        return BidNoticeLicenseLimitCompletionInput(
            collectionRunId = collectionRunId,
            runNoticeIds = runNoticeIds,
            sourcePayloadIdByNoticeId = confirmedSources,
            finalIndustriesByNoticeId = confirmedIndustries,
            identifiedFailureNoticeIds = failures.identifiedNoticeIds,
            hasUnidentifiedFailure = failures.hasUnidentifiedFailure,
            unknownNoticeIds = unknownNoticeIds,
            publishedStates = currentStates.publishedStates,
            errorMessages = errorMessages,
            staleNoticeIds = staleNoticeIds,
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

    /** 공고마다 완전한 업종 계층이 있는 정상 원문 중 수집시각과 ID가 가장 최신인 한 벌을 선택한다. */
    private fun chooseCanonicalSources(
        payloads: List<PayloadFact>,
        hierarchy: HierarchyFacts,
    ): Map<Long, Long> {
        val successfulPayloads = payloads.filter { it.jobStatus.isSuccessful() }.associateBy(PayloadFact::id)
        return hierarchy.groups
            .filter {
                it.mappedToNotice &&
                    (it.bidNoticeId to it.sourcePayloadId) !in hierarchy.incompletePairs &&
                    it.sourcePayloadId in successfulPayloads
            }.groupBy(GroupFact::bidNoticeId)
            .mapValues { (_, groups) ->
                groups
                    .map(GroupFact::sourcePayloadId)
                    .distinct()
                    .maxWith(
                        compareBy<Long>(
                            { successfulPayloads.getValue(it).fetchedAt },
                            { it },
                        ),
                    )
            }
    }

    /** 전체 범위 정상 응답은 실행 공고 전체를, 공고 단건 정상 응답은 해당 공고만 정상 조회 범위로 인정한다. */
    private fun coveredNoticeIds(
        payloads: List<PayloadFact>,
        noticeIdByKey: Map<Pair<String, String>, Long>,
        runNoticeIds: Set<Long>,
    ): Set<Long> {
        val successful = payloads.filter { it.jobStatus.isSuccessful() }
        val covered = mutableSetOf<Long>()
        if (successful.any { it.requestScope == WINDOW_SCOPE }) covered += runNoticeIds
        successful.filter { it.requestScope == BID_NOTICE_SCOPE }.forEach { payload ->
            val key = payload.rawBidNtceNo to payload.rawBidNtceOrd
            val noticeId =
                if (key.first == null || key.second == null) {
                    persistenceError("BID_NOTICE 면허제한 payload에 공고 key가 없습니다.")
                } else {
                    noticeIdByKey[key.first!! to key.second!!]
                        ?: persistenceError("BID_NOTICE 면허제한 payload가 run 공고 집합 밖을 가리킵니다. key=$key")
                }
            covered += noticeId
        }
        return covered
    }

    /** 공고번호가 있는 실패는 해당 공고에, 귀속할 수 없는 실패는 정상 행이 없는 모든 공고에 적용할 근거로 만든다. */
    private fun readFailures(
        collectionRunId: Long,
        payloads: List<PayloadFact>,
        noticeIdByKey: Map<Pair<String, String>, Long>,
    ): FailureEvidence {
        if (payloads.isEmpty()) return FailureEvidence(emptySet(), false)
        val payloadById = payloads.associateBy(PayloadFact::id)
        val failureKeys =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO,
                    BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD,
                ).from(BID_NOTICE_LICENSE_LIMIT_FAILURES)
                .where(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID.`in`(payloadById.keys))
                .and(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS.eq(RESOLUTION_OPEN))
                .fetch { row ->
                    FailureKey(
                        sourcePayloadId = required(row[BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID], "면허제한 실패 payload ID가 없습니다."),
                        rawBidNtceNo = row[BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO],
                        rawBidNtceOrd = row[BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD],
                    )
                }
        val failedPayloadKeys =
            payloads
                .filter { it.jobStatus == NaraSourcePayloadJobStatus.FAILED }
                .map { FailureKey(it.id, it.rawBidNtceNo, it.rawBidNtceOrd) }
        val allFailureKeys = failedPayloadKeys + failureKeys
        val identified =
            allFailureKeys
                .mapNotNull { key ->
                    if (key.rawBidNtceNo == null || key.rawBidNtceOrd == null) {
                        null
                    } else {
                        noticeIdByKey[key.rawBidNtceNo to key.rawBidNtceOrd]
                    }
                }.toSet()
        val partialFailureRows =
            failureKeys.count { payloadById.getValue(it.sourcePayloadId).jobStatus == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED }
        val partialFailedWork =
            payloads.filter { it.jobStatus == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED }.sumOf(PayloadFact::failedItemCount)
        val hasUnidentified =
            allFailureKeys.any { key ->
                key.rawBidNtceNo == null ||
                    key.rawBidNtceOrd == null ||
                    noticeIdByKey[key.rawBidNtceNo to key.rawBidNtceOrd] == null
            } ||
                partialFailedWork > partialFailureRows
        return FailureEvidence(identified, hasUnidentified)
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

    /** 더 최신 실행이 이미 이번 시도나 공식 결과를 기록한 공고를 찾아 오래된 완료의 저장 대상에서 제외한다. */
    private fun findStaleNoticeIds(
        collectionRunId: Long,
        runNoticeIds: Set<Long>,
        states: CurrentStates,
    ): Set<Long> {
        val comparedRunIds = (states.publicationRunIds.values + states.attemptRunIds.values + collectionRunId).toSet()
        val runOrders = readRunOrders(comparedRunIds)
        val incoming = required(runOrders[collectionRunId], "현재 업종 completion run 순서를 찾을 수 없습니다.")
        return runNoticeIds.filterTo(mutableSetOf()) { bidNoticeId ->
            sequenceOf(states.publicationRunIds[bidNoticeId], states.attemptRunIds[bidNoticeId])
                .filterNotNull()
                .map { required(runOrders[it], "기존 업종 상태 run 순서를 찾을 수 없습니다. runId=$it") }
                .any { it > incoming }
        }
    }

    private fun readRunOrders(collectionRunIds: Set<Long>): Map<Long, CollectionRunOrder> =
        dsl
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
                        required(it[NARA_COLLECTION_RUNS.WINDOW_END], "수집 실행 windowEnd가 없습니다."),
                        required(it[NARA_COLLECTION_RUNS.WINDOW_START], "수집 실행 windowStart가 없습니다."),
                        required(it[NARA_COLLECTION_RUNS.STARTED_AT], "수집 실행 startedAt이 없습니다."),
                        required(it[NARA_COLLECTION_RUNS.ID], "수집 실행 ID가 없습니다."),
                    )
                },
            )

    private fun parseJobStatus(value: String): NaraSourcePayloadJobStatus =
        runCatching { NaraSourcePayloadJobStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 업종 제한 Job 상태입니다. status=$value") }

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

    private data class FailureKey(
        val sourcePayloadId: Long,
        val rawBidNtceNo: String?,
        val rawBidNtceOrd: String?,
    )

    private data class FailureEvidence(
        val identifiedNoticeIds: Set<Long>,
        val hasUnidentifiedFailure: Boolean,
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
        const val OPERATION = "LICENSE_LIMIT"
        const val RESOLUTION_OPEN = "OPEN"
        const val WINDOW_SCOPE = "WINDOW"
        const val BID_NOTICE_SCOPE = "BID_NOTICE"
    }
}
