package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** active 공식 값 payload와 complete snapshot payload에서 실제 마지막 성공을 계산한다. */
@Component
internal class BidNoticeBaseAmountSectionSuccessFactsReader(
    private val dsl: DSLContext,
) {
    /** payload fetchedAt은 instant로 비교하고 모든 내부 payload ID는 persistence facts 안에만 유지한다. */
    fun read(
        state: BidNoticeBaseAmountCollectionState,
        activeValueSourcePayloadIds: Set<Long>,
    ): BidNoticeBaseAmountSuccessFacts {
        val completePayloadId = state.lastCompleteSourcePayloadId
        val payloadIds = activeValueSourcePayloadIds + listOfNotNull(completePayloadId)
        if (payloadIds.isEmpty()) return BidNoticeBaseAmountSuccessFacts(emptySet(), null, null)
        val rows =
            dsl
                .select(
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID,
                    BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT,
                ).from(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS)
                .where(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID.`in`(payloadIds))
                .and(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.DELETED_AT.isNull)
                .fetch()
        val byId =
            rows.associate { row ->
                val id = required(row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.ID], "기초금액 성공 payload ID가 없습니다.")
                id to
                    SuccessfulPayload(
                        collectionRunId =
                            required(
                                row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.COLLECTION_RUN_ID],
                                "기초금액 성공 payload run ID가 없습니다.",
                            ),
                        fetchedAt =
                            required(
                                row[BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOADS.FETCHED_AT],
                                "기초금액 성공 payload 조회시각이 없습니다.",
                            ),
                    )
            }
        if (byId.keys != payloadIds) consistencyError("active 기초금액 또는 complete snapshot의 source payload가 없습니다.")
        completePayloadId?.let { id ->
            val complete = required(byId[id], "complete snapshot source payload가 없습니다.")
            if (!complete.fetchedAt.toInstant().equals(state.lastCompleteSnapshotAt?.toInstant())) {
                consistencyError("complete snapshot 시각과 source payload 조회시각이 일치하지 않습니다.")
            }
        }
        val latest = byId.values.maxByOrNull { it.fetchedAt.toInstant() }
        return BidNoticeBaseAmountSuccessFacts(
            payloadIds = payloadIds,
            lastSuccessfulAt = latest?.fetchedAt,
            latestRunId = byId.values.maxOfOrNull(SuccessfulPayload::collectionRunId),
        )
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: consistencyError(message)

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class SuccessfulPayload(
        val collectionRunId: Long,
        val fetchedAt: OffsetDateTime,
    )
}

internal data class BidNoticeBaseAmountSuccessFacts(
    val payloadIds: Set<Long>,
    val lastSuccessfulAt: OffsetDateTime?,
    val latestRunId: Long?,
)
