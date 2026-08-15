package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReplacement
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** 트랜잭션 밖에서 준비한 공고 목록 원문 처리 결과다. */
sealed interface BidNoticeListSourcePayloadPreparedResult : NaraSourcePayloadJobPreparedResult {
    override val payloadType: NaraSourcePayloadType
    val sourcePayloadId: Long
    val itemCount: Int
    val processedAt: OffsetDateTime

    data class Page(
        override val sourcePayloadId: Long,
        override val itemCount: Int,
        override val processedAt: OffsetDateTime,
        val collectionRunId: Long?,
        val collectionOperation: NaraCollectionRunOperation?,
        val parseResult: NaraBidNoticeListParseResult,
        val upsertCommands: List<BidNoticeUpsertCommand>,
        val attachmentReplacements: List<BidNoticeAttachmentReplaceCommand> =
            upsertCommands.map { command -> BidNoticeAttachmentReplaceCommand(command.key, emptyList()) },
        val constructionCapabilityLimitReplacements: List<BidNoticeConstructionCapabilityLimitReplacement> =
            upsertCommands.map { command ->
                BidNoticeConstructionCapabilityLimitReplacement(command.key, sourceNoticeItemIndex = 0, limits = emptyList())
            },
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
    ) : BidNoticeListSourcePayloadPreparedResult

    data class BatchFailure(
        override val sourcePayloadId: Long,
        override val itemCount: Int,
        override val processedAt: OffsetDateTime,
        val errorMessage: String,
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
    ) : BidNoticeListSourcePayloadPreparedResult
}
