package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeBaseAmountAggregateRelation
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminlist.AdminBidNoticeListRowQuerySpecFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRowSource
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRows
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toDetailReadModel
import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toSummaryReadModel
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeAllRows
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeLatestResultRowSource
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeLatestResultRows
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeListRowQuerySpecFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeResultCandidates
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCurrentPublicationReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.toParticipationRegionDisplayName
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeOpeningFirstPlaceReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDateTime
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
    private val classificationRowSource: BidNoticeClassificationRowSource,
    private val querySpecFactory: BidNoticeQuerySpecFactory,
    private val adminRowQuerySpecFactory: AdminBidNoticeListRowQuerySpecFactory,
    private val publicRowQuerySpecFactory: PublicBidNoticeListRowQuerySpecFactory,
    private val publicLatestResultRowSource: PublicBidNoticeLatestResultRowSource,
    private val finalIndustryReader: BidNoticeFinalIndustryReader,
    private val participationRegionPublicationReader: BidNoticeParticipationRegionCurrentPublicationReader,
) : BidNoticeQueryPort,
    AdminBidNoticeListRowQueryPort,
    PublicBidNoticeListRowQueryPort {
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

    /** 공고의 분류를 표시 행으로 펼친 뒤 같은 행 집합에서 전체 수와 page를 조회한다. */
    override fun findPage(query: AdminBidNoticeListRowPageQuery): AdminBidNoticeListRowPageReadModel {
        val classificationRows = classificationRowSource.create()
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
                    persistenceError("형식이 올바르지 않은 공고 분류번호입니다. bidNoticeId=$bidNoticeId, bidClsfcNo=$bidClsfcNo")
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

    /** 공사 단독 조회는 공고 단위로, 그 외에는 분류를 펼친 표시 행 단위로 전체 수와 현재 페이지를 조회한다. */
    override fun findPage(query: PublicBidNoticeListRowPageQuery): PublicBidNoticeListRowPageReadModel {
        if (query.view != BidNoticeListView.RESULT && query.noticeQuery.bidTypes == setOf(BidType.CONSTRUCTION)) {
            return findConstructionPage(query)
        }
        if (query.view == BidNoticeListView.ALL) {
            return findAllPage(query)
        }
        if (query.view == BidNoticeListView.RESULT) {
            return findResultPage(query)
        }
        val classificationRows = classificationRowSource.create()
        val condition = publicRowQuerySpecFactory.condition(query, classificationRows)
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
                            classificationRows.knownClassificationCount,
                            classificationRows.baseAmount,
                        ),
                ).from(noticesWithAmounts())
                .join(classificationRows.table)
                .on(classificationRows.bidNoticeId.eq(BID_NOTICES.ID))
                .where(condition)
                .orderBy(publicRowQuerySpecFactory.orderFields(query, classificationRows))
                .limit(query.noticeQuery.size)
                .offset(query.noticeQuery.offset)
                .fetch()
        return publicPage(
            query,
            rows,
            totalElements,
            classificationRows.bidClsfcNo,
            classificationRows.knownClassificationCount,
            classificationRows.baseAmount,
            null,
        )
    }

    /** 결과 목록은 페이지에 들어갈 결과를 먼저 정하고, 그 결과에만 공고 본문과 분류, 1순위 업체를 연결한다. */
    private fun findResultPage(query: PublicBidNoticeListRowPageQuery): PublicBidNoticeListRowPageReadModel {
        val noticeQuery = query.noticeQuery
        val candidates =
            publicLatestResultRowSource.candidates(
                publicRowQuerySpecFactory.resultNoticeCondition(query),
                publicRowQuerySpecFactory.resultNoticeKeywordCondition(query),
            )
        val condition = publicRowQuerySpecFactory.resultCondition(query, candidates)
        // 후보를 두 번 만들지 않도록 전체 건수를 페이지와 함께 센다.
        val total = DSL.count().over()
        val page =
            dsl
                .select(candidates.bidNoticeId, candidates.bidResultId, total)
                .from(candidates.table)
                .where(condition)
                .orderBy(
                    publicRowQuerySpecFactory.resultOrderFields(candidates.openAt, candidates.bidNoticeId, candidates.displayRowKey),
                ).limit(noticeQuery.size)
                .offset(noticeQuery.offset)
                .fetch()
        if (page.isEmpty()) {
            // 마지막 페이지를 넘긴 요청은 함께 센 건수를 돌려받을 행이 없어 따로 센다.
            val totalElements = if (noticeQuery.offset == 0) 0L else countResultRows(candidates, condition)
            return PublicBidNoticeListRowPageReadModel(emptyList(), noticeQuery.page, noticeQuery.size, totalElements)
        }
        val classificationRows = classificationRowSource.create(page.mapTo(linkedSetOf()) { it[candidates.bidNoticeId] })
        val latestResultRows = publicLatestResultRowSource.create(page.mapTo(linkedSetOf()) { it[candidates.bidResultId] })
        val rows =
            dsl
                .select(
                    readFields() +
                        listOf(
                            classificationRows.bidClsfcNo,
                            classificationRows.knownClassificationCount,
                            classificationRows.baseAmount,
                        ) + latestResultRows.readFields(),
                ).from(noticesWithAmounts())
                .join(resultDisplayRows(classificationRows, latestResultRows))
                .on(classificationRows.bidNoticeId.eq(BID_NOTICES.ID))
                .orderBy(
                    publicRowQuerySpecFactory.resultOrderFields(latestResultRows.openAt, BID_NOTICES.ID, classificationRows.bidClsfcNo),
                ).fetch()
        return publicPage(
            query,
            rows,
            page.first()[total].toLong(),
            classificationRows.bidClsfcNo,
            classificationRows.knownClassificationCount,
            classificationRows.baseAmount,
            latestResultRows,
        )
    }

    private fun countResultRows(
        candidates: PublicBidNoticeResultCandidates,
        condition: Condition,
    ): Long =
        dsl
            .selectCount()
            .from(candidates.table)
            .where(condition)
            .fetchOne(0, Long::class.java) ?: 0L

    /** 전체 목록은 표시할 분류 행을 먼저 확정해 해당 페이지에만 공고 본문과 추가 정보를 연결한다. */
    private fun findAllPage(query: PublicBidNoticeListRowPageQuery): PublicBidNoticeListRowPageReadModel {
        val source = PublicBidNoticeAllRows(dsl, publicRowQuerySpecFactory, query)
        val totalElements = source.count()
        val page = source.page()
        val rows =
            dsl
                .select(readFields() + listOf(page.number, page.knownCount, page.amount))
                .from(noticesWithAmounts())
                .join(page.table)
                .on(BID_NOTICES.ID.eq(page.id))
                .orderBy(publicRowQuerySpecFactory.noticeOrderFields(query) + BidNoticeClassificationSqlOrder.ascending(page.number))
                .fetch()
        return publicPage(query, rows, totalElements, page.number, page.knownCount, page.amount, null)
    }

    /** 목록 종류와 관계없이 분류번호를 검증하고 공고별 보강 결과를 같은 공고의 각 행에 연결한다. */
    private fun publicPage(
        query: PublicBidNoticeListRowPageQuery,
        rows: List<Record>,
        totalElements: Long,
        number: Field<String?>,
        knownCount: Field<Int>,
        amount: Field<BigDecimal?>,
        latestResultRows: PublicBidNoticeLatestResultRows?,
    ): PublicBidNoticeListRowPageReadModel {
        val summaryByNoticeId = enrichSummaryRows(rows, query.noticeQuery, includeNoticeResultSummary = false)
        val items =
            rows.map { row ->
                val bidNoticeId = row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
                val bidClsfcNo = row[number]
                if (bidClsfcNo != null && !BidNoticeClassificationIdentityPolicy.isCanonical(bidClsfcNo)) {
                    persistenceError("형식이 올바르지 않은 공고 분류번호입니다. bidNoticeId=$bidNoticeId, bidClsfcNo=$bidClsfcNo")
                }
                PublicBidNoticeListRowReadModel(
                    notice = summaryByNoticeId.getValue(bidNoticeId),
                    bidClsfcNo = bidClsfcNo,
                    knownClassificationCount =
                        row[knownCount]
                            ?: persistenceError("공고 분류 개수가 없습니다. bidNoticeId=$bidNoticeId"),
                    baseAmount = row[amount],
                    resultSummary = latestResultRows?.let { row.toResultSummary(it) },
                )
            }
        return PublicBidNoticeListRowPageReadModel(
            items = items,
            page = query.noticeQuery.page,
            size = query.noticeQuery.size,
            totalElements = totalElements,
        )
    }

    /** 공사는 공고마다 한 행이므로 분류 집계 없이 공개·검색 조건을 통과한 ID부터 페이지로 자른다. */
    private fun findConstructionPage(query: PublicBidNoticeListRowPageQuery): PublicBidNoticeListRowPageReadModel {
        val noticeQuery = query.noticeQuery
        val condition = publicRowQuerySpecFactory.constructionCondition(query)
        val order = publicRowQuerySpecFactory.noticeOrderFields(query)
        val totalElements =
            dsl
                .selectCount()
                .from(BID_NOTICES)
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        val page =
            dsl
                .select(BID_NOTICES.ID)
                .from(BID_NOTICES)
                .where(condition)
                .orderBy(order)
                .limit(noticeQuery.size)
                .offset(noticeQuery.offset)
                .asTable("construction_page")
        val rows =
            dsl
                .select(readFields())
                .from(noticesWithAmounts())
                .join(page)
                .on(BID_NOTICES.ID.eq(requireNotNull(page.field(BID_NOTICES.ID))))
                .orderBy(order)
                .fetch()
        val summaryByNoticeId = enrichSummaryRows(rows, noticeQuery, includeNoticeResultSummary = false)
        val items =
            rows.map { row ->
                val id = row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
                PublicBidNoticeListRowReadModel(
                    notice = summaryByNoticeId.getValue(id),
                    bidClsfcNo = null,
                    knownClassificationCount = 0,
                    baseAmount = row[BID_NOTICE_BASE_AMOUNTS.BASE_AMOUNT],
                )
            }
        return PublicBidNoticeListRowPageReadModel(
            items = items,
            page = noticeQuery.page,
            size = noticeQuery.size,
            totalElements = totalElements,
        )
    }

    private fun noticesWithAmounts() =
        BID_NOTICES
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

    /** 분류 행마다 같은 공고, 같은 분류의 최신 결과를 연결한다. 공사처럼 분류가 없는 행은 공고 단위 결과와 연결한다. */
    private fun resultDisplayRows(
        classificationRows: BidNoticeClassificationRows,
        latestResultRows: PublicBidNoticeLatestResultRows,
    ): Table<out Record> =
        classificationRows.table
            .join(latestResultRows.table)
            .on(
                latestResultRows.bidNoticeId
                    .eq(classificationRows.bidNoticeId)
                    .and(
                        latestResultRows.displayRowKey.eq(
                            DSL.coalesce(
                                classificationRows.bidClsfcNo,
                                DSL.inline(PublicBidNoticeLatestResultRowSource.NOTICE_ROW_KEY),
                            ),
                        ),
                    ),
            )

    private fun PublicBidNoticeLatestResultRows.readFields() =
        listOf(
            bidResultId,
            rebidNo,
            status,
            plannedOpenAt,
            actualOpenAt,
            participantCount,
            winnerName,
            successfulBidAmount,
            successfulBidRate,
            firstPlaceId,
            firstPlaceName,
            firstPlaceRate,
        )

    /** 선택된 최신 결과의 저장값만 목록 결과로 옮긴다. */
    private fun Record.toResultSummary(result: PublicBidNoticeLatestResultRows): BidNoticeResultSummaryReadModel =
        BidNoticeResultSummaryReadModel(
            bidResultId = required(this[result.bidResultId], "개찰결과 ID가 없습니다."),
            rebidNo = required(this[result.rebidNo], "개찰결과 재입찰번호가 없습니다."),
            status = this[result.status].toResultStatus(),
            plannedOpenAt = this[result.plannedOpenAt].toApplicationLocalDateTime(),
            actualOpenAt = this[result.actualOpenAt].toApplicationLocalDateTime(),
            winnerName = this[result.winnerName],
            successfulBidAmount = this[result.successfulBidAmount],
            successfulBidRate = this[result.successfulBidRate],
            participantCount = this[result.participantCount],
            openingFirstPlace =
                this[result.firstPlaceId]?.let {
                    BidNoticeOpeningFirstPlaceReadModel(
                        this[result.firstPlaceName],
                        this[result.firstPlaceRate],
                    )
                },
        )

    /** 한 page의 중복 공고 행을 묶어 기존 batch reader로 summary를 한 번씩 보강한다. */
    private fun enrichSummaryRows(
        rows: List<Record>,
        query: BidNoticePageQuery,
        includeNoticeResultSummary: Boolean = true,
    ): Map<Long, BidNoticeSummaryReadModel> {
        val noticeRowById =
            rows.associateBy { row ->
                row[BID_NOTICES.ID] ?: persistenceError("저장된 공고 ID가 없습니다.")
            }
        val bidNoticeIds = noticeRowById.keys.toList()
        val statusByNoticeId = findEnrichmentStatuses(bidNoticeIds, BidNoticeEnrichmentType.PARTICIPATION_REGION)
        val regionPublicationByNoticeId = participationRegionPublicationReader.findByBidNoticeIds(bidNoticeIds)
        val industryPublicationByNoticeId = finalIndustryReader.findPublicationsByBidNoticeIds(bidNoticeIds)
        val resultByNoticeId = if (includeNoticeResultSummary) findLatestResultSummaries(bidNoticeIds) else emptyMap()
        val resultAvailableNoticeIds = findResultAvailableNoticeIds(bidNoticeIds)
        return noticeRowById.mapValues { (bidNoticeId, row) ->
            val regionPublication = regionPublicationByNoticeId[bidNoticeId]
            val regions = regionPublication?.items.orEmpty()
            val industryPublication = industryPublicationByNoticeId[bidNoticeId]
            val status = statusByNoticeId[bidNoticeId] ?: BidNoticeEnrichmentStatus.UNKNOWN
            val resultSummary = resultByNoticeId[bidNoticeId]

            row.toSummaryReadModel(clock.zone).copy(
                progressState = row.toProgressState(query.requestedAt, bidNoticeId in resultAvailableNoticeIds),
                participationRegionStatus = status,
                participationRegionPublishedStatus = regionPublication?.outcome.orUnknown(),
                participationRegionDisplayName = regionPublication.toParticipationRegionDisplayName(),
                participationRegions = regions,
                licenseLimitPublishedStatus = industryPublication?.outcome.orUnknown(),
                industries = industryPublication?.items.orEmpty(),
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
                val regionPublication = participationRegionPublicationReader.findByBidNoticeIds(listOf(query.id))[query.id]
                val regions = regionPublication?.items.orEmpty()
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
                    participationRegionDisplayName = regionPublication.toParticipationRegionDisplayName(),
                    participationRegions = regions,
                    industries = industries,
                    noticeLastFetchedAt = findLastNoticeFetchedAt(query.id),
                )
            }

    /** 공고와 연결된 삭제되지 않은 기본 목록 원문의 최신 수집 시각을 읽는다. */
    private fun findLastNoticeFetchedAt(bidNoticeId: Long): OffsetDateTime? =
        dsl
            .select(DSL.max(BID_NOTICE_SOURCE_PAYLOADS.FETCHED_AT))
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_SOURCE_PAYLOADS)
            .on(BID_NOTICE_SOURCE_PAYLOADS.ID.eq(NARA_COLLECTION_RUN_NOTICES.SOURCE_PAYLOAD_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.eq(bidNoticeId))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .fetchOne(0, OffsetDateTime::class.java)

    private fun findIndustries(bidNoticeIds: List<Long>): Map<Long, List<BidNoticeIndustryReadModel>> =
        finalIndustryReader.findByBidNoticeIds(bidNoticeIds)

    private fun findLatestResultSummaries(bidNoticeIds: List<Long>): Map<Long, BidNoticeResultSummaryReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()

        return dsl
            .select(
                BID_NOTICE_RESULTS.BID_NOTICE_ID,
                BID_NOTICE_RESULTS.ID,
                BID_NOTICE_RESULTS.RESULT_STATUS,
                BID_NOTICE_RESULTS.RBID_NO,
                BID_NOTICE_RESULTS.PLANNED_OPEN_AT,
                BID_NOTICE_RESULTS.ACTUAL_OPEN_AT,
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
                        rebidNo = required(row[BID_NOTICE_RESULTS.RBID_NO], "개찰결과 재입찰번호가 없습니다."),
                        status = row[BID_NOTICE_RESULTS.RESULT_STATUS].toResultStatus(),
                        plannedOpenAt = row[BID_NOTICE_RESULTS.PLANNED_OPEN_AT].toApplicationLocalDateTime(),
                        actualOpenAt = row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT].toApplicationLocalDateTime(),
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
            .and(BID_NOTICE_RESULTS.RESULT_STATUS.`in`(BidNoticeProgressConditionFactory.RESULT_AVAILABLE_STATUS_NAMES))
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

    private fun String?.toEnrichmentStatus(): BidNoticeEnrichmentStatus =
        try {
            BidNoticeEnrichmentStatus.valueOf(this ?: persistenceError("참가가능지역 보강 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("참가가능지역 보강 상태가 올바르지 않습니다. status=$this")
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

    private fun BidNoticeEnrichmentStatus?.orUnknown(): BidNoticeEnrichmentStatus = this ?: BidNoticeEnrichmentStatus.UNKNOWN

    private fun OffsetDateTime?.toApplicationLocalDateTime(): LocalDateTime? = this?.atZoneSameInstant(clock.zone)?.toLocalDateTime()

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
