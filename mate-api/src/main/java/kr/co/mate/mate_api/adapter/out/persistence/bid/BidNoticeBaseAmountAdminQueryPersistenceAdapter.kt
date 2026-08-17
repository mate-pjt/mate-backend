package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminSort
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminSort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureHistoryReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminPageReadResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetAdminReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminPageReadResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionAdminReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionJobAuditReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionPayloadAuditReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class BidNoticeBaseAmountCollectionTargetAdminQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountCollectionTargetAdminQueryPort {
    override fun findPage(
        query: BidNoticeBaseAmountCollectionTargetAdminPageQuery,
    ): BidNoticeBaseAmountCollectionTargetAdminPageReadResult {
        validateBusinessStateRows()
        val fetchLimit = query.offset.toLong() + query.size
        if (fetchLimit > Int.MAX_VALUE) persistenceError("기초금액 운영 조회 범위가 너무 큽니다.")
        val baseCount =
            if (query.targetType == null || query.targetType == BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT) {
                countTargets(query, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
            } else {
                0L
            }
        val aValueCount =
            if (query.targetType == null || query.targetType == BidNoticeBaseAmountCollectionTargetType.A_VALUE) {
                countTargets(query, BidNoticeBaseAmountCollectionTargetType.A_VALUE)
            } else {
                0L
            }
        val candidates =
            buildList {
                if (baseCount > 0) addAll(findTargets(query, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT, fetchLimit.toInt()))
                if (aValueCount > 0) addAll(findTargets(query, BidNoticeBaseAmountCollectionTargetType.A_VALUE, fetchLimit.toInt()))
            }
        return BidNoticeBaseAmountCollectionTargetAdminPageReadResult(
            items = candidates.sortedWith(query.comparator()).drop(query.offset).take(query.size),
            totalElements = baseCount + aValueCount,
        )
    }

    override fun findTarget(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountCollectionTargetAdminReadModel? {
        val result =
            selectTargets(targetType)
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .fetchOne { it.toTarget(targetType) }
        return result
    }

    override fun findRecentFailures(
        bidNoticeId: Long,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        limit: Int,
    ): List<BidNoticeBaseAmountCollectionFailureHistoryReadModel> =
        dsl
            .selectFrom(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS)
            .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.TARGET_TYPE.eq(targetType.name))
            .orderBy(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.FAILED_AT.desc(),
                BID_NOTICE_BASE_AMOUNT_COLLECTION_FAILURE_EVENTS.ID.desc(),
            ).limit(limit)
            .fetch { record ->
                BidNoticeBaseAmountCollectionFailureHistoryReadModel(
                    failureEventId = required(record.id, "기초금액 실패 이력 ID가 없습니다."),
                    requestKey = required(record.requestKey, "기초금액 실패 이력 requestKey가 없습니다."),
                    collectionRunId = required(record.collectionRunId, "기초금액 실패 이력 Run ID가 없습니다."),
                    failureSource = enumValue(record.failureSource, "기초금액 실패 출처"),
                    processingJobId = record.processingJobId,
                    errorCode = required(record.errorCode, "기초금액 실패 코드가 없습니다."),
                    errorMessage = required(record.errorMessage, "기초금액 실패 메시지가 없습니다."),
                    failedAt = required(record.failedAt, "기초금액 실패 시각이 없습니다."),
                )
            }

    private fun countTargets(
        query: BidNoticeBaseAmountCollectionTargetAdminPageQuery,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): Long =
        dsl
            .selectCount()
            .from(BID_NOTICES)
            .leftJoin(businessTable(targetType))
            .on(businessNoticeId(targetType).eq(BID_NOTICES.ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name))
            .where(query.condition(targetType))
            .fetchOne(0, Long::class.java) ?: 0L

    private fun findTargets(
        query: BidNoticeBaseAmountCollectionTargetAdminPageQuery,
        targetType: BidNoticeBaseAmountCollectionTargetType,
        limit: Int,
    ): List<BidNoticeBaseAmountCollectionTargetAdminReadModel> =
        selectTargets(targetType)
            .where(query.condition(targetType))
            .orderBy(query.orderFields())
            .limit(limit)
            .fetch { it.toTarget(targetType) }

    private fun selectTargets(targetType: BidNoticeBaseAmountCollectionTargetType) =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.NOTICE_NAME,
                businessStatusField(targetType),
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_AT,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_CODE,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_MESSAGE,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.NEEDS_REVIEW_AT,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_RESUMED_AT,
            ).from(BID_NOTICES)
            .leftJoin(businessTable(targetType))
            .on(businessNoticeId(targetType).eq(BID_NOTICES.ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name))

    private fun BidNoticeBaseAmountCollectionTargetAdminPageQuery.condition(
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): Condition {
        var condition: Condition = BID_NOTICES.DELETED_AT.isNull
        technicalStatus?.let {
            condition =
                condition.and(
                    DSL
                        .coalesce(
                            BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS,
                            BidNoticeBaseAmountTechnicalStatus.ACTIVE.name,
                        ).eq(it.name),
                )
        }
        businessStatus?.let { condition = condition.and(businessStatusField(targetType).eq(it)) }
        bidNoticeNo?.let { condition = condition.and(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(it)) }
        keyword?.let { condition = condition.and(BID_NOTICES.NOTICE_NAME.containsIgnoreCase(it)) }
        lastFailureFrom?.let {
            condition = condition.and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_AT.ge(it))
        }
        lastFailureTo?.let {
            condition = condition.and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_AT.le(it))
        }
        return condition
    }

    private fun BidNoticeBaseAmountCollectionTargetAdminPageQuery.orderFields(): List<SortField<*>> =
        when (sort) {
            BidNoticeBaseAmountCollectionTargetAdminSort.LAST_FAILURE_DESC ->
                listOf(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_AT.desc().nullsLast(),
                    BID_NOTICES.ID.asc(),
                )
            BidNoticeBaseAmountCollectionTargetAdminSort.NEEDS_REVIEW_DESC ->
                listOf(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.NEEDS_REVIEW_AT.desc().nullsLast(),
                    BID_NOTICES.ID.asc(),
                )
            BidNoticeBaseAmountCollectionTargetAdminSort.BID_NOTICE_ID_ASC -> listOf(BID_NOTICES.ID.asc())
        }

    private fun BidNoticeBaseAmountCollectionTargetAdminPageQuery.comparator(): TargetComparator {
        val stable =
            compareBy<BidNoticeBaseAmountCollectionTargetAdminReadModel>(
                { it.bidNoticeId },
                { it.targetType.name },
            )
        return when (sort) {
            BidNoticeBaseAmountCollectionTargetAdminSort.LAST_FAILURE_DESC ->
                descendingNullsLast { it.lastFailureAt }
                    .then(stable)
            BidNoticeBaseAmountCollectionTargetAdminSort.NEEDS_REVIEW_DESC ->
                descendingNullsLast { it.needsReviewAt }
                    .then(stable)
            BidNoticeBaseAmountCollectionTargetAdminSort.BID_NOTICE_ID_ASC -> stable
        }
    }

    private fun descendingNullsLast(selector: (BidNoticeBaseAmountCollectionTargetAdminReadModel) -> OffsetDateTime?): TargetComparator =
        Comparator { left, right ->
            val leftValue = selector(left)
            val rightValue = selector(right)
            when {
                leftValue == null && rightValue == null -> 0
                leftValue == null -> 1
                rightValue == null -> -1
                else -> rightValue.compareTo(leftValue)
            }
        }

    private fun Record.toTarget(targetType: BidNoticeBaseAmountCollectionTargetType) =
        BidNoticeBaseAmountCollectionTargetAdminReadModel(
            bidNoticeId = required(get(BID_NOTICES.ID), "기초금액 운영 대상 공고 ID가 없습니다."),
            bidNtceNo = required(get(BID_NOTICES.BID_NTCE_NO), "기초금액 운영 대상 공고번호가 없습니다."),
            bidNtceOrd = required(get(BID_NOTICES.BID_NTCE_ORD), "기초금액 운영 대상 공고차수가 없습니다."),
            bidNtceNm = required(get(BID_NOTICES.NOTICE_NAME), "기초금액 운영 대상 공고명이 없습니다."),
            targetType = targetType,
            businessStatus =
                required(
                    get(businessStatusField(targetType)),
                    "기초금액 운영 대상의 업무 상태 행이 없습니다. targetType=$targetType",
                ),
            technicalStatus =
                get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS)?.let {
                    enumValue<BidNoticeBaseAmountTechnicalStatus>(it, "기초금액 기술 상태")
                } ?: BidNoticeBaseAmountTechnicalStatus.ACTIVE,
            consecutiveFailureCount = technicalFailureCount(),
            technicalRetryAt = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT),
            lastFailureAt = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_AT),
            lastFailureCode = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_CODE),
            lastFailureMessage = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_FAILURE_MESSAGE),
            needsReviewAt = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.NEEDS_REVIEW_AT),
            lastResumedAt = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.LAST_RESUMED_AT),
        )

    private fun Record.technicalFailureCount(): Int {
        val status = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS)
        val count = get(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT)
        return if (status == null) {
            if (count != null) persistenceError("기초금액 기술 상태 없이 실패 횟수만 존재합니다.")
            0
        } else {
            required(count, "기초금액 기술 상태의 실패 횟수가 없습니다.")
        }
    }

    private fun validateBusinessStateRows() {
        val missingBaseAmount =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(BID_NOTICES)
                    .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                    .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .where(BID_NOTICES.DELETED_AT.isNull)
                    .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.ID.isNull),
            )
        val missingAValue =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(BID_NOTICES)
                    .leftJoin(BID_NOTICE_A_VALUES)
                    .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .where(BID_NOTICES.DELETED_AT.isNull)
                    .and(BID_NOTICE_A_VALUES.ID.isNull),
            )
        if (missingBaseAmount || missingAValue) {
            persistenceError("활성 공고의 기초금액 또는 A 업무 상태 행이 누락되었습니다.")
        }
    }

    private fun businessTable(targetType: BidNoticeBaseAmountCollectionTargetType) =
        when (targetType) {
            BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT -> BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
            BidNoticeBaseAmountCollectionTargetType.A_VALUE -> BID_NOTICE_A_VALUES
        }

    private fun businessNoticeId(targetType: BidNoticeBaseAmountCollectionTargetType): Field<Long?> =
        when (targetType) {
            BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT -> BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID
            BidNoticeBaseAmountCollectionTargetType.A_VALUE -> BID_NOTICE_A_VALUES.BID_NOTICE_ID
        }

    private fun businessStatusField(targetType: BidNoticeBaseAmountCollectionTargetType): Field<String?> =
        when (targetType) {
            BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT -> BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS
            BidNoticeBaseAmountCollectionTargetType.A_VALUE -> BID_NOTICE_A_VALUES.ACQUISITION_STATUS
        }
}

@Repository
class BidNoticeBaseAmountManualCollectionAdminQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountManualCollectionAdminQueryPort {
    override fun findPage(
        query: BidNoticeBaseAmountManualCollectionAdminPageQuery,
    ): BidNoticeBaseAmountManualCollectionAdminPageReadResult {
        val condition = query.condition()
        val total =
            dsl
                .selectCount()
                .from(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID))
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        val items =
            selectRequests()
                .where(condition)
                .orderBy(query.orderFields())
                .limit(query.size)
                .offset(query.offset)
                .fetch(::toManualRequest)
        return BidNoticeBaseAmountManualCollectionAdminPageReadResult(items, total)
    }

    override fun findDetail(requestId: Long): BidNoticeBaseAmountManualCollectionAdminDetailReadModel? {
        val request =
            selectRequests()
                .where(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.eq(requestId))
                .fetchOne(::toManualRequest)
                ?: return null
        validateRun(request)
        val job = request.processingJobId?.let(::findJob)
        val payload = findPayload(requestId)
        validateAuditLinks(request, job, payload)
        return BidNoticeBaseAmountManualCollectionAdminDetailReadModel(request, job, payload)
    }

    private fun selectRequests() =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.NOTICE_NAME,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUEST_KEY,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_CODE,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_MESSAGE,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID,
                BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT,
            ).from(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID))

    private fun BidNoticeBaseAmountManualCollectionAdminPageQuery.condition(): Condition {
        var condition: Condition = DSL.noCondition()
        status?.let { condition = condition.and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS.eq(it.name)) }
        targetType?.let {
            condition = condition.and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE.eq(it.name))
        }
        bidNoticeNo?.let { condition = condition.and(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(it)) }
        keyword?.let { condition = condition.and(BID_NOTICES.NOTICE_NAME.containsIgnoreCase(it)) }
        requestedFrom?.let {
            condition = condition.and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT.ge(it))
        }
        requestedTo?.let {
            condition = condition.and(BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT.le(it))
        }
        requestedBy?.let {
            condition =
                condition.and(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL.containsIgnoreCase(it),
                )
        }
        return condition
    }

    private fun BidNoticeBaseAmountManualCollectionAdminPageQuery.orderFields(): List<SortField<*>> =
        when (sort) {
            BidNoticeBaseAmountManualCollectionAdminSort.CREATED_DESC ->
                listOf(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT.desc(),
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.desc(),
                )
            BidNoticeBaseAmountManualCollectionAdminSort.COMPLETED_DESC ->
                listOf(
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT.desc().nullsLast(),
                    BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID.desc(),
                )
        }

    private fun toManualRequest(record: Record) =
        BidNoticeBaseAmountManualCollectionAdminReadModel(
            requestId = required(record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.ID], "수동 요청 ID가 없습니다."),
            manualExecutionId =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.MANUAL_EXECUTION_ID],
                    "수동 실행 ID가 없습니다.",
                ),
            idempotencyKey =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.IDEMPOTENCY_KEY],
                    "수동 요청 멱등 키가 없습니다.",
                ),
            bidNoticeId =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.BID_NOTICE_ID],
                    "수동 요청 공고 ID가 없습니다.",
                ),
            bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "수동 요청 공고번호가 없습니다."),
            bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "수동 요청 공고차수가 없습니다."),
            bidNtceNm = required(record[BID_NOTICES.NOTICE_NAME], "수동 요청 공고명이 없습니다."),
            targetType =
                enumValue(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.TARGET_TYPE],
                    "수동 요청 대상 유형",
                ),
            status =
                enumValue(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.STATUS],
                    "수동 요청 상태",
                ),
            collectionRunId =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COLLECTION_RUN_ID],
                    "수동 요청 Run ID가 없습니다.",
                ),
            requestKey =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUEST_KEY],
                    "수동 요청 requestKey가 없습니다.",
                ),
            processingJobId = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_JOB_ID],
            processingStartedAt = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.PROCESSING_STARTED_AT],
            completedAt = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.COMPLETED_AT],
            lastErrorCode = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_CODE],
            lastErrorMessage = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.LAST_ERROR_MESSAGE],
            requestedByPrincipal =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_PRINCIPAL],
                    "수동 요청 principal이 없습니다.",
                ),
            requestedByOperatorId = record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.REQUESTED_BY_OPERATOR_ID],
            createdAt =
                required(
                    record[BID_NOTICE_BASE_AMOUNT_MANUAL_COLLECTION_REQUESTS.CREATED_AT],
                    "수동 요청 생성 시각이 없습니다.",
                ),
        )

    private fun validateRun(request: BidNoticeBaseAmountManualCollectionAdminReadModel) {
        val runExists =
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(NARA_COLLECTION_RUNS)
                    .join(NARA_COLLECTION_RUN_OPERATIONS)
                    .on(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(NARA_COLLECTION_RUNS.ID))
                    .where(NARA_COLLECTION_RUNS.ID.eq(request.collectionRunId))
                    .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(NaraCollectionRunOperation.BASE_AMOUNT.name)),
            )
        if (!runExists) persistenceError("수동 요청의 Collection Run 또는 BASE_AMOUNT 작업 연결이 올바르지 않습니다.")
    }

    private fun findJob(jobId: Long): BidNoticeBaseAmountManualCollectionJobAuditReadModel =
        dsl
            .select(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT,
            ).from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(jobId))
            .fetchOne { record ->
                if (
                    record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE] != NaraSourcePayloadType.BASE_AMOUNT.name ||
                    record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION] != NaraCollectionRunOperation.BASE_AMOUNT.name
                ) {
                    persistenceError("수동 요청 Job 유형이 BASE_AMOUNT가 아닙니다.")
                }
                BidNoticeBaseAmountManualCollectionJobAuditReadModel(
                    jobId = required(record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID], "수동 요청 Job ID가 없습니다."),
                    requestKey =
                        required(
                            record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY],
                            "수동 요청 Job requestKey가 없습니다.",
                        ),
                    collectionRunId = record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID],
                    status = enumValue(record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "수동 요청 Job 상태"),
                    itemCount = required(record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT], "수동 요청 Job item 수가 없습니다."),
                    succeededItemCount =
                        required(
                            record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT],
                            "수동 요청 Job 성공 수가 없습니다.",
                        ),
                    failedItemCount =
                        required(
                            record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT],
                            "수동 요청 Job 실패 수가 없습니다.",
                        ),
                    excludedItemCount =
                        required(
                            record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT],
                            "수동 요청 Job 제외 수가 없습니다.",
                        ),
                    deletedAt = record[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT],
                )
            } ?: persistenceError("수동 요청에 연결된 Job 물리 행이 없습니다. jobId=$jobId")

    private fun findPayload(requestId: Long): BidNoticeBaseAmountManualCollectionPayloadAuditReadModel? =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT,
            ).from(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID.eq(requestId))
            .fetchOne { record ->
                BidNoticeBaseAmountManualCollectionPayloadAuditReadModel(
                    sourcePayloadId = required(record[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID], "수동 요청 원문 ID가 없습니다."),
                    requestKey =
                        required(
                            record[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_KEY],
                            "수동 요청 원문 requestKey가 없습니다.",
                        ),
                    collectionRunId = record[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                    processingJobId =
                        required(
                            record[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID],
                            "수동 요청 원문 Job ID가 없습니다.",
                        ),
                    manualCollectionRequestId =
                        required(
                            record[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.MANUAL_COLLECTION_REQUEST_ID],
                            "수동 요청 원문 연결 ID가 없습니다.",
                        ),
                    deletedAt = record[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT],
                )
            }

    private fun validateAuditLinks(
        request: BidNoticeBaseAmountManualCollectionAdminReadModel,
        job: BidNoticeBaseAmountManualCollectionJobAuditReadModel?,
        payload: BidNoticeBaseAmountManualCollectionPayloadAuditReadModel?,
    ) {
        if (job == null) {
            if (payload != null) persistenceError("Job 없이 수동 요청 원문만 연결되어 있습니다.")
            return
        }
        if (payload == null) persistenceError("Job에 연결된 수동 요청 원문 물리 행이 없습니다.")
        if (
            job.requestKey != request.requestKey ||
            job.collectionRunId != request.collectionRunId ||
            payload.requestKey != request.requestKey ||
            payload.collectionRunId != request.collectionRunId ||
            payload.processingJobId != job.jobId ||
            payload.manualCollectionRequestId != request.requestId
        ) {
            persistenceError("수동 요청, Run, Job과 원문 연결이 일치하지 않습니다.")
        }
    }
}

private inline fun <reified T : Enum<T>> enumValue(
    value: String?,
    label: String,
): T =
    runCatching { enumValueOf<T>(value ?: persistenceError("$label 값이 없습니다.")) }
        .getOrElse { persistenceError("지원하지 않는 $label 값입니다. value=$value") }

private fun <T : Any> required(
    value: T?,
    message: String,
): T = value ?: persistenceError(message)

private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

private typealias TargetComparator = Comparator<BidNoticeBaseAmountCollectionTargetAdminReadModel>
