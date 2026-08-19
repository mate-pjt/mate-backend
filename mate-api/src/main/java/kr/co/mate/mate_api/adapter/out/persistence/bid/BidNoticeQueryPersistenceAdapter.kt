package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregate
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregateRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeFilterConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toDetailReadModel
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toSummaryReadModel
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * 공고 조회 persistence port의 jOOQ 구현체다.
 *
 * Q2에서는 목록 조회의 count/page SQL을 만들고, Q3에서 같은 adapter에 상세 조회 SQL을 이어 붙인다.
 */
@Repository
class BidNoticeQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
    private val adminFilterFactory: AdminBidNoticeFilterConditionFactory,
    private val adminBaseAmountAggregateRelation: AdminBidNoticeBaseAmountAggregateRelation,
    private val finalIndustryReader: BidNoticeFinalIndustryReader,
    private val finalIndustryConditionBuilder: BidNoticeFinalIndustryConditionBuilder,
) : BidNoticeQueryPort {
    /**
     * 목록 조건으로 total count와 현재 page rows를 조회한다.
     *
     * 두 query는 같은 condition을 공유하고, 기본 정렬은 투찰 마감일 오름차순과 id 내림차순이다.
     */
    override fun findPage(query: BidNoticePageQuery): BidNoticePageResult {
        val baseAmountAggregate =
            query.adminQuery
                ?.takeIf(adminBaseAmountAggregateRelation::isRequired)
                ?.let(adminBaseAmountAggregateRelation::create)
        baseAmountAggregate?.let(adminBaseAmountAggregateRelation::validateCanonicalIdentities)
        val condition = query.toCondition(baseAmountAggregate)
        val totalElements =
            if (baseAmountAggregate == null) {
                dsl
                    .selectCount()
                    .from(BID_NOTICES)
                    .where(condition)
                    .fetchOne(0, Long::class.java)
            } else {
                dsl
                    .selectCount()
                    .from(BID_NOTICES)
                    .leftJoin(baseAmountAggregate.table)
                    .on(baseAmountAggregate.bidNoticeId.eq(BID_NOTICES.ID))
                    .where(condition)
                    .fetchOne(0, Long::class.java)
            } ?: 0L
        val pageFrom =
            dsl
                .select(readFields())
                .from(BID_NOTICES)
                .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .leftJoin(BID_NOTICE_BASE_AMOUNTS)
                .on(
                    BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID
                        .eq(BID_NOTICES.ID)
                        .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq("NOTICE"))
                        .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull),
                ).leftJoin(BID_NOTICE_A_VALUES)
                .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
        val joinedPage =
            if (baseAmountAggregate == null) {
                pageFrom
            } else {
                pageFrom
                    .leftJoin(baseAmountAggregate.table)
                    .on(baseAmountAggregate.bidNoticeId.eq(BID_NOTICES.ID))
            }
        val rows =
            joinedPage
                .where(condition)
                .orderBy(
                    query.adminQuery?.let { adminFilterFactory.sortFields(it, baseAmountAggregate) } ?: query.sortFields(),
                ).limit(query.size)
                .offset(query.offset)
                .fetch()
        val bidNoticeIds = rows.mapNotNull { it[BID_NOTICES.ID] }
        val statusByNoticeId = findEnrichmentStatuses(bidNoticeIds, BidNoticeEnrichmentType.PARTICIPATION_REGION)
        val industryStatusByNoticeId = findEnrichmentStatuses(bidNoticeIds, BidNoticeEnrichmentType.LICENSE_LIMIT)
        val regionsByNoticeId = findParticipationRegions(bidNoticeIds)
        val industriesByNoticeId = findIndustries(bidNoticeIds)
        val resultByNoticeId = findLatestResultSummaries(bidNoticeIds)
        val resultAvailableNoticeIds = findResultAvailableNoticeIds(bidNoticeIds)
        val items =
            rows.map { row ->
                val bidNoticeId = row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
                val regions = regionsByNoticeId[bidNoticeId].orEmpty()
                val status = statusByNoticeId[bidNoticeId] ?: BidNoticeEnrichmentStatus.UNKNOWN
                val resultSummary = resultByNoticeId[bidNoticeId]

                row.toSummaryReadModel(clock.zone).copy(
                    progressState = row.toProgressState(query.requestedAt, bidNoticeId in resultAvailableNoticeIds),
                    participationRegionStatus = status,
                    participationRegionDisplayName = status.toDisplayName(regions),
                    participationRegions = regions,
                    industries =
                        industryStatusByNoticeId[bidNoticeId]
                            .orUnknown()
                            .visibleIndustries(industriesByNoticeId[bidNoticeId].orEmpty()),
                    resultSummary = resultSummary,
                )
            }

        return BidNoticePageResult(
            items = items,
            page = query.page,
            size = query.size,
            totalElements = totalElements,
        )
    }

    /**
     * 내부 공고 ID로 active 상세 row를 조회한다.
     *
     * soft-deleted row는 사용자 화면에 노출하지 않기 위해 목록 조회와 같은 `deleted_at IS NULL` 조건을 사용한다.
     */
    override fun findDetail(query: BidNoticeDetailQuery): BidNoticeDetailReadModel? =
        dsl
            .select(readFields())
            .from(BID_NOTICES)
            .leftJoin(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
            .on(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .leftJoin(BID_NOTICE_BASE_AMOUNTS)
            .on(
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID
                    .eq(BID_NOTICES.ID)
                    .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq("NOTICE"))
                    .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull),
            ).leftJoin(BID_NOTICE_A_VALUES)
            .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(BID_NOTICES.ID.eq(query.id))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetchOne { row ->
                val regions = findParticipationRegions(listOf(query.id))[query.id].orEmpty()
                val status =
                    findEnrichmentStatuses(listOf(query.id), BidNoticeEnrichmentType.PARTICIPATION_REGION)[query.id]
                        ?: BidNoticeEnrichmentStatus.UNKNOWN
                val industryStatus =
                    findEnrichmentStatuses(listOf(query.id), BidNoticeEnrichmentType.LICENSE_LIMIT)[query.id]
                        ?: BidNoticeEnrichmentStatus.UNKNOWN
                val industries = findIndustries(listOf(query.id))[query.id].orEmpty()

                row.toDetailReadModel(clock.zone).copy(
                    licenseLimitStatus = industryStatus,
                    participationRegionStatus = status,
                    participationRegionDisplayName = status.toDisplayName(regions),
                    participationRegions = regions,
                    industries = industryStatus.visibleIndustries(industries),
                )
            }

    private fun findIndustries(bidNoticeIds: List<Long>): Map<Long, List<BidNoticeIndustryReadModel>> =
        finalIndustryReader.findByBidNoticeIds(bidNoticeIds)

    private fun findLatestResultSummaries(bidNoticeIds: List<Long>): Map<Long, BidNoticeResultSummaryReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()

        return dsl
            .select(
                BID_NOTICE_RESULTS.BID_NOTICE_ID,
                BID_NOTICE_RESULTS.ID,
                BID_NOTICE_RESULTS.RESULT_STATUS,
                BID_NOTICE_RESULTS.WINNER_NAME,
                BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT,
                BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE,
                BID_NOTICE_RESULTS.PARTICIPANT_COUNT,
            ).distinctOn(BID_NOTICE_RESULTS.BID_NOTICE_ID)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_RESULTS.BID_NOTICE_ID.asc(),
                DSL.coalesce(BID_NOTICE_RESULTS.ACTUAL_OPEN_AT, BID_NOTICE_RESULTS.PLANNED_OPEN_AT).desc().nullsLast(),
                BID_NOTICE_RESULTS.ID.desc(),
            ).fetch { row ->
                val bidNoticeId = required(row[BID_NOTICE_RESULTS.BID_NOTICE_ID], "개찰결과의 공고 ID가 없습니다.")
                bidNoticeId to
                    BidNoticeResultSummaryReadModel(
                        bidResultId = required(row[BID_NOTICE_RESULTS.ID], "개찰결과 ID가 없습니다."),
                        status = row[BID_NOTICE_RESULTS.RESULT_STATUS].toResultStatus(),
                        winnerName = row[BID_NOTICE_RESULTS.WINNER_NAME],
                        successfulBidAmount = row[BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT],
                        successfulBidRate = row[BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE],
                        participantCount = row[BID_NOTICE_RESULTS.PARTICIPANT_COUNT],
                    )
            }.toMap()
    }

    private fun findResultAvailableNoticeIds(bidNoticeIds: List<Long>): Set<Long> {
        if (bidNoticeIds.isEmpty()) return emptySet()

        return dsl
            .selectDistinct(BID_NOTICE_RESULTS.BID_NOTICE_ID)
            .from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_AVAILABLE_STATUSES.map { it.name }))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .fetch(BID_NOTICE_RESULTS.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()
    }

    private fun readFields() =
        BID_NOTICES.fields().toList() +
            listOf(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS,
                BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT,
                BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST,
                BID_NOTICE_BASE_AMOUNTS.SOURCE_INPUT_AT,
                BID_NOTICE_BASE_AMOUNTS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
            )

    private fun findEnrichmentStatuses(
        bidNoticeIds: List<Long>,
        enrichmentType: BidNoticeEnrichmentType,
    ): Map<Long, BidNoticeEnrichmentStatus> {
        if (bidNoticeIds.isEmpty()) return emptyMap()

        return dsl
            .select(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID, BID_NOTICE_ENRICHMENT_STATUSES.STATUS)
            .from(BID_NOTICE_ENRICHMENT_STATUSES)
            .where(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(enrichmentType.name))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
            .fetch { record ->
                val bidNoticeId = record[BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID] ?: persistenceError("공고 보강 상태의 공고 ID가 없습니다.")
                val status = record[BID_NOTICE_ENRICHMENT_STATUSES.STATUS].toEnrichmentStatus()

                bidNoticeId to status
            }.toMap()
    }

    private fun findParticipationRegions(bidNoticeIds: List<Long>): Map<Long, List<BidNoticeParticipationRegionReadModel>> {
        if (bidNoticeIds.isEmpty()) return emptyMap()

        return dsl
            .select(
                BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID,
                BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME,
                BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME,
                BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS,
                REGIONS.FULL_NAME,
            ).from(BID_NOTICE_PARTICIPATION_REGIONS)
            .leftJoin(REGIONS)
            .on(REGIONS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID))
            .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.asc(),
                BID_NOTICE_PARTICIPATION_REGIONS.LIMIT_SEQUENCE_NO.asc().nullsLast(),
                BID_NOTICE_PARTICIPATION_REGIONS.ID.asc(),
            ).fetchGroups(
                { record ->
                    record[BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID] ?: persistenceError("참가가능지역 공고 ID가 없습니다.")
                },
                { record ->
                    val rawRegionName =
                        record[BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME]
                            ?: persistenceError("참가가능지역 원문 지역명이 없습니다.")
                    val displayName =
                        record[REGIONS.FULL_NAME]
                            ?: record[BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME]
                            ?: rawRegionName

                    BidNoticeParticipationRegionReadModel(
                        name = displayName,
                        rawRegionName = rawRegionName,
                        mappingStatus = record[BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS].toMappingStatus(),
                    )
                },
            )
    }

    private fun BidNoticePageQuery.toCondition(baseAmountAggregate: AdminBidNoticeBaseAmountAggregate?): Condition {
        var condition = BID_NOTICES.DELETED_AT.isNull

        normalizedKeyword()?.let { keyword ->
            condition =
                condition.and(
                    BID_NOTICES.NOTICE_NAME
                        .containsIgnoreCase(keyword)
                        .or(BID_NOTICES.ORDER_AGENCY_NAME.containsIgnoreCase(keyword))
                        .or(BID_NOTICES.DEMAND_AGENCY_NAME.containsIgnoreCase(keyword))
                        .or(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(keyword)),
                )
        }

        if (bidTypes.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.BID_TYPE.`in`(bidTypes.map { it.name }))
        }

        if (statuses.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.STATUS.`in`(statuses.map { it.name }))
        }

        if (progressStates.isNotEmpty()) {
            condition = condition.and(progressStates.map { progressCondition(it) }.reduce(Condition::or))
        }

        if (regionCodes.isNotEmpty()) {
            condition = condition.and(regionExistsCondition(regionCodes))
        }

        if (industryCodes.isNotEmpty()) {
            condition = condition.and(industryExistsCondition(industryCodes))
        }

        if (contractMethods.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.CONTRACT_METHOD.`in`(contractMethods.map { it.name }))
        }

        noticePublishedFrom?.let { from ->
            condition = condition.and(BID_NOTICES.NOTICE_PUBLISHED_AT.ge(from.startOfDay()))
        }

        noticePublishedTo?.let { to ->
            condition = condition.and(BID_NOTICES.NOTICE_PUBLISHED_AT.lt(to.nextDayStart()))
        }

        bidCloseFrom?.let { from ->
            condition = condition.and(BID_NOTICES.BID_END_DATE.ge(from.startOfDay()))
        }

        bidCloseTo?.let { to ->
            condition = condition.and(BID_NOTICES.BID_END_DATE.lt(to.nextDayStart()))
        }

        estimatedPriceMin?.let { minimum ->
            condition = condition.and(BID_NOTICES.ESTIMATED_PRICE.ge(minimum))
        }

        estimatedPriceMax?.let { maximum ->
            condition = condition.and(BID_NOTICES.ESTIMATED_PRICE.le(maximum))
        }

        return adminQuery?.let { condition.and(adminFilterFactory.condition(it, requestedAt, baseAmountAggregate)) } ?: condition
    }

    private fun BidNoticePageQuery.progressCondition(state: BidNoticeProgressState): Condition {
        val cancelled = BID_NOTICES.STATUS.eq(BidNoticeStatus.CANCELLED.name)
        val resultAvailable = activeResultExistsCondition()
        val notCancelledWithoutResult = cancelled.not().and(resultAvailable.not())
        val notStarted = BID_NOTICES.BID_BEGIN_DATE.isNotNull.and(BID_NOTICES.BID_BEGIN_DATE.gt(requestedAt))
        val started = BID_NOTICES.BID_BEGIN_DATE.isNull.or(BID_NOTICES.BID_BEGIN_DATE.le(requestedAt))
        val accepting = BID_NOTICES.BID_END_DATE.isNull.or(BID_NOTICES.BID_END_DATE.gt(requestedAt))

        return when (state) {
            BidNoticeProgressState.CANCELLED -> cancelled
            BidNoticeProgressState.RESULT_AVAILABLE -> cancelled.not().and(resultAvailable)
            BidNoticeProgressState.UPCOMING -> notCancelledWithoutResult.and(notStarted)
            BidNoticeProgressState.OPEN -> notCancelledWithoutResult.and(started).and(accepting)
            BidNoticeProgressState.CLOSED ->
                notCancelledWithoutResult
                    .and(started)
                    .and(BID_NOTICES.BID_END_DATE.isNotNull)
                    .and(BID_NOTICES.BID_END_DATE.le(requestedAt))
        }
    }

    private fun activeResultExistsCondition(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_AVAILABLE_STATUSES.map { it.name }))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull),
        )

    private fun regionExistsCondition(regionCodes: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .join(REGIONS)
                .on(REGIONS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID))
                .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                .and(REGIONS.DELETED_AT.isNull)
                .and(REGIONS.CODE.`in`(regionCodes)),
        )

    private fun industryExistsCondition(industryCodes: Set<String>): Condition = finalIndustryConditionBuilder.codeExists(industryCodes)

    private fun BidNoticePageQuery.sortFields(): List<SortField<*>> =
        when (sort) {
            BidNoticeListSort.BID_CLOSE_ASC -> listOf(BID_NOTICES.BID_END_DATE.asc().nullsLast(), BID_NOTICES.ID.desc())
            BidNoticeListSort.NOTICE_PUBLISHED_DESC ->
                listOf(BID_NOTICES.NOTICE_PUBLISHED_AT.desc().nullsLast(), BID_NOTICES.ID.desc())
            BidNoticeListSort.ESTIMATED_PRICE_ASC ->
                listOf(BID_NOTICES.ESTIMATED_PRICE.asc().nullsLast(), BID_NOTICES.ID.desc())
            BidNoticeListSort.ESTIMATED_PRICE_DESC ->
                listOf(BID_NOTICES.ESTIMATED_PRICE.desc().nullsLast(), BID_NOTICES.ID.desc())
        }

    private fun Record.toProgressState(
        requestedAt: OffsetDateTime,
        hasAvailableResult: Boolean,
    ): BidNoticeProgressState {
        val status = this[BID_NOTICES.STATUS].toBidNoticeStatus()
        val bidBeginAt = this[BID_NOTICES.BID_BEGIN_DATE]
        val bidCloseAt = this[BID_NOTICES.BID_END_DATE]

        return when {
            status == BidNoticeStatus.CANCELLED -> BidNoticeProgressState.CANCELLED
            hasAvailableResult -> BidNoticeProgressState.RESULT_AVAILABLE
            bidBeginAt != null && bidBeginAt.isAfter(requestedAt) -> BidNoticeProgressState.UPCOMING
            bidCloseAt == null || bidCloseAt.isAfter(requestedAt) -> BidNoticeProgressState.OPEN
            else -> BidNoticeProgressState.CLOSED
        }
    }

    private fun BidNoticePageQuery.normalizedKeyword(): String? = keyword?.trim()?.takeIf { it.isNotEmpty() }

    private fun LocalDate.startOfDay(): OffsetDateTime = atStartOfDay(clock.zone).toOffsetDateTime()

    private fun LocalDate.nextDayStart(): OffsetDateTime = plusDays(1).atStartOfDay(clock.zone).toOffsetDateTime()

    private fun BidNoticeEnrichmentStatus.toDisplayName(regions: List<BidNoticeParticipationRegionReadModel>): String? =
        when {
            this == BidNoticeEnrichmentStatus.NO_ROWS -> "지역 제한 없음"
            this == BidNoticeEnrichmentStatus.HAS_ROWS && regions.size == 1 -> regions.first().name
            this == BidNoticeEnrichmentStatus.HAS_ROWS && regions.size > 1 -> "${regions.first().name} 외 ${regions.size - 1}개"
            else -> null
        }

    private fun String?.toEnrichmentStatus(): BidNoticeEnrichmentStatus =
        try {
            BidNoticeEnrichmentStatus.valueOf(this ?: persistenceError("참가가능지역 보강 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("참가가능지역 보강 상태가 올바르지 않습니다. status=$this")
        }

    private fun String?.toMappingStatus(): BidNoticeParticipationRegionMappingStatus =
        try {
            BidNoticeParticipationRegionMappingStatus.valueOf(this ?: persistenceError("참가가능지역 매핑 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("참가가능지역 매핑 상태가 올바르지 않습니다. mappingStatus=$this")
        }

    private fun String?.toBidNoticeStatus(): BidNoticeStatus =
        try {
            BidNoticeStatus.valueOf(this ?: persistenceError("공고 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("공고 상태가 올바르지 않습니다. status=$this")
        }

    private fun String?.toResultStatus(): BidNoticeResultStatus =
        try {
            BidNoticeResultStatus.valueOf(this ?: persistenceError("개찰결과 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("개찰결과 상태가 올바르지 않습니다. status=$this")
        }

    private fun BidNoticeEnrichmentStatus.visibleIndustries(
        industries: List<BidNoticeIndustryReadModel>,
    ): List<BidNoticeIndustryReadModel> = if (this == BidNoticeEnrichmentStatus.HAS_ROWS) industries else emptyList()

    private fun BidNoticeEnrichmentStatus?.orUnknown(): BidNoticeEnrichmentStatus = this ?: BidNoticeEnrichmentStatus.UNKNOWN

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

private val RESULT_AVAILABLE_STATUSES =
    setOf(
        BidNoticeResultStatus.OPENED,
        BidNoticeResultStatus.AWARD_PENDING,
        BidNoticeResultStatus.AWARDED,
        BidNoticeResultStatus.UNSUCCESSFUL,
        BidNoticeResultStatus.REBID,
    )
