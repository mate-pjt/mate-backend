package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 신규 면허제한 원문의 요구조건을 공통 snapshot writer에 전달한다. */
@Repository
class BidNoticeLicenseLimitInclusionSnapshotPersistenceAdapter(
    private val dsl: DSLContext,
    private val writer: BidNoticeLicenseLimitInclusionSnapshotWriter,
) : BidNoticeLicenseLimitInclusionSnapshotPort {
    override fun synchronize(command: BidNoticeLicenseLimitDerivedDataSyncCommand): BidNoticeLicenseLimitInclusionSnapshotResult {
        val requirementIds =
            dsl
                .select(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID)
                .from(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
                .where(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID.eq(command.sourcePayloadId))
                .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc())
                .fetch(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID)
                .filterNotNull()
        return writer.synchronize(requirementIds, command.synchronizedAt)
    }
}
