package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 기초금액과 A값의 공고별 현재 상태 및 마지막 source Job을 읽는다. */
@Component
internal class AdminBidNoticeBaseAValueFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeBaseAValueFacts> {
        val baseAmounts = findBaseAmounts(bidNoticeIds)
        val aValues = findAValues(bidNoticeIds)
        val targets = findLatestTargets(bidNoticeIds)
        return bidNoticeIds.associateWith { bidNoticeId ->
            val baseAmount = baseAmounts[bidNoticeId]
            val aValue = aValues[bidNoticeId]
            val baseTarget = targets[bidNoticeId to BASE_AMOUNT]
            val aValueTarget = targets[bidNoticeId to A_VALUE]
            AdminBidNoticeBaseAValueFacts(
                baseAmountPublicationStatus = baseAmount?.publicationStatus,
                baseAmountSourceJobStatus = baseAmount?.jobStatus,
                aValueAcquisitionStatus = aValue?.acquisitionStatus,
                aValueSourceJobStatus = aValue?.jobStatus,
                baseAmountCollectionFacts =
                    baseTarget.toCollectionFacts(
                        baseAmount?.jobStatus,
                        baseAmount?.successfulFetchedAt,
                        baseAmount?.publicationStatus == BidNoticeBaseAmountPublicationStatus.PUBLISHED,
                    ),
                aValueCollectionFacts =
                    aValueTarget.toCollectionFacts(
                        aValue?.jobStatus,
                        aValue?.successfulFetchedAt,
                        aValue?.acquisitionStatus in
                            setOf(
                                BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE,
                                BidNoticeAValueAcquisitionStatus.PUBLISHED,
                                BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED,
                            ),
                    ),
                pureConstructionCost = baseAmount?.pureConstructionCost,
                lastUpdatedAt = listOfNotNull(baseAmount?.updatedAt, aValue?.updatedAt).maxOrNull(),
            )
        }
    }

    /** complete snapshot pair를 공고 전체 성공 근거로 삼고 NOTICE 값의 source 시각은 legacy fallback으로만 사용한다. */
    private fun findBaseAmounts(bidNoticeIds: Set<Long>): Map<Long, BaseAmountFacts> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SOURCE_PAYLOAD_ID,
                BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST,
                BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT,
                BID_NOTICE_BASE_AMOUNTS.UPDATED_AT,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).from(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
            .leftJoin(BID_NOTICE_BASE_AMOUNTS)
            .on(
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID
                    .eq(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                    .and(BID_NOTICE_BASE_AMOUNTS.SCOPE.eq("NOTICE"))
                    .and(BID_NOTICE_BASE_AMOUNTS.DELETED_AT.isNull),
            ).leftJoin(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .on(
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_BASE_AMOUNTS.SOURCE_PAYLOAD_ID).and(
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull,
                ),
            ).leftJoin(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID).and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull,
                ),
            ).where(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID], "기초금액 공고 ID가 없습니다.") },
                {
                    val bidNoticeId =
                        requiredAdminFact(
                            it[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID],
                            "기초금액 공고 ID가 없습니다.",
                        )
                    val lastCompleteSnapshotAt = it[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SNAPSHOT_AT]
                    val lastCompleteSourcePayloadId =
                        it[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_COMPLETE_SOURCE_PAYLOAD_ID]
                    if ((lastCompleteSnapshotAt == null) != (lastCompleteSourcePayloadId == null)) {
                        adminFactConsistencyError("기초금액 complete snapshot pair가 불완전합니다. bidNoticeId=$bidNoticeId")
                    }
                    BaseAmountFacts(
                        publicationStatus =
                            adminFactEnum(
                                requiredAdminFact(
                                    it[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS],
                                    "기초금액 상태가 없습니다.",
                                ),
                            ),
                        pureConstructionCost = it[BID_NOTICE_BASE_AMOUNTS.PURE_CONSTRUCTION_COST],
                        jobStatus =
                            it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS]?.let { value ->
                                adminFactEnum<NaraSourcePayloadJobStatus>(value)
                            },
                        updatedAt =
                            requiredAdminFact(
                                listOfNotNull(
                                    it[BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT],
                                    it[BID_NOTICE_BASE_AMOUNTS.UPDATED_AT],
                                ).maxOrNull(),
                                "기초금액 수정시각이 없습니다.",
                            ),
                        successfulFetchedAt =
                            lastCompleteSnapshotAt ?: it[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT],
                    )
                },
            )

    private fun findAValues(bidNoticeIds: Set<Long>): Map<Long, AValueFacts> =
        dsl
            .select(
                BID_NOTICE_A_VALUES.BID_NOTICE_ID,
                BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                BID_NOTICE_A_VALUES.UPDATED_AT,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).from(BID_NOTICE_A_VALUES)
            .leftJoin(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .on(
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_A_VALUES.LAST_SOURCE_PAYLOAD_ID).and(
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull,
                ),
            ).leftJoin(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID).and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull,
                ),
            ).where(BID_NOTICE_A_VALUES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_A_VALUES.BID_NOTICE_ID], "A값 공고 ID가 없습니다.") },
                {
                    AValueFacts(
                        acquisitionStatus =
                            adminFactEnum(requiredAdminFact(it[BID_NOTICE_A_VALUES.ACQUISITION_STATUS], "A값 상태가 없습니다.")),
                        jobStatus =
                            it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS]?.let { value ->
                                adminFactEnum<NaraSourcePayloadJobStatus>(value)
                            },
                        updatedAt = requiredAdminFact(it[BID_NOTICE_A_VALUES.UPDATED_AT], "A값 수정시각이 없습니다."),
                        successfulFetchedAt = it[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT],
                    )
                },
            )

    private fun findLatestTargets(bidNoticeIds: Set<Long>): Map<Pair<Long, String>, BaseAmountTargetFacts> {
        val target = BID_NOTICE_BASE_AMOUNT_COLLECTION_RUN_TARGETS
        return dsl
            .select(
                target.BID_NOTICE_ID,
                target.TARGET_TYPE,
                target.SOURCE_PAYLOAD_ID,
                target.EXTERNAL_FAILURE_EVENT_ID,
                target.UPDATED_AT,
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).distinctOn(target.BID_NOTICE_ID, target.TARGET_TYPE)
            .from(target)
            .leftJoin(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .on(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(target.SOURCE_PAYLOAD_ID))
            .leftJoin(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(target.BID_NOTICE_ID.`in`(bidNoticeIds))
            .orderBy(target.BID_NOTICE_ID, target.TARGET_TYPE, target.COLLECTION_RUN_ID.desc(), target.ID.desc())
            .fetch()
            .associate { row ->
                val noticeId = requiredAdminFact(row[target.BID_NOTICE_ID], "기초금액 target 공고 ID가 없습니다.")
                val type = requiredAdminFact(row[target.TARGET_TYPE], "기초금액 target 유형이 없습니다.")
                (noticeId to type) to
                    BaseAmountTargetFacts(
                        hasSource = row[target.SOURCE_PAYLOAD_ID] != null,
                        hasExternalFailure = row[target.EXTERNAL_FAILURE_EVENT_ID] != null,
                        jobStatus =
                            row[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS]?.let { value ->
                                adminFactEnum<NaraSourcePayloadJobStatus>(value)
                            },
                        attemptedAt = requiredAdminFact(row[target.UPDATED_AT], "기초금액 target 수정시각이 없습니다."),
                        fetchedAt = row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT],
                    )
            }
    }

    private fun BaseAmountTargetFacts?.toCollectionFacts(
        lastSuccessfulJobStatus: NaraSourcePayloadJobStatus?,
        lastSuccessfulAt: OffsetDateTime?,
        hasSuccessfulProjection: Boolean,
    ): BidNoticeSectionCollectionFacts {
        val current = this
        val effectiveSuccessful = lastSuccessfulJobStatus == NaraSourcePayloadJobStatus.PROCESSED || hasSuccessfulProjection
        return BidNoticeSectionCollectionFacts(
            requestExists = current != null,
            sourceJobStatus =
                if (current != null) {
                    current.jobStatus
                } else {
                    lastSuccessfulJobStatus ?: NaraSourcePayloadJobStatus.PROCESSED.takeIf { effectiveSuccessful }
                },
            currentAttemptHasExternalFailure = current?.hasExternalFailure == true,
            currentAttemptMatchesContent = current?.hasSource == true && current.jobStatus == NaraSourcePayloadJobStatus.PROCESSED,
            lastAttemptedAt = current?.attemptedAt,
            lastSuccessfulAt = lastSuccessfulAt?.takeIf { effectiveSuccessful },
            sourceVersionAt = current?.fetchedAt,
        )
    }

    private data class BaseAmountFacts(
        val publicationStatus: BidNoticeBaseAmountPublicationStatus,
        val pureConstructionCost: Long?,
        val jobStatus: NaraSourcePayloadJobStatus?,
        val updatedAt: OffsetDateTime,
        val successfulFetchedAt: OffsetDateTime?,
    )

    private data class AValueFacts(
        val acquisitionStatus: BidNoticeAValueAcquisitionStatus,
        val jobStatus: NaraSourcePayloadJobStatus?,
        val updatedAt: OffsetDateTime,
        val successfulFetchedAt: OffsetDateTime?,
    )

    private data class BaseAmountTargetFacts(
        val hasSource: Boolean,
        val hasExternalFailure: Boolean,
        val jobStatus: NaraSourcePayloadJobStatus?,
        val attemptedAt: OffsetDateTime,
        val fetchedAt: OffsetDateTime?,
    )

    private companion object {
        const val BASE_AMOUNT = "BASE_AMOUNT"
        const val A_VALUE = "A_VALUE"
    }
}

internal data class AdminBidNoticeBaseAValueFacts(
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus?,
    val baseAmountSourceJobStatus: NaraSourcePayloadJobStatus?,
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus?,
    val aValueSourceJobStatus: NaraSourcePayloadJobStatus?,
    val baseAmountCollectionFacts: BidNoticeSectionCollectionFacts,
    val aValueCollectionFacts: BidNoticeSectionCollectionFacts,
    val pureConstructionCost: Long?,
    val lastUpdatedAt: OffsetDateTime?,
)
