package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeListSourcePayloadFailureResolutionStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOAD_FAILURES
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Query
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 공고 목록 원문의 항목별 실패 row만 저장하며 처리 상태는 변경하지 않는다. */
@Repository
class BidNoticeListSourcePayloadFailurePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeListSourcePayloadFailurePort {
    @Transactional
    override fun saveFailures(commands: List<BidNoticeListSourcePayloadFailureSaveCommand>) {
        if (commands.isEmpty()) return

        dsl.batch(commands.map { it.toUpsertQuery() }).execute()
    }

    private fun BidNoticeListSourcePayloadFailureSaveCommand.toUpsertQuery(): Query =
        dsl
            .insertInto(BID_NOTICE_SOURCE_PAYLOAD_FAILURES)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX, itemIndex)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, errorCode)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, errorField)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toString()))
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, BidNoticeListSourcePayloadFailureResolutionStatus.OPEN.name)
            .onConflict(
                BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID,
                BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX,
            ).doUpdate()
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, errorCode)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, errorField)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toString()))
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, BidNoticeListSourcePayloadFailureResolutionStatus.OPEN.name)
            .set(BID_NOTICE_SOURCE_PAYLOAD_FAILURES.RESOLVED_AT, null as OffsetDateTime?)
            .set(
                BID_NOTICE_SOURCE_PAYLOAD_FAILURES.UPDATED_AT,
                DSL.field("CURRENT_TIMESTAMP", BID_NOTICE_SOURCE_PAYLOAD_FAILURES.UPDATED_AT.dataType),
            )

    private companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
