package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNTS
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
        return bidNoticeIds.associateWith { bidNoticeId ->
            val baseAmount = baseAmounts[bidNoticeId]
            val aValue = aValues[bidNoticeId]
            AdminBidNoticeBaseAValueFacts(
                baseAmountPublicationStatus = baseAmount?.publicationStatus,
                baseAmountSourceJobStatus = baseAmount?.jobStatus,
                aValueAcquisitionStatus = aValue?.acquisitionStatus,
                aValueSourceJobStatus = aValue?.jobStatus,
                lastUpdatedAt = listOfNotNull(baseAmount?.updatedAt, aValue?.updatedAt).maxOrNull(),
            )
        }
    }

    private fun findBaseAmounts(bidNoticeIds: Set<Long>): Map<Long, BaseAmountFacts> =
        dsl
            .select(
                BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID,
                BID_NOTICE_BASE_AMOUNTS.PUBLICATION_STATUS,
                BID_NOTICE_BASE_AMOUNTS.UPDATED_AT,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).from(BID_NOTICE_BASE_AMOUNTS)
            .leftJoin(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
            .on(
                BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_BASE_AMOUNTS.LAST_SOURCE_PAYLOAD_ID).and(
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull,
                ),
            ).leftJoin(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.PROCESSING_JOB_ID).and(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull,
                ),
            ).where(BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID.`in`(bidNoticeIds))
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICE_BASE_AMOUNTS.BID_NOTICE_ID], "기초금액 공고 ID가 없습니다.") },
                {
                    BaseAmountFacts(
                        publicationStatus =
                            adminFactEnum(requiredAdminFact(it[BID_NOTICE_BASE_AMOUNTS.PUBLICATION_STATUS], "기초금액 상태가 없습니다.")),
                        jobStatus =
                            it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS]?.let { value ->
                                adminFactEnum<NaraSourcePayloadJobStatus>(value)
                            },
                        updatedAt = requiredAdminFact(it[BID_NOTICE_BASE_AMOUNTS.UPDATED_AT], "기초금액 수정시각이 없습니다."),
                    )
                },
            )

    private fun findAValues(bidNoticeIds: Set<Long>): Map<Long, AValueFacts> =
        dsl
            .select(
                BID_NOTICE_A_VALUES.BID_NOTICE_ID,
                BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                BID_NOTICE_A_VALUES.UPDATED_AT,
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
                    )
                },
            )

    private data class BaseAmountFacts(
        val publicationStatus: BidNoticeBaseAmountPublicationStatus,
        val jobStatus: NaraSourcePayloadJobStatus?,
        val updatedAt: OffsetDateTime,
    )

    private data class AValueFacts(
        val acquisitionStatus: BidNoticeAValueAcquisitionStatus,
        val jobStatus: NaraSourcePayloadJobStatus?,
        val updatedAt: OffsetDateTime,
    )
}

internal data class AdminBidNoticeBaseAValueFacts(
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus?,
    val baseAmountSourceJobStatus: NaraSourcePayloadJobStatus?,
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus?,
    val aValueSourceJobStatus: NaraSourcePayloadJobStatus?,
    val lastUpdatedAt: OffsetDateTime?,
)
