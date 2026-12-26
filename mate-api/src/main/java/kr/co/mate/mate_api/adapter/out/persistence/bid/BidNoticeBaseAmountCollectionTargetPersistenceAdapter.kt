package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadResult
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATION_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Record1
import org.jooq.Select
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** 만료 상태 전환과 기초금액/A 단건 재확인 대상 조회를 같은 transaction에서 수행한다. */
@Repository
class BidNoticeBaseAmountCollectionTargetPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountCollectionTargetPort {
    override fun refreshLockAndFindTargets(
        query: BidNoticeBaseAmountCollectionTargetReadQuery,
    ): BidNoticeBaseAmountCollectionTargetReadResult {
        expireOverdueStates(query)
        val initial = findTargets(query).take(query.limit)
        if (initial.isEmpty()) return BidNoticeBaseAmountCollectionTargetReadResult(emptyList(), countMissingBidEndDate(query.currentAt))

        val noticeIds = initial.map { it.bidNoticeId }.distinct().sorted()
        lockStateRows(noticeIds, noticeIds)
        lockTechnicalStateRows(initial, query.currentAt)
        val initialKeys = initial.map { it.bidNoticeId to it.targetType }.toSet()
        // 잠근 공고만 다시 본다. 전체에서 다시 고르면 그 사이 저장된 새 공고가 앞자리를 차지해 이미 잠근 대상이 빠진다.
        val revalidated =
            findTargets(query, BID_NOTICES.ID.`in`(noticeIds)).filter { (it.bidNoticeId to it.targetType) in initialKeys }
        return BidNoticeBaseAmountCollectionTargetReadResult(revalidated, countMissingBidEndDate(query.currentAt))
    }

    /**
     * 처음 확인하는 공고를 최근 것부터 고르고, 그다음 재확인할 공고를 오래 기다린 것부터 고른다.
     *
     * 공고는 기초금액을 한 번 확인해야 사용자에게 공개된다. 재확인과 한 줄로 세우면 재확인이 밀린 시간만큼 새 공고도 늦게 공개된다.
     */
    private fun findTargets(
        query: BidNoticeBaseAmountCollectionTargetReadQuery,
        noticeCondition: Condition = DSL.noCondition(),
    ): List<BidNoticeBaseAmountCollectionTargetReadModel> {
        val expandedQuery = query.copy(limit = Math.multiplyExact(query.limit, 2))
        return (
            findBaseAmountTargets(expandedQuery, noticeCondition) +
                findApplicabilityTargets(expandedQuery, noticeCondition) +
                findAValueTargets(expandedQuery, noticeCondition)
        ).sortedWith(TARGET_ORDER)
            .distinctBy { it.bidNoticeId to it.targetType }
    }

    private fun lockTechnicalStateRows(
        targets: List<BidNoticeBaseAmountCollectionTargetReadModel>,
        currentAt: OffsetDateTime,
    ) {
        val targetKeys =
            targets
                .map { it.bidNoticeId to it.targetType }
                .distinct()
                .sortedWith(compareBy({ it.first }, { it.second.name }))
        dsl
            .batch(
                targetKeys.map { (bidNoticeId, targetType) ->
                    dsl
                        .insertInto(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
                        .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID, bidNoticeId)
                        .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE, targetType.name)
                        .set(
                            BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS,
                            BidNoticeBaseAmountTechnicalStatus.ACTIVE.name,
                        ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CONSECUTIVE_FAILURE_COUNT, 0)
                        .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.CREATED_AT, currentAt)
                        .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.UPDATED_AT, currentAt)
                        .onConflict(
                            BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID,
                            BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE,
                        ).doNothing()
                },
            ).execute()

        var targetCondition: Condition = DSL.falseCondition()
        targetKeys.forEach { (bidNoticeId, targetType) ->
            targetCondition =
                targetCondition.or(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID
                        .eq(bidNoticeId)
                        .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name)),
                )
        }
        val lockedCount =
            dsl
                .select(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.ID)
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
                .where(targetCondition)
                .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.ID)
                .forUpdate()
                .fetch()
                .size
        if (lockedCount != targetKeys.size) persistenceError("자동 재확인 대상 기술 상태를 모두 잠글 수 없습니다.")
    }

    private fun expireOverdueStates(query: BidNoticeBaseAmountCollectionTargetReadQuery) {
        val expiredCondition = recheckBaseDateExpiredCondition(query.currentAt)
        val expiredBaseNoticeIds =
            dsl
                .select(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID))
                .where(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS
                        .eq(BidNoticeBaseAmountPublicationStatus.UNCHECKED.name),
                ).and(expiredCondition)
                .and(BID_NOTICES.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                .fetch(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                .filterNotNull()
        val expiredAValueNoticeIds =
            dsl
                .select(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
                .from(BID_NOTICE_A_VALUES)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_A_VALUES.BID_NOTICE_ID))
                .where(
                    BID_NOTICE_A_VALUES.ACQUISITION_STATUS.`in`(
                        BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name,
                        BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED.name,
                    ),
                ).and(expiredCondition)
                .and(BID_NOTICES.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
                .fetch(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
                .filterNotNull()

        lockStateRows(expiredBaseNoticeIds, (expiredBaseNoticeIds + expiredAValueNoticeIds).distinct())
        if (expiredBaseNoticeIds.isNotEmpty()) {
            val actuallyExpiredBaseNoticeIds =
                dsl
                    .update(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                    .set(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS,
                        BidNoticeBaseAmountPublicationStatus.RECHECK_EXHAUSTED.name,
                    ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_ENDED_AT, query.currentAt)
                    .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_END_REASON, EXHAUSTED_REASON)
                    .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT, query.currentAt)
                    .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.`in`(expiredBaseNoticeIds))
                    .and(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS
                            .eq(BidNoticeBaseAmountPublicationStatus.UNCHECKED.name),
                    ).returning(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                    .fetch(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                    .filterNotNull()
            if (actuallyExpiredBaseNoticeIds.isNotEmpty()) {
                dsl
                    .update(BID_NOTICE_A_VALUES)
                    .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED.name)
                    .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, query.currentAt)
                    .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, EXHAUSTED_REASON)
                    .set(BID_NOTICE_A_VALUES.UPDATED_AT, query.currentAt)
                    .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(actuallyExpiredBaseNoticeIds))
                    .and(BID_NOTICE_A_VALUES.ACQUISITION_STATUS.eq(BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT.name))
                    .execute()
            }
        }
        if (expiredAValueNoticeIds.isNotEmpty()) {
            dsl
                .update(BID_NOTICE_A_VALUES)
                .set(BID_NOTICE_A_VALUES.ACQUISITION_STATUS, BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED.name)
                .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, null as OffsetDateTime?)
                .set(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT, query.currentAt)
                .set(BID_NOTICE_A_VALUES.RECHECK_END_REASON, EXHAUSTED_REASON)
                .set(BID_NOTICE_A_VALUES.UPDATED_AT, query.currentAt)
                .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(expiredAValueNoticeIds))
                .and(
                    BID_NOTICE_A_VALUES.ACQUISITION_STATUS.`in`(
                        BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name,
                        BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED.name,
                    ),
                ).execute()
        }
    }

    private fun lockStateRows(
        baseNoticeIds: Collection<Long>,
        aValueNoticeIds: Collection<Long>,
    ) {
        if (baseNoticeIds.isNotEmpty()) {
            dsl
                .select(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.ID)
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.`in`(baseNoticeIds))
                .orderBy(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.ID)
                .forUpdate()
                .fetch()
        }
        if (aValueNoticeIds.isNotEmpty()) {
            dsl
                .select(BID_NOTICE_A_VALUES.ID)
                .from(BID_NOTICE_A_VALUES)
                .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(aValueNoticeIds))
                .orderBy(BID_NOTICE_A_VALUES.ID)
                .forUpdate()
                .fetch()
        }
    }

    private fun findBaseAmountTargets(
        query: BidNoticeBaseAmountCollectionTargetReadQuery,
        noticeCondition: Condition,
    ): List<BidNoticeBaseAmountCollectionTargetReadModel> {
        val targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT
        val technicalRetryAt = BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT
        val readyAt = effectiveReadyAtField(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT, technicalRetryAt)
        // LEFT JOIN으로 붙은 줄이 있으면 처음 확인하는 공고다. 공고와 수집 종류마다 한 줄이라 후보가 늘지 않는다.
        val isFirstCheck = BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID.isNotNull
        val firstCheck = DSL.field(isFirstCheck)
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.BID_END_DATE,
                BID_NOTICES.OPEN_DATE,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT,
                technicalRetryAt,
                firstCheck.`as`(FIRST_CHECK),
            ).from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .on(technicalStateJoinCondition(targetType))
            .leftJoin(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS)
            .on(firstAttemptPending())
            .where(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS
                    .eq(BidNoticeBaseAmountPublicationStatus.UNCHECKED.name),
            ).and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT.le(query.currentAt))
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_ENDED_AT.isNull)
            .and(recheckBaseDateExpiredCondition(query.currentAt).not())
            .and(technicalReadyCondition(query.currentAt))
            .and(notInActiveAutomaticRun(targetType))
            .and(notInNonTerminalSingleJob(targetType))
            .and(activeNoticeWithRecheckBaseDate())
            .and(noticeCondition)
            .orderBy(
                firstCheck.desc(),
                DSL.`when`(isFirstCheck, readyAt).desc(),
                readyAt,
                BID_NOTICES.ID,
            ).limit(query.limit)
            .fetch { record ->
                record
                    .toReadModel(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT,
                        technicalRetryAt,
                        targetType,
                    ).copy(firstCheck = record.get(FIRST_CHECK, Boolean::class.java))
            }
    }

    private fun findApplicabilityTargets(
        query: BidNoticeBaseAmountCollectionTargetReadQuery,
        noticeCondition: Condition,
    ): List<BidNoticeBaseAmountCollectionTargetReadModel> {
        val targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT
        val technicalRetryAt = BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.BID_END_DATE,
                BID_NOTICES.OPEN_DATE,
                BID_NOTICE_A_VALUES.NEXT_CHECK_AT,
                technicalRetryAt,
            ).from(BID_NOTICE_A_VALUES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_A_VALUES.BID_NOTICE_ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .on(technicalStateJoinCondition(targetType))
            .where(BID_NOTICE_A_VALUES.ACQUISITION_STATUS.eq(BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name))
            .and(BID_NOTICES.BID_TYPE.eq(BidType.CONSTRUCTION.name))
            .and(BID_NOTICE_A_VALUES.NEXT_CHECK_AT.le(query.currentAt))
            .and(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT.isNull)
            .and(recheckBaseDateExpiredCondition(query.currentAt).not())
            .and(technicalReadyCondition(query.currentAt))
            .and(notInActiveAutomaticRun(targetType))
            .and(notInNonTerminalSingleJob(targetType))
            .and(activeNoticeWithRecheckBaseDate())
            .and(noticeCondition)
            .orderBy(
                effectiveReadyAtField(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, technicalRetryAt),
                BID_NOTICES.ID,
            ).limit(query.limit)
            .fetch { record ->
                record.toReadModel(
                    BID_NOTICE_A_VALUES.NEXT_CHECK_AT,
                    technicalRetryAt,
                    targetType,
                )
            }
    }

    private fun findAValueTargets(
        query: BidNoticeBaseAmountCollectionTargetReadQuery,
        noticeCondition: Condition,
    ): List<BidNoticeBaseAmountCollectionTargetReadModel> {
        val targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE
        val technicalRetryAt = BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.BID_NTCE_NO,
                BID_NOTICES.BID_NTCE_ORD,
                BID_NOTICES.BID_END_DATE,
                BID_NOTICES.OPEN_DATE,
                BID_NOTICE_A_VALUES.NEXT_CHECK_AT,
                technicalRetryAt,
            ).from(BID_NOTICE_A_VALUES)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_A_VALUES.BID_NOTICE_ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES)
            .on(technicalStateJoinCondition(targetType))
            .where(BID_NOTICE_A_VALUES.ACQUISITION_STATUS.eq(BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED.name))
            .and(BID_NOTICES.BID_TYPE.eq(BidType.CONSTRUCTION.name))
            .and(BID_NOTICE_A_VALUES.NEXT_CHECK_AT.le(query.currentAt))
            .and(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT.isNull)
            .and(recheckBaseDateExpiredCondition(query.currentAt).not())
            .and(technicalReadyCondition(query.currentAt))
            .and(notInActiveAutomaticRun(targetType))
            .and(notInNonTerminalSingleJob(targetType))
            .and(activeNoticeWithRecheckBaseDate())
            .and(noticeCondition)
            .orderBy(
                effectiveReadyAtField(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, technicalRetryAt),
                BID_NOTICES.ID,
            ).limit(query.limit)
            .fetch { record ->
                record.toReadModel(
                    BID_NOTICE_A_VALUES.NEXT_CHECK_AT,
                    technicalRetryAt,
                    targetType,
                )
            }
    }

    /**
     * 재확인 기한을 정할 수 없어 아직 재확인이 열린 채 남은 활성 공고 수를 센다.
     *
     * 마감일이 없어도 개찰일이 있으면 [recheckBaseDateExpiredCondition]이 기간이 지난 뒤 재확인을 끝내므로 세지 않는다.
     * 마감일과 개찰일이 모두 없는 공고만 끝낼 기준이 없어 계속 열린 채 남으므로 그 수만 경고로 알린다.
     */
    private fun countMissingBidEndDate(currentAt: OffsetDateTime): Long {
        val activeWithoutEndDate =
            BID_NOTICES.DELETED_AT
                .isNull
                .and(BID_NOTICES.BID_END_DATE.isNull)
                .and(BID_NOTICES.OPEN_DATE.isNull)
        val baseCount =
            dsl
                .selectCount()
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID))
                .where(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS
                        .eq(BidNoticeBaseAmountPublicationStatus.UNCHECKED.name),
                ).and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT.le(currentAt))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.RECHECK_ENDED_AT.isNull)
                .and(activeWithoutEndDate)
                .fetchOne(0, Long::class.java) ?: 0L
        val aValueCount =
            dsl
                .selectCount()
                .from(BID_NOTICE_A_VALUES)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_A_VALUES.BID_NOTICE_ID))
                .where(
                    BID_NOTICE_A_VALUES.ACQUISITION_STATUS.`in`(
                        BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN.name,
                        BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED.name,
                    ),
                ).and(BID_NOTICE_A_VALUES.NEXT_CHECK_AT.le(currentAt))
                .and(BID_NOTICE_A_VALUES.RECHECK_ENDED_AT.isNull)
                .and(activeWithoutEndDate)
                .fetchOne(0, Long::class.java) ?: 0L
        return baseCount + aValueCount
    }

    /**
     * 재확인 기간이 지난 공고 조건이다. 기준일은 마감일이고, 직찰·우편 공고처럼 마감일이 없으면 개찰일이다.
     *
     * 두 날짜가 모두 없으면 NULL 비교라 끝내지 않는다.
     */
    private fun recheckBaseDateExpiredCondition(currentAt: OffsetDateTime): Condition =
        dateInSeoul(DSL.coalesce(BID_NOTICES.BID_END_DATE, BID_NOTICES.OPEN_DATE)).lt(expiredBeforeDate(currentAt))

    /** 서울 날짜로 이 날보다 앞선 기준일이면 재확인 기간이 지난 것이다(기준일 다음 30일째까지는 재확인한다). */
    private fun expiredBeforeDate(currentAt: OffsetDateTime): LocalDate =
        currentAt
            .atZoneSameInstant(SEOUL_ZONE)
            .toLocalDate()
            .minusDays(RECHECK_GRACE_DAYS)

    /**
     * 기초금액을 한 번도 시도하지 않아 아직 공개되지 않은 공고 조건이다.
     *
     * 수집 종류를 고정값으로 넣어 `idx_bn_publication_base_amount_pending` 부분 인덱스를 쓸 수 있게 한다.
     * 호출에 실패한 첫 시도도 공개 기록에는 시도로 남아 공고가 공개된다. 마지막 확인 시각은 실패하면 비어 있어 기준으로 쓸 수 없다.
     */
    private fun firstAttemptPending(): Condition =
        BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID
            .eq(BID_NOTICES.ID)
            .and(
                BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.REQUIREMENT_TYPE.eq(
                    DSL.inline(BidNoticeUserPublicationRequirementType.BASE_AMOUNT.name),
                ),
            ).and(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.FIRST_ATTEMPTED_AT.isNull)

    private fun activeNoticeWithRecheckBaseDate(): Condition =
        BID_NOTICES.DELETED_AT
            .isNull
            .and(BID_NOTICES.BID_END_DATE.isNotNull.or(BID_NOTICES.OPEN_DATE.isNotNull))

    private fun dateInSeoul(dateTime: Field<OffsetDateTime?>): Field<LocalDate> =
        DSL.field(
            "CAST({0} AT TIME ZONE 'Asia/Seoul' AS date)",
            LocalDate::class.java,
            dateTime,
        )

    private fun Record.toReadModel(
        nextCheckAtField: Field<OffsetDateTime?>,
        technicalRetryAtField: Field<OffsetDateTime?>,
        targetType: BidNoticeBaseAmountCollectionTargetType,
    ): BidNoticeBaseAmountCollectionTargetReadModel {
        val nextCheckAt = required(get(nextCheckAtField), "기초금액 재확인 대상 다음 확인 시각이 없습니다.")
        val technicalRetryAt = get(technicalRetryAtField)
        return BidNoticeBaseAmountCollectionTargetReadModel(
            bidNoticeId = required(get(BID_NOTICES.ID), "기초금액 재확인 대상 공고 ID가 없습니다."),
            bidNtceNo = required(get(BID_NOTICES.BID_NTCE_NO), "기초금액 재확인 대상 공고번호가 없습니다."),
            bidNtceOrd = required(get(BID_NOTICES.BID_NTCE_ORD), "기초금액 재확인 대상 공고차수가 없습니다."),
            recheckBaseDate = required(get(BID_NOTICES.BID_END_DATE) ?: get(BID_NOTICES.OPEN_DATE), "기초금액 재확인 대상의 마감일과 개찰일이 모두 없습니다."),
            nextCheckAt = nextCheckAt,
            readyAt =
                if (technicalRetryAt != null && technicalRetryAt.isAfter(nextCheckAt)) {
                    technicalRetryAt
                } else {
                    nextCheckAt
                },
            targetType = targetType,
            businessType =
                required(get(BID_NOTICES.BID_TYPE), "기초금액 재확인 대상 업무 유형이 없습니다.")
                    .toBusinessType(),
        )
    }

    /** DB 업무 유형 문자열을 자동 재확인 계약의 enum으로 복원한다. */
    private fun String.toBusinessType(): BidType =
        runCatching { BidType.valueOf(this) }
            .getOrElse { persistenceError("지원하지 않는 기초금액 재확인 업무 유형입니다. businessType=$this") }

    /** 대상 종류는 [technicalStateJoinCondition]에서 이미 골랐으므로 여기서는 붙은 기술 상태 행만 본다. */
    private fun technicalReadyCondition(currentAt: OffsetDateTime): Condition {
        val status = BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_STATUS
        val retryAt = BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TECHNICAL_RETRY_AT
        return status
            .isNull
            .or(
                status
                    .eq(BidNoticeBaseAmountTechnicalStatus.ACTIVE.name)
                    .and(retryAt.isNull.or(retryAt.le(currentAt))),
            )
    }

    private fun notInActiveAutomaticRun(targetType: BidNoticeBaseAmountCollectionTargetType): Condition =
        DSL.notExists(
            DSL
                .selectOne()
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
                .join(NARA_COLLECTION_RUN_OPERATIONS)
                .on(
                    NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.COLLECTION_RUN_ID,
                    ),
                ).where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.TARGET_TYPE.eq(targetType.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq("BASE_AMOUNT"))
                .and(
                    NARA_COLLECTION_RUN_OPERATIONS.STATUS.`in`(
                        "PENDING",
                        "RUNNING",
                    ),
                ).and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull),
        )

    /**
     * 처리 중인 단건 작업이 있는 공고를 뺀다.
     *
     * 공고마다 쌓인 원문 기록을 모두 훑지 않도록, 상태별 부분 인덱스로 처리 중인 작업(보통 수 건)을 먼저 찾고
     * 그 작업의 원문만 공고와 비교한다. 상태를 IN 하나로 묶으면 부분 인덱스를 쓰지 못해 작업 표 전체를 읽는다.
     */
    private fun notInNonTerminalSingleJob(targetType: BidNoticeBaseAmountCollectionTargetType): Condition {
        val activeJobsByStatus: List<Select<Record1<Long?>>> =
            NON_TERMINAL_JOB_STATUSES
                .map { status ->
                    DSL
                        .select(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
                        .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                        .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.eq(status))
                        .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                }
        val activeJobs =
            activeJobsByStatus
                .reduce { union, next -> union.unionAll(next) }
                .asTable("non_terminal_jobs")
        val activeJobId =
            activeJobs.field(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID)
                ?: persistenceError("처리 중인 단건 작업 ID 열을 찾을 수 없습니다.")
        return DSL.notExists(
            DSL
                .selectOne()
                .from(activeJobs)
                .join(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
                .on(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID.eq(activeJobId))
                .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.TARGET_BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.REQUEST_SCOPE.eq("BID_NOTICE"))
                .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.SOURCE_OPERATION.eq(targetType.name))
                .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull),
        )
    }

    /** 공고별 기술 상태 행은 (공고, 대상 종류)마다 최대 하나라서 LEFT JOIN해도 후보 행이 늘지 않는다. */
    private fun technicalStateJoinCondition(targetType: BidNoticeBaseAmountCollectionTargetType): Condition =
        BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.BID_NOTICE_ID
            .eq(BID_NOTICES.ID)
            .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_TARGET_STATES.TARGET_TYPE.eq(targetType.name))

    private fun effectiveReadyAtField(
        businessNextCheckAt: Field<OffsetDateTime?>,
        technicalRetryAt: Field<OffsetDateTime?>,
    ): Field<OffsetDateTime?> =
        DSL.greatest(
            businessNextCheckAt,
            DSL.coalesce(technicalRetryAt, businessNextCheckAt),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        private val SEOUL_ZONE = ZoneId.of("Asia/Seoul")
        private const val RECHECK_GRACE_DAYS = 30L
        private const val FIRST_CHECK = "first_check"
        private const val EXHAUSTED_REASON = "DEADLINE_GRACE_PERIOD_EXPIRED"
        private val NON_TERMINAL_JOB_STATUSES = listOf("RECEIVED", "PROCESSING", "RETRY_WAIT")

        /** [findBaseAmountTargets]의 정렬과 같아야 한다. 다르면 앞에 와야 할 공고가 조회 한도에서 잘린다. */
        private val TARGET_ORDER =
            compareByDescending<BidNoticeBaseAmountCollectionTargetReadModel> { it.firstCheck }
                .thenByDescending { if (it.firstCheck) it.readyAt.toInstant() else null }
                .thenBy { it.readyAt.toInstant() }
                .thenBy { it.bidNoticeId }
                .thenBy { it.targetType.name }
                .thenBy { it.nextCheckAt.toInstant() }
    }
}
