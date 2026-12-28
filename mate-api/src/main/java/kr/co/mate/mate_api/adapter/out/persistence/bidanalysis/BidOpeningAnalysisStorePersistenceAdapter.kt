package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisProgress
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultChunk
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.records.BidOpeningAnalysesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_AGENCIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_ANALYSIS_PROGRESS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_BIDDERS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record2
import org.jooq.Table
import org.jooq.TableField
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * 끝난 개찰의 계산 결과를 회차마다 한 줄로 PostgreSQL에 모아 둔다.
 *
 * 업체는 하루 수만 곳이 쌓이므로 업체마다 한 줄을 쓰지 않고, 같은 순서의 배열로 넣어 저장 공간과 읽는 양을 줄인다.
 */
@Repository
class BidOpeningAnalysisStorePersistenceAdapter(
    private val dsl: DSLContext,
) : BidOpeningAnalysisStorePort {
    override fun clearWithdrawn(
        now: OffsetDateTime,
        selection: BidResultSelection,
    ) {
        val row = dsl.newRecord(BID_OPENING_ANALYSES)
        row.status = BidOpeningAnalysisStatus.PARTICIPANT_MISSING.name
        row.companyCount = 0
        row.bidderIds = emptyArray()
        row.setCalculation(null)
        // 버전을 비워 두어, 결과가 다시 공개되면 findDue가 반드시 고르게 한다.
        row.sourceVersion = null
        val isSelected =
            when (selection) {
                is BidResultSelection.Changed ->
                    BID_OPENING_ANALYSES.BID_RESULT_ID.`in`(
                        DSL.select(BID_NOTICE_RESULTS.ID).from(BID_NOTICE_RESULTS).where(BID_NOTICE_RESULTS.UPDATED_AT.ge(selection.since)),
                    )
                is BidResultSelection.Chunk -> selection.contains(BID_OPENING_ANALYSES.BID_RESULT_ID)
            }
        dsl
            .update(BID_OPENING_ANALYSES)
            .set(row)
            .where(BID_OPENING_ANALYSES.COMPANY_COUNT.gt(0))
            .and(isSelected)
            .andNotExists(
                DSL
                    .selectOne()
                    .from(BID_NOTICE_RESULTS)
                    .join(BID_NOTICES)
                    .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                    .where(BID_NOTICE_RESULTS.ID.eq(BID_OPENING_ANALYSES.BID_RESULT_ID))
                    .and(isOpened(now)),
            ).execute()
    }

    private fun BidResultSelection.Chunk.contains(resultId: Field<Long?>): Condition = resultId.gt(after).and(resultId.le(upTo))

    /** 결과가 공개되어 있고 지워지지 않은, 이미 열린 회차다. */
    private fun isOpened(now: OffsetDateTime): Condition =
        BID_NOTICE_RESULTS.DELETED_AT.isNull
            .and(BID_NOTICE_RESULTS.RESULT_STATUS.ne(NOT_PUBLISHED))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(OPENED_AT.le(now))

    override fun findDue(
        now: OffsetDateTime,
        selection: BidResultSelection,
        limit: Int?,
    ): List<DueBidOpeningReadModel> {
        val isSelected =
            when (selection) {
                is BidResultSelection.Changed ->
                    BID_NOTICE_RESULTS.UPDATED_AT.ge(selection.since).or(BID_NOTICE_RESULTS.ID.`in`(selection.retryResultIds))
                is BidResultSelection.Chunk -> selection.contains(BID_NOTICE_RESULTS.ID)
            }
        val results =
            latestUpdates(
                BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT,
                BID_NOTICE_RESULT_SOURCE_STATES.BID_RESULT_ID.eq(BID_NOTICE_RESULTS.ID),
                BID_NOTICE_RESULT_SOURCE_STATES.DELETED_AT.isNull,
            )
        val baseAmounts =
            latestUpdates(
                BID_NOTICE_BASE_AMOUNTS.UPDATED_AT,
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID),
                BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull,
            )
        val aValueComponents =
            latestUpdates(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT, BID_NOTICE_A_VALUE_COMPONENTS.A_VALUE_ID.eq(BID_NOTICE_A_VALUES.ID))
        val sourceUpdatedAt =
            DSL.greatest(
                BID_NOTICES.UPDATED_AT,
                BID_NOTICE_RESULTS.UPDATED_AT,
                results.field(BID_NOTICE_RESULT_SOURCE_STATES.UPDATED_AT),
                BID_NOTICE_A_VALUES.UPDATED_AT,
                aValueComponents.field(BID_NOTICE_A_VALUE_COMPONENTS.UPDATED_AT),
                baseAmounts.field(BID_NOTICE_BASE_AMOUNTS.UPDATED_AT),
            )
        val sourceVersion =
            listOf(
                versionOf(BID_NOTICES.UPDATED_AT),
                // 앞 회차의 재입찰 자료는 이 회차의 수집 상태를 남기지 않고 행만 바꾼다.
                versionOf(BID_NOTICE_RESULTS.UPDATED_AT),
                results.field(BID_OPENING_ANALYSES.SOURCE_VERSION),
                versionOf(BID_NOTICE_A_VALUES.UPDATED_AT),
                aValueComponents.field(BID_OPENING_ANALYSES.SOURCE_VERSION),
                baseAmounts.field(BID_OPENING_ANALYSES.SOURCE_VERSION),
            ).map { DSL.coalesce(it, BigDecimal.ZERO) }
                .reduce { total, version -> total.plus(version) }
                .plus(costCalculationVersion())
        val agencyName = DSL.coalesce(DSL.nullif(BID_NOTICES.DEMAND_AGENCY_NAME, ""), DSL.nullif(BID_NOTICES.ORDER_AGENCY_NAME, ""))
        val regionName = onlyRegionName()
        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE, BID_NOTICE_RESULTS.ID, agencyName, OPENED_AT, regionName)
            .select(sourceUpdatedAt, sourceVersion)
            .from(BID_NOTICE_RESULTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
            .join(BID_NOTICE_USER_PUBLICATIONS)
            .on(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .leftJoin(BID_NOTICE_A_VALUES)
            .on(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
            .crossJoin(results)
            .crossJoin(aValueComponents)
            .crossJoin(baseAmounts)
            .leftJoin(BID_OPENING_ANALYSES)
            .on(BID_OPENING_ANALYSES.BID_RESULT_ID.eq(BID_NOTICE_RESULTS.ID))
            .where(isOpened(now))
            .and(isSelected)
            .and(agencyName.isNotNull)
            // 아직 계산하지 않은 회차는 버전이 NULL이라 여기에 든다.
            .and(BID_OPENING_ANALYSES.SOURCE_VERSION.isDistinctFrom(sourceVersion))
            .orderBy(OPENED_AT.desc(), BID_NOTICE_RESULTS.ID.desc())
            .limit(limit ?: Int.MAX_VALUE)
            .fetch { row ->
                DueBidOpeningReadModel(
                    bidNoticeId = requireNotNull(row[BID_NOTICES.ID]),
                    bidResultId = requireNotNull(row[BID_NOTICE_RESULTS.ID]),
                    bidType = BidType.valueOf(requireNotNull(row[BID_NOTICES.BID_TYPE])),
                    agencyName = requireNotNull(row[agencyName]),
                    openedAt = requireNotNull(row[OPENED_AT]),
                    regionName = row[regionName],
                    sourceUpdatedAt = requireNotNull(row[sourceUpdatedAt]),
                    sourceVersion = requireNotNull(row[sourceVersion]),
                )
            }
    }

    /**
     * 자료가 새로 저장될 때마다 달라지는 값이다. 시각을 초로 바꾼 것이라, 여러 자료의 값을 더해도 하나만 바뀌면 합이 달라진다.
     *
     * 수집은 시작한 시각을 자료에 적고 나중에 저장한다. 그래서 가장 최근 시각만 견주면, 먼저 시작해 늦게 저장된 자료를 놓친다.
     */
    private fun versionOf(updatedAt: Field<OffsetDateTime?>): Field<BigDecimal?> =
        DSL.field("extract(epoch from {0})", BigDecimal::class.java, updatedAt)

    /**
     * 순공사원가로 탈락선을 구하는 방법을 고칠 때마다 1씩 커지는 값이다. 순공사원가가 없는 개찰은 결과가 그대로라서 다시 고르지 않는다.
     *
     * 계산은 기초금액에 실린 순공사원가를 먼저 쓰고 없으면 개찰 결과에 실린 값을 쓰므로 둘 다 본다.
     */
    private fun costCalculationVersion(): Field<Int> {
        val hasBaseCost =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(BID_NOTICE_BASE_AMOUNTS)
                    .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .and(BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST.gt(0))
                    .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull),
            )
        return DSL.`when`(BID_NOTICE_RESULTS.PLANNED_PRICE_PURE_CONSTRUCTION_COST.gt(BigDecimal.ZERO).or(hasBaseCost), 1).otherwise(0)
    }

    /**
     * 원본 표에서 그 회차에 딸린 행들의 가장 최근에 바뀐 시각과, 버전을 모두 더한 값을 구한다. 행이 없으면 둘 다 NULL인 한 줄이다.
     *
     * 표를 통째로 묶지 않고 회차마다 색인으로 찾아, 방금 바뀐 회차만 볼 때는 그만큼만 읽는다.
     */
    private fun latestUpdates(
        updatedAt: TableField<*, OffsetDateTime?>,
        vararg isOfOpening: Condition,
    ): Table<Record2<OffsetDateTime?, BigDecimal?>> {
        val source = requireNotNull(updatedAt.table)
        return DSL.lateral(
            DSL
                .select(DSL.max(updatedAt).`as`(updatedAt), DSL.sum(versionOf(updatedAt)).`as`(BID_OPENING_ANALYSES.SOURCE_VERSION))
                .from(source)
                .where(*isOfOpening)
                .asTable("latest_${source.name}"),
        )
    }

    /** 참가 지역이 모두 한 시도 안이면 그 시도 이름이다. 어느 지역인지 알아내지 못한 항목이 섞여 있으면 한 시도라고 보지 않는다. */
    private fun onlyRegionName(): Field<String?> {
        val sido = DSL.splitPart(REGIONS.FULL_NAME, " ", 1)
        val isOnlyOne = DSL.countDistinct(sido).eq(1).and(DSL.count().eq(DSL.count(REGIONS.ID)))
        return DSL.field(
            DSL
                .select(DSL.`when`(isOnlyOne, DSL.min(sido)))
                .from(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
                .leftJoin(REGIONS)
                .on(REGIONS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID))
                .where(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID.eq(BID_NOTICES.ID)),
        )
    }

    override fun findNextChunk(
        resultId: Long,
        size: Int,
    ): BidResultChunk? {
        val chunk =
            DSL
                .select(BID_NOTICE_RESULTS.ID)
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.ID.gt(resultId))
                .orderBy(BID_NOTICE_RESULTS.ID)
                .limit(size)
                .asTable("chunk")
        val lastResultId = DSL.max(chunk.field(BID_NOTICE_RESULTS.ID))
        val resultCount = DSL.count()
        return dsl.select(lastResultId, resultCount).from(chunk).fetchOne { row ->
            row[lastResultId]?.let { BidResultChunk(it, row[resultCount]) }
        }
    }

    override fun findProgress(): BidOpeningAnalysisProgress? =
        dsl.selectFrom(BID_OPENING_ANALYSIS_PROGRESS).fetchOne { row ->
            BidOpeningAnalysisProgress(
                changesCheckedAt = requireNotNull(row.changesCheckedAt),
                fullCheckDate = requireNotNull(row.fullCheckDate),
                fullCheckedResultId = requireNotNull(row.fullCheckedResultId),
                isFullCheckDone = requireNotNull(row.isFullCheckDone),
                failedResultIds = requireNotNull(row.failedResultIds).filterNotNull().toSet(),
            )
        }

    override fun saveProgress(progress: BidOpeningAnalysisProgress) {
        val row = dsl.newRecord(BID_OPENING_ANALYSIS_PROGRESS)
        row.id = PROGRESS_ID
        row.changesCheckedAt = progress.changesCheckedAt
        row.fullCheckDate = progress.fullCheckDate
        row.fullCheckedResultId = progress.fullCheckedResultId
        row.isFullCheckDone = progress.isFullCheckDone
        row.failedResultIds = progress.failedResultIds.toTypedArray()
        dsl
            .insertInto(BID_OPENING_ANALYSIS_PROGRESS)
            .set(row)
            .onConflict(BID_OPENING_ANALYSIS_PROGRESS.ID)
            .doUpdate()
            .setAllToExcluded()
            .execute()
    }

    /**
     * 업체와 발주기관을 먼저 등록하고 회차를 마지막에 저장한다. 중간에 끊겨도 회차가 저장되지 않아 다시 계산되므로 한 트랜잭션으로 묶지 않는다.
     */
    override fun save(command: BidOpeningAnalysisSaveCommand) {
        val opening = command.opening
        val bidderIds = saveBidders(command)
        val row = dsl.newRecord(BID_OPENING_ANALYSES)
        row.bidResultId = opening.bidResultId
        row.bidNoticeId = opening.bidNoticeId
        row.agencyId = saveAgency(opening.agencyName)
        row.bidType = opening.bidType.name
        row.regionName = opening.regionName
        row.openedAt = opening.openedAt
        row.status = command.status.name
        row.companyCount = command.bidders.size
        row.bidderIds = command.bidders.map { bidderIds[it.businessNumber] }.toTypedArray()
        row.setCalculation(command.calculation)
        row.sourceUpdatedAt = opening.sourceUpdatedAt
        row.sourceVersion = opening.sourceVersion
        row.analyzedAt = command.analyzedAt
        dsl
            .insertInto(BID_OPENING_ANALYSES)
            .set(row)
            .onConflict(BID_OPENING_ANALYSES.BID_RESULT_ID)
            .doUpdate()
            .setAllToExcluded()
            .execute()
    }

    /** 계산할 수 없게 된 회차에 전에 계산한 값이 남지 않도록 NULL도 직접 넣는다. */
    private fun BidOpeningAnalysesRecord.setCalculation(calculation: BidOpeningAnalysisSaveCommand.Calculation?) {
        val companies = calculation?.companies
        openingRanks = companies?.map { it.openingRank }?.toTypedArray()
        bidRates = companies?.map { it.bidRate.toStoredRate() }?.toTypedArray()
        combinationCounts = companies?.map { it.combinationCount }?.toTypedArray()
        sameAmountCounts = companies?.map { it.sameAmountCompanyCount }?.toTypedArray()
        belowMinimumCount = companies?.count { it.position == BidAmountPosition.BELOW_MINIMUM }
        abovePlannedPriceCount = companies?.count { it.position == BidAmountPosition.ABOVE_PLANNED_PRICE }
        baseAmount = calculation?.baseAmount
        aValue = calculation?.aValue
        plannedPriceRate = calculation?.plannedPriceRate?.toStoredRate()
        reservePriceRange = calculation?.reservePriceRange?.toShort()
        drawnNumbers = calculation?.drawnNumbers?.toTypedArray()
    }

    private fun saveAgency(name: String): Int {
        dsl
            .insertInto(BID_OPENING_AGENCIES)
            .set(BID_OPENING_AGENCIES.NAME, name)
            .onConflict(BID_OPENING_AGENCIES.NAME)
            .doNothing()
            .execute()
        return requireNotNull(
            dsl
                .select(BID_OPENING_AGENCIES.ID)
                .from(BID_OPENING_AGENCIES)
                .where(BID_OPENING_AGENCIES.NAME.eq(name))
                .fetchOne(BID_OPENING_AGENCIES.ID),
        )
    }

    /**
     * 사업자번호마다 업체 하나를 두고, 상호는 상호를 알려 준 가장 최근 개찰의 값으로 맞춘다. 개찰은 순서 없이 계산하므로 상호를 읽은
     * 개찰의 시각을 견준다. 여러 작업이 겹쳐도 서로 기다리다 멈추지 않도록 사업자번호 순서로 저장한다.
     *
     * @return 사업자번호별 업체 ID. 사업자번호를 모르는 업체는 없다.
     */
    private fun saveBidders(command: BidOpeningAnalysisSaveCommand): Map<String?, Int?> {
        val bidders =
            command.bidders
                .filter { it.businessNumber?.matches(BUSINESS_NUMBER) == true }
                .distinctBy { it.businessNumber }
                .sortedBy { it.businessNumber }
        if (bidders.isEmpty()) return emptyMap()
        val businessNumbers = bidders.map { it.businessNumber }.toTypedArray()
        dsl.execute(
            """
            INSERT INTO bid_opening_bidders AS stored (business_number, company_name, name_opened_at)
            SELECT bidder.business_number, bidder.company_name, CASE WHEN bidder.company_name IS NOT NULL THEN ?::timestamptz END
            FROM unnest(?::varchar[], ?::varchar[]) AS bidder(business_number, company_name)
            ON CONFLICT (business_number) DO UPDATE
            SET company_name = excluded.company_name, name_opened_at = excluded.name_opened_at
            WHERE excluded.name_opened_at >= COALESCE(stored.name_opened_at, '-infinity')
            """.trimIndent(),
            command.opening.openedAt,
            businessNumbers,
            bidders.map { it.companyName }.toTypedArray(),
        )
        return dsl
            .select(BID_OPENING_BIDDERS.BUSINESS_NUMBER, BID_OPENING_BIDDERS.ID)
            .from(BID_OPENING_BIDDERS)
            .where(BID_OPENING_BIDDERS.BUSINESS_NUMBER.eq(DSL.any(*businessNumbers)))
            .fetchMap(BID_OPENING_BIDDERS.BUSINESS_NUMBER, BID_OPENING_BIDDERS.ID)
    }

    private companion object {
        /** 한 줄만 두는 표다. */
        const val PROGRESS_ID: Short = 1

        /** 재입찰이 정해지면 다음 회차를 이 상태로 미리 만든다. */
        const val NOT_PUBLISHED = "NOT_PUBLISHED"

        private val BUSINESS_NUMBER = Regex("[0-9]{10}")
        private val OPENED_AT =
            DSL.coalesce(BID_NOTICE_RESULTS.ACTUAL_OPEN_AT, BID_NOTICE_RESULTS.PLANNED_OPEN_AT, BID_NOTICES.OPEN_DATE)
    }
}
