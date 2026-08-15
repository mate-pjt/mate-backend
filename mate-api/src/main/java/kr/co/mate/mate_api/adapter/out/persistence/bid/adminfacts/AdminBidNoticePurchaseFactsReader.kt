package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentFeatureState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 구매품목 section의 공식 상태와 마지막 source Job을 현재 facts로 변환한다. */
@Component
internal class AdminBidNoticePurchaseFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticePurchaseFacts> {
        val rows =
            dsl
                .select(
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID,
                    BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.UPDATED_AT,
                ).from(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES)
                .where(BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID.`in`(bidNoticeIds))
                .fetch()
        val jobByTarget = findLastJobStatuses(rows.mapNotNull { it[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID] }.toSet())
        return rows.associate {
            val bidNoticeId = requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.BID_NOTICE_ID], "구매품목 공고 ID가 없습니다.")
            val status =
                adminFactEnum<BidNoticeEnrichmentStatus>(
                    requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.STATUS], "구매품목 상태가 없습니다."),
                )
            val targetId = it[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.APPLIED_TARGET_ID]
            bidNoticeId to
                AdminBidNoticePurchaseFacts(
                    state =
                        AdminBidNoticeCurrentFeatureState(
                            hasCurrentFailure = status == BidNoticeEnrichmentStatus.FETCH_FAILED,
                            lastSourceJobStatus = targetId?.let(jobByTarget::get),
                        ),
                    updatedAt = requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_SECTION_STATES.UPDATED_AT], "구매품목 수정시각이 없습니다."),
                )
        }
    }

    private fun findLastJobStatuses(targetIds: Set<Long>): Map<Long, NaraSourcePayloadJobStatus> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).distinctOn(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID)
            .from(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS)
            .join(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS)
            .on(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.ID.eq(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.SOURCE_PAYLOAD_ID))
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.`in`(targetIds))
            .and(BID_NOTICE_PURCHASE_ITEM_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID.asc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT.desc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.desc(),
            ).fetchMap(
                { requiredAdminFact(it[BID_NOTICE_PURCHASE_ITEM_TARGET_PAYLOADS.TARGET_ID], "구매품목 target ID가 없습니다.") },
                {
                    adminFactEnum<NaraSourcePayloadJobStatus>(
                        requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "구매품목 Job 상태가 없습니다."),
                    )
                },
            )
    }
}

internal data class AdminBidNoticePurchaseFacts(
    val state: AdminBidNoticeCurrentFeatureState,
    val updatedAt: OffsetDateTime,
)
