package kr.co.mate.mate_api.adapter.out.persistence.bid.admintrace

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

@Component
internal class ParticipationRegionSourceTraceQueryBranch(
    private val dsl: DSLContext,
) : AdminBidNoticeSourceTraceQueryBranch {
    override fun select(bidNoticeId: Long) =
        dsl
            .selectDistinct(
                DSL.inline(NaraCollectionRunOperation.PARTICIPATION_REGION.name).`as`(AdminBidNoticeTraceFields.OPERATION),
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.OPERATION.`as`(AdminBidNoticeTraceFields.SOURCE_ENDPOINT),
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.`as`(AdminBidNoticeTraceFields.SOURCE_PAYLOAD_ID),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.`as`(AdminBidNoticeTraceFields.PROCESSING_JOB_ID),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.`as`(AdminBidNoticeTraceFields.COLLECTION_RUN_ID),
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID.`as`(
                    AdminBidNoticeTraceFields.PAYLOAD_COLLECTION_RUN_ID,
                ),
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_OPERATION.`as`(
                    AdminBidNoticeTraceFields.PAYLOAD_OPERATION,
                ),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.`as`(AdminBidNoticeTraceFields.JOB_OPERATION),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.REQUEST_KEY.`as`(AdminBidNoticeTraceFields.REQUEST_KEY),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS.`as`(AdminBidNoticeTraceFields.JOB_STATUS),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PROCESSING_ATTEMPT_COUNT.`as`(AdminBidNoticeTraceFields.ATTEMPT_COUNT),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ITEM_COUNT.`as`(AdminBidNoticeTraceFields.ITEM_COUNT),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.SUCCEEDED_ITEM_COUNT.`as`(AdminBidNoticeTraceFields.SUCCEEDED_COUNT),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.FAILED_ITEM_COUNT.`as`(AdminBidNoticeTraceFields.FAILED_COUNT),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.EXCLUDED_ITEM_COUNT.`as`(AdminBidNoticeTraceFields.EXCLUDED_COUNT),
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.FETCHED_AT.`as`(AdminBidNoticeTraceFields.FETCHED_AT),
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.UPDATED_AT.`as`(AdminBidNoticeTraceFields.UPDATED_AT),
            ).from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .join(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
            .on(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.ID.eq(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.PROCESSING_JOB_ID))
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(bidNoticeId))
            .where(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
            .and(
                BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_NO
                    .eq(BID_NOTICES.BID_NTCE_NO)
                    .and(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD.eq(BID_NOTICES.BID_NTCE_ORD))
                    .or(
                        DSL.exists(
                            DSL
                                .selectOne()
                                .from(NARA_COLLECTION_RUN_NOTICES)
                                .where(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.eq(bidNoticeId))
                                .and(
                                    NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.eq(
                                        BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                                    ),
                                ).and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull),
                        ),
                    ),
            )
}
