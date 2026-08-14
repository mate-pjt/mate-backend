package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentFeatureState
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetOutcome
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 최신 BID_RESULT target outcome과 그 target의 마지막 source Job을 현재 facts로 변환한다. */
@Component
internal class AdminBidNoticeBidResultFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeBidResultFacts> {
        val targets =
            dsl
                .select(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME,
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT,
                ).distinctOn(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID)
                .from(BID_NOTICE_RESULT_COLLECTION_TARGETS)
                .where(BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.`in`(bidNoticeIds))
                .orderBy(
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID.asc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT.desc(),
                    BID_NOTICE_RESULT_COLLECTION_TARGETS.ID.desc(),
                ).fetch()
        val jobByTarget = findLastJobStatuses(targets.mapNotNull { it[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID] }.toSet())
        return targets.associate {
            val bidNoticeId = requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.BID_NOTICE_ID], "결과 공고 ID가 없습니다.")
            val targetId = requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.ID], "결과 target ID가 없습니다.")
            val outcome =
                adminFactEnum<BidNoticeResultTargetOutcome>(
                    requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.OUTCOME], "결과 outcome이 없습니다."),
                )
            bidNoticeId to
                AdminBidNoticeBidResultFacts(
                    state =
                        AdminBidNoticeCurrentFeatureState(
                            hasCurrentFailure = outcome == BidNoticeResultTargetOutcome.EXTERNAL_FAILED,
                            lastSourceJobStatus = jobByTarget[targetId],
                        ),
                    updatedAt = requiredAdminFact(it[BID_NOTICE_RESULT_COLLECTION_TARGETS.UPDATED_AT], "결과 수정시각이 없습니다."),
                )
        }
    }

    private fun findLastJobStatuses(targetIds: Set<Long>): Map<Long, NaraSourcePayloadJobStatus> {
        if (targetIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
            ).distinctOn(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID)
            .from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.`in`(targetIds))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID.asc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT.desc(),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.desc(),
            ).fetchMap(
                { requiredAdminFact(it[BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_TARGET_ID], "결과 target ID가 없습니다.") },
                {
                    adminFactEnum<NaraSourcePayloadJobStatus>(
                        requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "결과 Job 상태가 없습니다."),
                    )
                },
            )
    }
}

internal data class AdminBidNoticeBidResultFacts(
    val state: AdminBidNoticeCurrentFeatureState,
    val updatedAt: OffsetDateTime,
)
