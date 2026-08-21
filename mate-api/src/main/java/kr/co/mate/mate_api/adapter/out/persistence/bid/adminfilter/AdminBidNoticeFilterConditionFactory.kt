package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeFinalIndustryConditionBuilder
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountPresence
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDataQualityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeDateType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeEligibilityFlag
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeQuickFilter
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeScheduleStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_ENRICHMENT_STATUSES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import org.jooq.Condition
import org.jooq.Field
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.OffsetDateTime

/** 관리자 전용 필터를 공고 목록의 correlated SQL 조건으로 변환한다. */
@Component
class AdminBidNoticeFilterConditionFactory(
    private val finalIndustryConditionBuilder: BidNoticeFinalIndustryConditionBuilder,
) {
    /** 관리자 조건을 조합하고 BASE_PRICE 조건은 이미 join된 공고별 aggregate field만 참조한다. */
    fun condition(
        query: AdminBidNoticeListQuery,
        evaluatedAt: OffsetDateTime,
        baseAmountAggregate: AdminBidNoticeBaseAmountAggregate? = null,
    ): Condition = condition(query, evaluatedAt, baseAmountAggregate?.toQuerySource())

    /** 관리자 표시 행 조건에서 BASE_PRICE 의미를 현재 행의 raw 값으로 전환한다. */
    internal fun conditionForRow(
        query: AdminBidNoticeListQuery,
        evaluatedAt: OffsetDateTime,
        rowBaseAmount: Field<Long?>,
    ): Condition = condition(query, evaluatedAt, rowQuerySource(query, rowBaseAmount))

    /** 관리자 조건 의미는 공유하고 기초금액 해석만 공고 aggregate 또는 현재 행 source로 전환한다. */
    private fun condition(
        query: AdminBidNoticeListQuery,
        evaluatedAt: OffsetDateTime,
        baseAmountSource: BaseAmountQuerySource?,
    ): Condition {
        var condition: Condition = DSL.noCondition()

        query.scheduleStatus?.let { condition = condition.and(scheduleCondition(it, evaluatedAt)) }
        if (query.from != null || query.to != null) {
            condition = condition.and(dateCondition(query.dateType, query.from, query.to, evaluatedAt))
        }
        query.industryKeyword?.let { condition = condition.and(finalIndustryConditionBuilder.keywordExists(it)) }
        query.participationRegionKeyword?.let { condition = condition.and(regionKeywordCondition(it)) }
        if (query.eligibilityFlags.isNotEmpty()) {
            condition = condition.and(query.eligibilityFlags.map(::eligibilityCondition).reduce(Condition::or))
        }
        condition = condition.and(amountCondition(query, baseAmountSource))
        query.lowerBoundRateMin?.let { condition = condition.and(BID_NOTICES.LOWER_BOUND_RATE.ge(it)) }
        query.lowerBoundRateMax?.let { condition = condition.and(BID_NOTICES.LOWER_BOUND_RATE.le(it)) }
        condition = condition.and(baseAmountStatusCondition(query.baseAmountStatuses))
        condition = condition.and(aValueStatusCondition(query.aValueStatuses))
        condition = condition.and(participationStatusCondition(query.participationRegionStatuses))
        condition = condition.and(regionMappingStatusCondition(query.regionMappingStatuses))
        if (query.dataQualityFlags.isNotEmpty()) {
            condition = condition.and(query.dataQualityFlags.map { dataQualityCondition(it, baseAmountSource) }.reduce(Condition::or))
        }
        if (query.quickFilters.isNotEmpty()) {
            condition =
                condition.and(
                    query.quickFilters.map { quickFilterCondition(it, evaluatedAt, baseAmountSource) }.reduce(Condition::or),
                )
        }
        return condition
    }

    /** 기존 안정 tie-break를 유지하며 BASE_PRICE는 active 공식 값의 최댓값으로 정렬한다. */
    fun sortFields(
        query: AdminBidNoticeListQuery,
        baseAmountAggregate: AdminBidNoticeBaseAmountAggregate? = null,
    ): List<SortField<*>> = sortFields(query, baseAmountAggregate?.toQuerySource())

    /** 관리자 표시 행 정렬에서 BASE_PRICE 주 정렬을 현재 행 값으로 전환한다. */
    internal fun sortFieldsForRow(
        query: AdminBidNoticeListQuery,
        rowBaseAmount: Field<Long?>,
    ): List<SortField<*>> = sortFields(query, rowQuerySource(query, rowBaseAmount))

    /** 선택 금액 source로 주 정렬을 만들고 모든 관리자 정렬에 공고 ID tie-break를 보존한다. */
    private fun sortFields(
        query: AdminBidNoticeListQuery,
        baseAmountSource: BaseAmountQuerySource?,
    ): List<SortField<*>> =
        when (query.sort) {
            AdminBidNoticeListSort.BID_CLOSE_ASC ->
                listOf(BID_NOTICES.BID_END_DATE.asc().nullsLast(), BID_NOTICES.ID.asc())
            AdminBidNoticeListSort.BID_CLOSE_DESC ->
                listOf(BID_NOTICES.BID_END_DATE.desc().nullsLast(), BID_NOTICES.ID.asc())
            AdminBidNoticeListSort.UPDATED_DESC ->
                listOf(BID_NOTICES.UPDATED_AT.desc().nullsLast(), BID_NOTICES.ID.asc())
            AdminBidNoticeListSort.AMOUNT_DESC ->
                listOf(amountField(query.amountType, baseAmountSource).desc().nullsLast(), BID_NOTICES.ID.asc())
        }

    private fun scheduleCondition(
        status: AdminBidNoticeScheduleStatus,
        now: OffsetDateTime,
    ): Condition =
        when (status) {
            AdminBidNoticeScheduleStatus.UPCOMING -> BID_NOTICES.BID_BEGIN_DATE.isNotNull.and(BID_NOTICES.BID_BEGIN_DATE.gt(now))
            AdminBidNoticeScheduleStatus.OPEN ->
                BID_NOTICES.BID_BEGIN_DATE
                    .isNotNull
                    .and(BID_NOTICES.BID_BEGIN_DATE.le(now))
                    .and(BID_NOTICES.BID_END_DATE.isNotNull)
                    .and(BID_NOTICES.BID_END_DATE.gt(now))
            AdminBidNoticeScheduleStatus.CLOSED ->
                BID_NOTICES.BID_END_DATE
                    .isNotNull
                    .and(BID_NOTICES.BID_END_DATE.le(now))
                    .and(BID_NOTICES.OPEN_DATE.isNull.or(BID_NOTICES.OPEN_DATE.gt(now)))
            AdminBidNoticeScheduleStatus.OPENED -> BID_NOTICES.OPEN_DATE.isNotNull.and(BID_NOTICES.OPEN_DATE.le(now))
        }

    private fun dateCondition(
        type: AdminBidNoticeDateType,
        from: LocalDate?,
        to: LocalDate?,
        evaluatedAt: OffsetDateTime,
    ): Condition {
        val field =
            when (type) {
                AdminBidNoticeDateType.NOTICE_PUBLISHED -> BID_NOTICES.NOTICE_PUBLISHED_AT
                AdminBidNoticeDateType.BID_BEGIN -> BID_NOTICES.BID_BEGIN_DATE
                AdminBidNoticeDateType.BID_CLOSE -> BID_NOTICES.BID_END_DATE
                AdminBidNoticeDateType.OPEN -> BID_NOTICES.OPEN_DATE
            }
        var condition: Condition = DSL.noCondition()
        from?.let { condition = condition.and(field.ge(it.atStartOfDay(evaluatedAt.offset).toOffsetDateTime())) }
        to?.let { condition = condition.and(field.lt(it.plusDays(1).atStartOfDay(evaluatedAt.offset).toOffsetDateTime())) }
        return condition
    }

    private fun regionKeywordCondition(keyword: String): Condition {
        val normalized = "%${escapeLike(keyword)}%"
        return DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .leftJoin(REGIONS)
                .on(REGIONS.ID.eq(BID_NOTICE_PARTICIPATION_REGIONS.REGION_ID).and(REGIONS.DELETED_AT.isNull))
                .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                .and(
                    BID_NOTICE_PARTICIPATION_REGIONS.RAW_REGION_NAME
                        .likeIgnoreCase(normalized, LIKE_ESCAPE)
                        .or(BID_NOTICE_PARTICIPATION_REGIONS.NORMALIZED_REGION_NAME.likeIgnoreCase(normalized, LIKE_ESCAPE))
                        .or(REGIONS.NAME.likeIgnoreCase(normalized, LIKE_ESCAPE))
                        .or(REGIONS.FULL_NAME.likeIgnoreCase(normalized, LIKE_ESCAPE)),
                ),
        )
    }

    private fun eligibilityCondition(flag: AdminBidNoticeEligibilityFlag): Condition =
        when (flag) {
            AdminBidNoticeEligibilityFlag.LOCAL_RESTRICTED -> BID_NOTICES.IS_LOCAL_RESTRICTED.isTrue
            AdminBidNoticeEligibilityFlag.JOINT_VENTURE_MANDATORY ->
                BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE.eq("APPLICABLE")
            AdminBidNoticeEligibilityFlag.PQ_REQUIRED -> BID_NOTICES.IS_PQ_REQUIRED.isTrue
            AdminBidNoticeEligibilityFlag.PERFORMANCE_RECORD_REQUIRED -> BID_NOTICES.PERFORMANCE_COMPETITION.isTrue
            AdminBidNoticeEligibilityFlag.SITE_EXPLANATION_REQUIRED -> BID_NOTICES.IS_SITE_EXPLANATION_REQUIRED.isTrue
            AdminBidNoticeEligibilityFlag.CROSS_MARKET_ALLOWED -> BID_NOTICES.MUTUAL_MARKET_ENTRY_ALLOWED.isTrue
            AdminBidNoticeEligibilityFlag.DETAILED_BID -> BID_NOTICES.IS_DETAILED_BID.isTrue
        }

    /** BASE_PRICE는 source가 조립한 안전한 범위를, 다른 금액은 공고 field 범위를 적용한다. */
    private fun amountCondition(
        query: AdminBidNoticeListQuery,
        baseAmountSource: BaseAmountQuerySource?,
    ): Condition {
        if (query.amountMin == null && query.amountMax == null && query.amountPresence == null) return DSL.noCondition()
        if (query.amountType == AdminBidNoticeAmountType.BASE_PRICE) {
            val source = requireBaseAmountSource(baseAmountSource)
            var condition: Condition = DSL.noCondition()
            if (query.amountMin != null || query.amountMax != null) {
                condition = condition.and(source.matchesRequestedRange)
            }
            query.amountPresence?.let {
                condition =
                    condition.and(
                        if (it == AdminBidNoticeAmountPresence.HAS_VALUE) {
                            source.value.isNotNull
                        } else {
                            source.value.isNull
                        },
                    )
            }
            return condition
        }
        val field = amountField(query.amountType, baseAmountSource)
        var condition: Condition = DSL.noCondition()
        query.amountMin?.let { condition = condition.and(field.ge(it)) }
        query.amountMax?.let { condition = condition.and(field.le(it)) }
        query.amountPresence?.let {
            condition = condition.and(if (it == AdminBidNoticeAmountPresence.HAS_VALUE) field.isNotNull else field.isNull)
        }
        return condition
    }

    private fun amountField(
        type: AdminBidNoticeAmountType,
        baseAmountSource: BaseAmountQuerySource?,
    ): Field<Long?> =
        when (type) {
            AdminBidNoticeAmountType.BUDGET -> BID_NOTICES.BUDGET_AMOUNT
            AdminBidNoticeAmountType.ESTIMATED_PRICE -> BID_NOTICES.ESTIMATED_PRICE
            AdminBidNoticeAmountType.BASE_PRICE -> requireBaseAmountSource(baseAmountSource).value
        }

    private fun baseAmountStatusCondition(statuses: Set<BidNoticeBaseAmountPublicationStatus>): Condition {
        if (statuses.isEmpty()) return DSL.noCondition()
        return DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS.`in`(statuses.map { it.name })),
        )
    }

    private fun aValueStatusCondition(statuses: Set<BidNoticeAValueAcquisitionStatus>): Condition {
        if (statuses.isEmpty()) return DSL.noCondition()
        return DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_A_VALUES)
                .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_A_VALUES.ACQUISITION_STATUS.`in`(statuses.map { it.name })),
        )
    }

    private fun participationStatusCondition(statuses: Set<BidNoticeEnrichmentStatus>): Condition {
        if (statuses.isEmpty()) return DSL.noCondition()
        val explicitStatuses = statuses - BidNoticeEnrichmentStatus.UNKNOWN
        var condition: Condition = DSL.falseCondition()
        if (explicitStatuses.isNotEmpty()) {
            condition = condition.or(enrichmentStatusExists("PARTICIPATION_REGION", explicitStatuses.map { it.name }.toSet()))
        }
        if (BidNoticeEnrichmentStatus.UNKNOWN in statuses) {
            condition =
                condition
                    .or(enrichmentStatusExists("PARTICIPATION_REGION", setOf(BidNoticeEnrichmentStatus.UNKNOWN.name)))
                    .or(enrichmentStatusExists("PARTICIPATION_REGION").not())
        }
        return condition
    }

    private fun regionMappingStatusCondition(statuses: Set<BidNoticeParticipationRegionMappingStatus>): Condition {
        if (statuses.isEmpty()) return DSL.noCondition()
        return DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull)
                .and(BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS.`in`(statuses.map { it.name })),
        )
    }

    private fun dataQualityCondition(
        flag: AdminBidNoticeDataQualityFlag,
        baseAmountSource: BaseAmountQuerySource?,
    ): Condition =
        when (flag) {
            AdminBidNoticeDataQualityFlag.MISSING_SCHEDULE ->
                BID_NOTICES.NOTICE_PUBLISHED_AT
                    .isNull
                    .or(BID_NOTICES.BID_BEGIN_DATE.isNull)
                    .or(BID_NOTICES.BID_END_DATE.isNull)
                    .or(BID_NOTICES.OPEN_DATE.isNull)
            AdminBidNoticeDataQualityFlag.MISSING_AMOUNT ->
                BID_NOTICES.BUDGET_AMOUNT.isNull
                    .and(BID_NOTICES.ESTIMATED_PRICE.isNull)
                    .and(baseAmountExists(baseAmountSource).not())
            AdminBidNoticeDataQualityFlag.PUBLISHED_BASE_PRICE_MISSING ->
                baseAmountStatusExists(setOf(BidNoticeBaseAmountPublicationStatus.PUBLISHED.name))
                    .and(baseAmountExists(baseAmountSource).not())
            AdminBidNoticeDataQualityFlag.LOCAL_RESTRICTED_WITHOUT_REGION ->
                BID_NOTICES.IS_LOCAL_RESTRICTED.isTrue.and(activeParticipationRegionExists().not())
            AdminBidNoticeDataQualityFlag.INDUSTRY_RESTRICTED_WITHOUT_INDUSTRY ->
                BID_NOTICES.IS_INDUSTRY_RESTRICTED.isTrue.and(activeIndustryExists().not())
            AdminBidNoticeDataQualityFlag.ORIGINAL_NOTICE_MISSING -> originalNoticeExists().not()
        }

    private fun quickFilterCondition(
        filter: AdminBidNoticeQuickFilter,
        now: OffsetDateTime,
        baseAmountSource: BaseAmountQuerySource?,
    ): Condition =
        when (filter) {
            AdminBidNoticeQuickFilter.ACTION_REQUIRED -> warningIssueExists().and(collectionFailureExists().not())
            AdminBidNoticeQuickFilter.ENRICHMENT_INCOMPLETE -> enrichmentIncompleteCondition()
            AdminBidNoticeQuickFilter.COLLECTION_FAILED -> collectionFailureExists()
            AdminBidNoticeQuickFilter.A_VALUE_REVIEW ->
                aValueStatusExists(setOf(BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED.name))
            AdminBidNoticeQuickFilter.BASE_AMOUNT_MISSING ->
                baseAmountExists(baseAmountSource)
                    .not()
                    .and(baseAmountStatusExists(setOf(BidNoticeBaseAmountPublicationStatus.PUBLISHED.name)).not())
            AdminBidNoticeQuickFilter.REGION_REVIEW -> regionReviewExists()
            AdminBidNoticeQuickFilter.INDUSTRY_MISSING ->
                BID_NOTICES.IS_INDUSTRY_RESTRICTED.isTrue.and(activeIndustryExists().not())
            AdminBidNoticeQuickFilter.DATA_ANOMALY -> anyQualityIssueExists()
            AdminBidNoticeQuickFilter.CLOSING_TODAY ->
                BID_NOTICES.BID_END_DATE
                    .ge(now.toLocalDate().atStartOfDay(now.offset).toOffsetDateTime())
                    .and(
                        BID_NOTICES.BID_END_DATE.lt(
                            now
                                .toLocalDate()
                                .plusDays(1)
                                .atStartOfDay(now.offset)
                                .toOffsetDateTime(),
                        ),
                    )
            AdminBidNoticeQuickFilter.CHANGED_OR_CANCELLED ->
                BID_NOTICES.STATUS.`in`(BidNoticeStatus.MODIFIED.name, BidNoticeStatus.CANCELLED.name, BidNoticeStatus.REBID.name)
        }

    private fun baseAmountExists(baseAmountSource: BaseAmountQuerySource?): Condition =
        requireBaseAmountSource(baseAmountSource).value.isNotNull

    private fun requireBaseAmountSource(baseAmountSource: BaseAmountQuerySource?): BaseAmountQuerySource =
        requireNotNull(baseAmountSource) { "BASE_PRICE 조건에는 기초금액 query source가 필요합니다." }

    /** 기존 공고별 aggregate의 대표 값과 range 판정을 공통 금액 context로 감싼다. */
    private fun AdminBidNoticeBaseAmountAggregate.toQuerySource(): BaseAmountQuerySource =
        BaseAmountQuerySource(
            value = maxBaseAmount,
            matchesRequestedRange = matchesRequestedRange.isTrue,
        )

    /** 현재 행 값에 존재하는 min/max만 결합해 nullable 경계를 안전하게 만든다. */
    private fun rowQuerySource(
        query: AdminBidNoticeListQuery,
        rowBaseAmount: Field<Long?>,
    ): BaseAmountQuerySource {
        var requestedRange: Condition = DSL.noCondition()
        query.amountMin?.let { requestedRange = requestedRange.and(rowBaseAmount.ge(it)) }
        query.amountMax?.let { requestedRange = requestedRange.and(rowBaseAmount.le(it)) }
        return BaseAmountQuerySource(rowBaseAmount, requestedRange)
    }

    /** 관리자 조건이 조회 경로와 무관하게 사용하는 기초금액 값과 요청 범위 context다. */
    private data class BaseAmountQuerySource(
        val value: Field<Long?>,
        val matchesRequestedRange: Condition,
    )

    private fun enrichmentIncompleteCondition(): Condition =
        baseAmountStatusExists(setOf("UNCHECKED", "RECHECK_EXHAUSTED"))
            .or(
                aValueStatusExists(
                    setOf("WAITING_BASE_AMOUNT", "APPLICABILITY_UNKNOWN", "RECONCILIATION_REQUIRED", "RECHECK_EXHAUSTED"),
                ),
            ).or(currentEnrichmentSucceeded("PARTICIPATION_REGION", NaraCollectionRunOperation.PARTICIPATION_REGION).not())
            .or(currentEnrichmentSucceeded("LICENSE_LIMIT", NaraCollectionRunOperation.LICENSE_LIMIT).not())

    private fun warningIssueExists(): Condition =
        currentRunJobStatusExists(setOf(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name))
            .or(currentFeatureSourceJobStatusExists(setOf(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name)))
            .or(regionReviewExists())
            .or(aValueStatusExists(setOf(BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED.name)))

    private fun collectionFailureExists(): Condition =
        latestCollectionRunStatusExists(setOf("FAILED", "PARTIALLY_FAILED"))
            .or(currentRunJobStatusExists(setOf(NaraSourcePayloadJobStatus.FAILED.name)))
            .or(currentEnrichmentFailed("PARTICIPATION_REGION"))
            .or(currentEnrichmentFailed("LICENSE_LIMIT"))
            .or(currentOperationFailed(NaraCollectionRunOperation.PARTICIPATION_REGION))
            .or(currentOperationFailed(NaraCollectionRunOperation.LICENSE_LIMIT))
            .or(currentOperationFailed(NaraCollectionRunOperation.BASE_AMOUNT))
            .or(currentFeatureSourceJobStatusExists(setOf(NaraSourcePayloadJobStatus.FAILED.name)))
            .or(latestBaseAmountTargetFailureExists())
            .or(purchaseItemSectionFailed())
            .or(latestBidResultExternalFailureExists())

    private fun anyQualityIssueExists(): Condition =
        collectionFailureExists()
            .or(warningIssueExists())
            .or(latestCollectionRunExists().not())
            .or(currentRunPendingOrMissing())
            .or(enrichmentStatusExists("PARTICIPATION_REGION", setOf("UNKNOWN", "FETCH_FAILED")))
            .or(enrichmentStatusExists("PARTICIPATION_REGION").not())
            .or(enrichmentStatusExists("LICENSE_LIMIT", setOf("UNKNOWN", "FETCH_FAILED")))
            .or(enrichmentStatusExists("LICENSE_LIMIT").not())
            .or(BID_NOTICES.NOTICE_PUBLISHED_AT.isNull)
            .or(BID_NOTICES.CONTRACT_METHOD.isNull)

    private fun currentRunPendingOrMissing(): Condition =
        CURRENT_RUN_OPERATIONS
            .map { operation ->
                currentRunOperationJobExists(operation).not().or(
                    currentRunOperationJobStatusExists(
                        operation,
                        setOf("RECEIVED", "PROCESSING", "RETRY_WAIT"),
                    ),
                )
            }.reduce(Condition::or)

    private fun latestCollectionRunExists(): Condition = originalNoticeExists()

    private fun latestCollectionRunStatusExists(statuses: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.ID.eq(latestCollectionRunId()))
                .and(NARA_COLLECTION_RUNS.STATUS.`in`(statuses))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull),
        )

    private fun currentRunJobStatusExists(statuses: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(latestCollectionRunId()))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.`in`(CURRENT_RUN_OPERATIONS.map { it.name }))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(statuses))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull),
        )

    private fun currentRunOperationJobExists(operation: NaraCollectionRunOperation): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(latestCollectionRunId()))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(operation.name))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull),
        )

    private fun currentRunOperationJobStatusExists(
        operation: NaraCollectionRunOperation,
        statuses: Set<String>,
    ): Condition =
        currentRunOperationJobExists(operation).and(
            DSL.exists(
                DSL
                    .selectOne()
                    .from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                    .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.eq(latestCollectionRunId()))
                    .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.eq(operation.name))
                    .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(statuses))
                    .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull),
            ),
        )

    private fun latestCollectionRunId(): Field<Long?> =
        DSL.field(
            DSL
                .select(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID)
                .from(NARA_COLLECTION_RUN_NOTICES)
                .join(NARA_COLLECTION_RUNS)
                .on(NARA_COLLECTION_RUNS.ID.eq(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID))
                .where(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .orderBy(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.desc(), NARA_COLLECTION_RUN_NOTICES.ID.desc())
                .limit(1),
        )

    private fun originalNoticeExists(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(NARA_COLLECTION_RUN_NOTICES)
                .join(BID_NOTICE_SOURCE_PAYLOADS)
                .on(BID_NOTICE_SOURCE_PAYLOADS.ID.eq(NARA_COLLECTION_RUN_NOTICES.SOURCE_PAYLOAD_ID))
                .where(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
                .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull),
        )

    private fun enrichmentStatusExists(
        type: String,
        statuses: Set<String>? = null,
    ): Condition {
        var query =
            DSL
                .selectOne()
                .from(BID_NOTICE_ENRICHMENT_STATUSES)
                .where(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(type))
                .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull)
        if (statuses != null) query = query.and(BID_NOTICE_ENRICHMENT_STATUSES.STATUS.`in`(statuses))
        return DSL.exists(query)
    }

    private fun currentEnrichmentSucceeded(
        type: String,
        operation: NaraCollectionRunOperation,
    ): Condition =
        DSL
            .exists(
                DSL
                    .selectOne()
                    .from(BID_NOTICE_ENRICHMENT_STATUSES)
                    .where(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(type))
                    .and(BID_NOTICE_ENRICHMENT_STATUSES.STATUS.`in`("HAS_ROWS", "NO_ROWS"))
                    .and(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID.eq(latestCollectionRunId()))
                    .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull),
            ).and(currentOperationStatusExists(operation, setOf("COMPLETED")))

    private fun currentEnrichmentFailed(type: String): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_ENRICHMENT_STATUSES)
                .where(BID_NOTICE_ENRICHMENT_STATUSES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_ENRICHMENT_STATUSES.ENRICHMENT_TYPE.eq(type))
                .and(BID_NOTICE_ENRICHMENT_STATUSES.STATUS.eq(BidNoticeEnrichmentStatus.FETCH_FAILED.name))
                .and(BID_NOTICE_ENRICHMENT_STATUSES.COLLECTION_RUN_ID.eq(latestCollectionRunId()))
                .and(BID_NOTICE_ENRICHMENT_STATUSES.DELETED_AT.isNull),
        )

    private fun currentOperationFailed(operation: NaraCollectionRunOperation): Condition =
        currentOperationStatusExists(operation, setOf("PARTIALLY_FAILED", "FAILED", "SKIPPED", "ABORTED"))

    private fun currentOperationStatusExists(
        operation: NaraCollectionRunOperation,
        statuses: Set<String>,
    ): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(NARA_COLLECTION_RUN_OPERATIONS)
                .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.eq(latestCollectionRunId()))
                .and(NARA_COLLECTION_RUN_OPERATIONS.OPERATION.eq(operation.name))
                .and(NARA_COLLECTION_RUN_OPERATIONS.STATUS.`in`(statuses))
                .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull),
        )

    private fun baseAmountStatusExists(statuses: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS.`in`(statuses)),
        )

    private fun aValueStatusExists(statuses: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_A_VALUES)
                .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_A_VALUES.ACQUISITION_STATUS.`in`(statuses)),
        )

    private fun lastBaseAmountJobStatusExists(statuses: Set<String>): Condition =
        DSL
            .exists(
                DSL
                    .selectOne()
                    .from(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
                    .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                    .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                    .where(
                        BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(baseAmountLastPayloadId()),
                    ).and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(statuses))
                    .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                    .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull),
            ).or(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
                        .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                        .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
                        .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(aValueLastPayloadId()))
                        .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`in`(statuses))
                        .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                        .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull),
                ),
            )

    private fun currentFeatureSourceJobStatusExists(statuses: Set<String>): Condition =
        lastBaseAmountJobStatusExists(statuses)
            .or(latestPurchaseItemSourceJobStatusExists(statuses))
            .or(latestBidResultSourceJobStatusExists(statuses))

    private fun latestPurchaseItemSourceJobStatusExists(statuses: Set<String>): Condition {
        val job = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.`as`("admin_latest_purchase_source_job")
        return DSL.exists(
            DSL
                .selectOne()
                .from(job)
                .where(job.ID.eq(latestPurchaseItemSourceJobId()))
                .and(job.STATUS.`in`(statuses)),
        )
    }

    /** 최신 구매품목 target에 연결된 활성 Job 중 현재 상태를 대표하는 한 건을 찾는다. */
    private fun latestPurchaseItemSourceJobId(): Field<Long?> {
        val targetPayload = BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.`as`("admin_purchase_target_payload")
        val sourcePayload = BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.`as`("admin_purchase_source_payload")
        val job = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.`as`("admin_purchase_source_job")
        return DSL.field(
            DSL
                .select(job.ID)
                .from(targetPayload)
                .join(sourcePayload)
                .on(sourcePayload.ID.eq(targetPayload.SOURCE_PAYLOAD_ID))
                .join(job)
                .on(job.ID.eq(sourcePayload.PROCESSING_JOB_ID))
                .where(targetPayload.TARGET_ID.eq(latestPurchaseItemTargetId()))
                .and(sourcePayload.DELETED_AT.isNull)
                .and(job.DELETED_AT.isNull)
                .orderBy(job.UPDATED_AT.desc(), job.ID.desc())
                .limit(1),
        )
    }

    private fun latestBidResultSourceJobStatusExists(statuses: Set<String>): Condition {
        val target = BID_NOTICE_RESULT_COLLECTION_TARGETS.`as`("admin_result_target")
        val job = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.`as`("admin_latest_result_source_job")
        return DSL.exists(
            DSL
                .selectOne()
                .from(target)
                .join(job)
                .on(job.ID.eq(latestBidResultSourceJobId(target.ID)))
                .where(target.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(target.COLLECTION_RUN_ID.eq(latestBidResultRunId()))
                .and(job.STATUS.`in`(statuses)),
        )
    }

    /** 개찰결과 target 하나에 연결된 활성 Job 중 현재 상태를 대표하는 한 건을 찾는다. */
    private fun latestBidResultSourceJobId(targetId: Field<Long?>): Field<Long?> {
        val sourcePayload = BID_NOTICE_RESULT_SOURCE_PAYLOADS.`as`("admin_result_source_payload")
        val job = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.`as`("admin_result_source_job")
        return DSL.field(
            DSL
                .select(job.ID)
                .from(sourcePayload)
                .join(job)
                .on(job.ID.eq(sourcePayload.PROCESSING_JOB_ID))
                .where(sourcePayload.COLLECTION_TARGET_ID.eq(targetId))
                .and(sourcePayload.DELETED_AT.isNull)
                .and(job.DELETED_AT.isNull)
                .orderBy(job.UPDATED_AT.desc(), job.ID.desc())
                .limit(1),
        )
    }

    private fun baseAmountLastPayloadId(): Field<Long?> =
        DSL.field(
            DSL
                .select(BID_NOTICE_BASE_AMOUNTS.SOURCE_PAYLOAD_ID)
                .from(BID_NOTICE_BASE_AMOUNTS)
                .where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq("NOTICE"))
                .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull),
        )

    private fun aValueLastPayloadId(): Field<Long?> =
        DSL.field(
            DSL
                .select(BID_NOTICE_A_VALUES.LAST_SOURCE_PAYLOAD_ID)
                .from(BID_NOTICE_A_VALUES)
                .where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.eq(BID_NOTICES.ID)),
        )

    private fun purchaseItemSectionFailed(): Condition =
        DSL
            .exists(
                DSL
                    .selectOne()
                    .from(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
                    .where(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .and(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID.eq(latestPurchaseItemTargetId()))
                    .and(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS.eq(BidNoticeEnrichmentStatus.FETCH_FAILED.name)),
            ).or(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                        .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.eq(latestPurchaseItemTargetId()))
                        .and(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.OUTCOME.eq("EXTERNAL_FAILED")),
                ),
            )

    private fun latestBidResultExternalFailureExists(): Condition {
        val latestTarget = BID_NOTICE_RESULT_COLLECTION_TARGETS.`as`("admin_latest_result_target")
        return DSL.exists(
            DSL
                .selectOne()
                .from(latestTarget)
                .where(latestTarget.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(latestTarget.OUTCOME.eq("EXTERNAL_FAILED"))
                .and(latestTarget.COLLECTION_RUN_ID.eq(latestBidResultRunId())),
        )
    }

    private fun latestPurchaseItemTargetId(): Field<Long?> =
        DSL.field(
            DSL
                .select(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID)
                .from(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS)
                .where(BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .orderBy(
                    BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.COLLECTION_RUN_ID.desc(),
                    BID_NOTICE_PURCHASE_ITEM_COLLECTION_TARGETS.ID.desc(),
                ).limit(1),
        )

    private fun latestBaseAmountTargetFailureExists(): Condition =
        listOf("BASE_AMOUNT", "A_VALUE")
            .map { targetType ->
                val target = BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.`as`("admin_${targetType.lowercase()}_target")
                val payload = BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.`as`("admin_${targetType.lowercase()}_payload")
                val job = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.`as`("admin_${targetType.lowercase()}_job")
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(target)
                        .leftJoin(payload)
                        .on(payload.ID.eq(target.SOURCE_PAYLOAD_ID))
                        .leftJoin(job)
                        .on(job.ID.eq(payload.PROCESSING_JOB_ID))
                        .where(target.ID.eq(latestBaseAmountTargetId(targetType)))
                        .and(
                            target.EXTERNAL_FAILURE_EVENT_ID
                                .isNotNull
                                .or(job.STATUS.eq(NaraSourcePayloadJobStatus.FAILED.name)),
                        ),
                )
            }.reduce(Condition::or)

    private fun latestBaseAmountTargetId(targetType: String): Field<Long?> =
        DSL.field(
            DSL
                .select(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.ID)
                .from(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS)
                .where(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.TARGET_TYPE.eq(targetType))
                .orderBy(
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.COLLECTION_RUN_ID.desc(),
                    BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS.ID.desc(),
                ).limit(1),
        )

    private fun latestBidResultRunId(): Field<Long?> =
        DSL.field(
            DSL
                .select(BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID)
                .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .orderBy(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.COLLECTION_RUN_ID.desc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.desc(),
                ).limit(1),
        )

    private fun regionReviewExists(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.MAPPING_STATUS.`in`("NEEDS_REVIEW", "UNMATCHED"))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull),
        )

    private fun activeParticipationRegionExists(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_PARTICIPATION_REGIONS)
                .where(BID_NOTICE_PARTICIPATION_REGIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_PARTICIPATION_REGIONS.DELETED_AT.isNull),
        )

    private fun activeIndustryExists(): Condition =
        DSL
            .exists(
                DSL
                    .selectOne()
                    .from(BID_NOTICE_INDUSTRIES)
                    .where(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .and(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull),
            ).or(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
                        .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
                        .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
                        .where(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                        .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
                        .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull),
                ),
            )

    private fun escapeLike(value: String): String = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private companion object {
        const val LIKE_ESCAPE = '\\'
        val CURRENT_RUN_OPERATIONS =
            setOf(
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
            )
    }
}
