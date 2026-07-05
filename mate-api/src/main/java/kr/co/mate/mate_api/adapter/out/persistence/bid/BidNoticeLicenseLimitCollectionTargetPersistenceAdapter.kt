package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.query.BidNoticeLicenseLimitCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadReason
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * 면허제한 수집 대상 조회 persistence port의 jOOQ 구현체다.
 *
 * 수집 완료 여부는 정규화 group 존재 여부와 0건 정상 응답 source payload를 함께 보고 판단한다.
 */
@Repository
class BidNoticeLicenseLimitCollectionTargetPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
) : BidNoticeLicenseLimitCollectionTargetPort {
    /**
     * 저장된 공고 중 Airflow가 면허제한 API를 호출해야 할 대상만 조회한다.
     */
    override fun findTargets(query: BidNoticeLicenseLimitCollectionTargetReadQuery): BidNoticeLicenseLimitCollectionTargetReadResult {
        val failedField = query.failedField()
        val condition = query.toCondition()
        val totalCandidateCount =
            dsl
                .selectCount()
                .from(BID_NOTICES)
                .where(condition)
                .fetchOne(0, Long::class.java)
                ?: 0L
        val items =
            dsl
                .select(
                    BID_NOTICES.ID,
                    BID_NOTICES.BID_NTCE_NO,
                    BID_NOTICES.BID_NTCE_ORD,
                    BID_NOTICES.BID_TYPE,
                    BID_NOTICES.NOTICE_NAME,
                    BID_NOTICES.BID_BEGIN_DATE,
                    BID_NOTICES.BID_END_DATE,
                    failedField,
                ).from(BID_NOTICES)
                .where(condition)
                .orderBy(query.orderFields())
                .limit(query.limit)
                .fetch { row -> row.toReadModel(failedField) }

        return BidNoticeLicenseLimitCollectionTargetReadResult(
            items = items,
            totalCandidateCount = totalCandidateCount,
        )
    }

    private fun BidNoticeLicenseLimitCollectionTargetReadQuery.toCondition(): Condition {
        var condition =
            BID_NOTICES.DELETED_AT
                .isNull
                .and(BID_NOTICES.BID_NTCE_NO.isNotNull)
                .and(BID_NOTICES.BID_NTCE_ORD.isNotNull)

        bidType?.let { condition = condition.and(BID_NOTICES.BID_TYPE.eq(it.name)) }
        if (onlyOpen) {
            condition = condition.and(BID_NOTICES.BID_END_DATE.ge(OffsetDateTime.now(clock)))
        }
        fromBidNoticeDate?.let { condition = condition.and(BID_NOTICES.BID_BEGIN_DATE.ge(it.startOfDay())) }
        toBidNoticeDate?.let { condition = condition.and(BID_NOTICES.BID_BEGIN_DATE.lt(it.nextDayStart())) }

        val latestFailedCondition = latestFailedCondition()
        condition =
            when (mode) {
                CollectionTargetMode.RETRY_FAILED -> condition.and(latestFailedCondition)
                else ->
                    condition.let { base ->
                        if (includeFailed) {
                            base.and(completedCondition().not().or(latestFailedCondition))
                        } else {
                            base.andNot(completedCondition()).andNot(latestFailedCondition)
                        }
                    }
            }

        return condition
    }

    private fun BidNoticeLicenseLimitCollectionTargetReadQuery.orderFields(): List<SortField<*>> =
        when (mode) {
            CollectionTargetMode.RECENT ->
                listOf(
                    BID_NOTICES.BID_END_DATE.asc().nullsLast(),
                    BID_NOTICES.ID.asc(),
                )
            CollectionTargetMode.BACKFILL ->
                listOf(
                    BID_NOTICES.BID_BEGIN_DATE.desc().nullsLast(),
                    BID_NOTICES.ID.asc(),
                )
            CollectionTargetMode.RETRY_FAILED ->
                listOf(
                    BID_NOTICES.UPDATED_AT.asc(),
                    BID_NOTICES.ID.asc(),
                )
        }

    private fun BidNoticeLicenseLimitCollectionTargetReadQuery.failedField(): Field<Boolean> =
        DSL
            .case_()
            .`when`(latestFailedCondition(), true)
            .otherwise(false)

    private fun completedCondition(): Condition =
        hasActiveLicenseLimitGroup()
            .or(hasProcessedSourcePayloadWithoutFailure())

    private fun hasActiveLicenseLimitGroup(): Condition =
        DSL.exists(
            dsl
                .selectOne()
                .from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
                .where(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull),
        )

    private fun hasProcessedSourcePayloadWithoutFailure(): Condition =
        DSL.exists(
            dsl
                .selectOne()
                .from(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_NO.eq(BID_NOTICES.BID_NTCE_NO))
                .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD.eq(BID_NOTICES.BID_NTCE_ORD))
                .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.STATUS.eq(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED.name))
                .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FAILED_ITEM_COUNT.eq(0))
                .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull),
        )

    private fun latestFailedCondition(): Condition {
        val payload = BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.`as`("payload")
        val latestPayload = BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.`as`("latest_payload")

        return DSL.exists(
            dsl
                .selectOne()
                .from(payload)
                .where(payload.RAW_BID_NTCE_NO.eq(BID_NOTICES.BID_NTCE_NO))
                .and(payload.RAW_BID_NTCE_ORD.eq(BID_NOTICES.BID_NTCE_ORD))
                .and(payload.DELETED_AT.isNull)
                .and(
                    payload.ID.eq(
                        dsl
                            .select(DSL.max(latestPayload.ID))
                            .from(latestPayload)
                            .where(latestPayload.RAW_BID_NTCE_NO.eq(BID_NOTICES.BID_NTCE_NO))
                            .and(latestPayload.RAW_BID_NTCE_ORD.eq(BID_NOTICES.BID_NTCE_ORD))
                            .and(latestPayload.DELETED_AT.isNull),
                    ),
                ).and(payload.failedStatusCondition()),
        )
    }

    private fun kr.co.mate.mate_api.generated.jooq.tables.BidNoticeLicenseLimitSourcePayloads.failedStatusCondition(): Condition =
        STATUS
            .`in`(
                BidNoticeLicenseLimitSourcePayloadStatus.FAILED.name,
                BidNoticeLicenseLimitSourcePayloadStatus.PARTIALLY_PROCESSED.name,
            ).or(FAILED_ITEM_COUNT.gt(0))

    private fun failedCondition(): Condition =
        DSL.exists(
            dsl
                .selectOne()
                .from(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_NO.eq(BID_NOTICES.BID_NTCE_NO))
                .and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD.eq(BID_NOTICES.BID_NTCE_ORD))
                .and(
                    BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.STATUS
                        .`in`(
                            BidNoticeLicenseLimitSourcePayloadStatus.FAILED.name,
                            BidNoticeLicenseLimitSourcePayloadStatus.PARTIALLY_PROCESSED.name,
                        ).or(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FAILED_ITEM_COUNT.gt(0)),
                ).and(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.DELETED_AT.isNull),
        )

    private fun LocalDate.startOfDay(): OffsetDateTime = atStartOfDay(clock.zone).toOffsetDateTime()

    private fun LocalDate.nextDayStart(): OffsetDateTime = plusDays(1).atStartOfDay(clock.zone).toOffsetDateTime()
}

private fun Record.toReadModel(failedField: Field<Boolean>): BidNoticeLicenseLimitCollectionTargetReadModel =
    BidNoticeLicenseLimitCollectionTargetReadModel(
        bidNoticeId = requireNotNull(get(BID_NOTICES.ID)) { "면허제한 수집 대상 공고 id가 없습니다." },
        bidNtceNo = requireNotNull(get(BID_NOTICES.BID_NTCE_NO)) { "면허제한 수집 대상 공고번호가 없습니다." },
        bidNtceOrd = requireNotNull(get(BID_NOTICES.BID_NTCE_ORD)) { "면허제한 수집 대상 공고차수가 없습니다." },
        businessType = BidType.valueOf(requireNotNull(get(BID_NOTICES.BID_TYPE)) { "면허제한 수집 대상 업무구분이 없습니다." }).description,
        bidNoticeName = requireNotNull(get(BID_NOTICES.NOTICE_NAME)) { "면허제한 수집 대상 공고명이 없습니다." },
        bidNoticeDate = get(BID_NOTICES.BID_BEGIN_DATE),
        bidCloseDate = get(BID_NOTICES.BID_END_DATE),
        collectionReason =
            if (get(failedField) == true) {
                BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_FAILED
            } else {
                BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_NOT_COLLECTED
            },
    )
