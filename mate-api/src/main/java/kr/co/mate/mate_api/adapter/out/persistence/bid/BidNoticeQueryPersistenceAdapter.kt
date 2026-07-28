package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toDetailReadModel
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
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
) : BidNoticeQueryPort {
    /**
     * 목록 조건으로 total count와 현재 page rows를 조회한다.
     *
     * 두 query는 같은 condition을 공유하고, 기본 정렬은 투찰 마감일 오름차순과 id 내림차순이다.
     */
    override fun findPage(query: BidNoticePageQuery): BidNoticePageResult {
        val condition = query.toCondition()
        val totalElements =
            dsl
                .selectCount()
                .from(BID_NOTICES)
                .where(condition)
                .fetchOne(0, Long::class.java)
                ?: 0L
        val rows =
            dsl
                .select(readFields())
                .from(BID_NOTICES)
                .leftJoin(BID_NOTICE_BASE_AMOUNTS)
                .on(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .leftJoin(BID_NOTICE_A_VALUES)
                .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .where(condition)
                .orderBy(BID_NOTICES.BID_END_DATE.asc().nullsLast(), BID_NOTICES.ID.desc())
                .limit(query.size)
                .offset(query.offset)
                .fetch()
        val bidNoticeIds = rows.mapNotNull { it[BID_NOTICES.ID] }
        val statusByNoticeId = findParticipationRegionStatuses(bidNoticeIds)
        val regionsByNoticeId = findParticipationRegions(bidNoticeIds)
        val items =
            rows.map { row ->
                val bidNoticeId = row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
                val regions = regionsByNoticeId[bidNoticeId].orEmpty()
                val status = statusByNoticeId[bidNoticeId] ?: BidNoticeEnrichmentStatus.UNKNOWN

                row.toSummaryReadModel(clock.zone).copy(
                    participationRegionStatus = status,
                    participationRegionDisplayName = status.toDisplayName(regions),
                    participationRegions = regions,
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
            .leftJoin(BID_NOTICE_BASE_AMOUNTS)
            .on(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .leftJoin(BID_NOTICE_A_VALUES)
            .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .where(BID_NOTICES.ID.eq(query.id))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetchOne { row ->
                val regions = findParticipationRegions(listOf(query.id))[query.id].orEmpty()
                val status = findParticipationRegionStatuses(listOf(query.id))[query.id] ?: BidNoticeEnrichmentStatus.UNKNOWN

                row.toDetailReadModel(clock.zone).copy(
                    participationRegionStatus = status,
                    participationRegionDisplayName = status.toDisplayName(regions),
                    participationRegions = regions,
                )
            }

    private fun readFields() =
        BID_NOTICES.fields().toList() +
            listOf(
                BID_NOTICE_BASE_AMOUNTS.PUBLICATION_STATUS,
                BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT,
                BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST,
                BID_NOTICE_BASE_AMOUNTS.SOURCE_INPUT_AT,
                BID_NOTICE_BASE_AMOUNTS.LAST_SOURCE_PAYLOAD_ID,
                BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
            )

    private fun findParticipationRegionStatuses(bidNoticeIds: List<Long>): Map<Long, BidNoticeEnrichmentStatus> {
        if (bidNoticeIds.isEmpty()) return emptyMap()

        return dsl
            .select(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID, BID_NOTICE_ENRICHMENT_STATUSES.STATUS)
            .from(BID_NOTICE_ENRICHMENT_STATUSES)
            .where(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(BidNoticeEnrichmentType.PARTICIPATION_REGION.name))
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

    private fun BidNoticePageQuery.toCondition(): Condition {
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

        bidCloseFrom?.let { from ->
            condition = condition.and(BID_NOTICES.BID_END_DATE.ge(from.startOfDay()))
        }

        bidCloseTo?.let { to ->
            condition = condition.and(BID_NOTICES.BID_END_DATE.lt(to.nextDayStart()))
        }

        return condition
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

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
