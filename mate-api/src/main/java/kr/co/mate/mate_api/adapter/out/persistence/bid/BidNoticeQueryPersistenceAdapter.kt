package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregateRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminlist.AdminBidNoticeClassificationRowRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminlist.AdminBidNoticeListRowQuerySpecFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toDetailReadModel
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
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
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 공고 조회 persistence port의 jOOQ 구현체다.
 *
 * 공개 공고 목록·상세와 관리자 표시 행의 SQL 실행 및 read model mapping을 담당한다.
 */
@Repository
class BidNoticeQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
    private val adminBaseAmountAggregateRelation: AdminBidNoticeBaseAmountAggregateRelation,
    private val adminClassificationRowRelation: AdminBidNoticeClassificationRowRelation,
    private val querySpecFactory: BidNoticeQuerySpecFactory,
    private val adminRowQuerySpecFactory: AdminBidNoticeListRowQuerySpecFactory,
    private val finalIndustryReader: BidNoticeFinalIndustryReader,
) : BidNoticeQueryPort,
    AdminBidNoticeListRowQueryPort {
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
        val condition = querySpecFactory.condition(query, baseAmountAggregate)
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
                .orderBy(querySpecFactory.orderFields(query, baseAmountAggregate))
                .limit(query.size)
                .offset(query.offset)
                .fetch()
        val summaryByNoticeId = enrichSummaryRows(rows, query)
        val items =
            rows.map { row ->
                val bidNoticeId = row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
                summaryByNoticeId.getValue(bidNoticeId)
            }

        return BidNoticePageResult(
            items = items,
            page = query.page,
            size = query.size,
            totalElements = totalElements,
        )
    }

    /** 공고를 canonical 분류 표시 행으로 펼친 뒤 count와 pagination을 같은 relation에서 수행한다. */
    override fun findPage(query: AdminBidNoticeListRowPageQuery): AdminBidNoticeListRowPageReadModel {
        val classificationRows = adminClassificationRowRelation.create()
        val condition = adminRowQuerySpecFactory.condition(query, classificationRows)
        val totalElements =
            dsl
                .selectCount()
                .from(BID_NOTICES)
                .join(classificationRows.table)
                .on(classificationRows.bidNoticeId.eq(BID_NOTICES.ID))
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        val rows =
            dsl
                .select(
                    readFields() +
                        listOf(
                            classificationRows.bidClsfcNo,
                            classificationRows.observedAt,
                            classificationRows.knownClassificationCount,
                            classificationRows.baseAmount,
                        ),
                ).from(BID_NOTICES)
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
                .join(classificationRows.table)
                .on(classificationRows.bidNoticeId.eq(BID_NOTICES.ID))
                .where(condition)
                .orderBy(adminRowQuerySpecFactory.orderFields(query, classificationRows))
                .limit(query.noticeQuery.size)
                .offset(query.noticeQuery.offset)
                .fetch()
        val summaryByNoticeId = enrichSummaryRows(rows, query.noticeQuery)
        val items =
            rows.map { row ->
                val bidNoticeId = row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
                val bidClsfcNo = row[classificationRows.bidClsfcNo]
                if (bidClsfcNo != null && !BidNoticeClassificationIdentityPolicy.isCanonical(bidClsfcNo)) {
                    persistenceError("canonical 형식이 아닌 공고 분류번호입니다. bidNoticeId=$bidNoticeId, bidClsfcNo=$bidClsfcNo")
                }
                AdminBidNoticeListRowReadModel(
                    notice = summaryByNoticeId.getValue(bidNoticeId),
                    bidClsfcNo = bidClsfcNo,
                    observedAt = row[classificationRows.observedAt],
                    knownClassificationCount =
                        row[classificationRows.knownClassificationCount]
                            ?: persistenceError("공고 분류 개수가 없습니다. bidNoticeId=$bidNoticeId"),
                    baseAmount = row[classificationRows.baseAmount],
                )
            }

        return AdminBidNoticeListRowPageReadModel(
            items = items,
            page = query.noticeQuery.page,
            size = query.noticeQuery.size,
            totalElements = totalElements,
        )
    }

    /** 한 page의 중복 공고 행을 묶어 기존 batch reader로 summary를 한 번씩 보강한다. */
    private fun enrichSummaryRows(
        rows: List<Record>,
        query: BidNoticePageQuery,
    ): Map<Long, BidNoticeSummaryReadModel> {
        val noticeRowById =
            rows.associateBy { row ->
                row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
            }
        val bidNoticeIds = noticeRowById.keys.toList()
        val statusByNoticeId = findEnrichmentStatuses(bidNoticeIds, BidNoticeEnrichmentType.PARTICIPATION_REGION)
        val industryStatusByNoticeId = findEnrichmentStatuses(bidNoticeIds, BidNoticeEnrichmentType.LICENSE_LIMIT)
        val regionsByNoticeId = findParticipationRegions(bidNoticeIds)
        val industriesByNoticeId = findIndustries(bidNoticeIds)
        val resultByNoticeId = findLatestResultSummaries(bidNoticeIds)
        val resultAvailableNoticeIds = findResultAvailableNoticeIds(bidNoticeIds)
        return noticeRowById.mapValues { (bidNoticeId, row) ->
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
            .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(RESULT_AVAILABLE_BID_NOTICE_STATUSES.map { it.name }))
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
