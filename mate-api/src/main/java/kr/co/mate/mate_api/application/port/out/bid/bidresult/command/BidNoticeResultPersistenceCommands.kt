package kr.co.mate.mate_api.application.port.out.bid.bidresult.command

import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

data class BidNoticeResultPageEvidenceCommand(
    val sourcePayloadId: Long,
    val targetId: Long?,
    val sourceOperation: BidNoticeResultSourceOperation,
    val pageNo: Int,
    val observation: BidNoticeResultObservationCommand,
    val failures: List<BidNoticeResultFailureCommand>,
    val participantRows: List<BidNoticeResultParticipantStageCommand>,
    val reserveRows: List<BidNoticeResultReserveStageCommand>,
    val normalizedAt: OffsetDateTime,
)

data class BidNoticeResultObservationCommand(
    val envelopeStatus: NaraBidResultEnvelopeStatus,
    val reportedNumOfRows: Int,
    val reportedTotalCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
)

/** item 실패를 저장하며 exact 귀속을 증명할 수 없을 때 분류·회차 identity는 nullable로 유지한다. */
data class BidNoticeResultFailureCommand(
    val itemIndex: Int,
    val targetId: Long?,
    val bidNoticeId: Long?,
    val bidResultId: Long?,
    val bidClassificationNo: String?,
    val rebidNo: String?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)

data class BidNoticeResultParticipantStageCommand(
    val targetId: Long,
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val sourcePageNo: Int,
    val sourceItemIndex: Int,
    val sourceVersionAt: OffsetDateTime,
    val resultKey: BidNoticeResultExecutionKey,
    val openingRank: String?,
    val participantBusinessNo: String,
    val participantName: String?,
    val participantCeoName: String?,
    val bidAmount: BigDecimal?,
    val bidRate: BigDecimal?,
    val bidAt: OffsetDateTime?,
    val resultRemark: String?,
    val drawNumber1: Int?,
    val drawNumber2: Int?,
    val bidPriceEvaluationValue: BigDecimal?,
    val technicalNatureEvaluationValue: BigDecimal?,
    val technicalEvaluationValue: BigDecimal?,
    val totalEvaluationAmountValue: BigDecimal?,
)

data class BidNoticeResultReserveStageCommand(
    val targetId: Long,
    val sourcePayloadId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val sourcePageNo: Int,
    val sourceItemIndex: Int,
    val sourceVersionAt: OffsetDateTime,
    val resultKey: BidNoticeResultExecutionKey,
    val sequenceNo: Int?,
    val candidatePrice: BigDecimal?,
    val selected: Boolean,
    val drawCount: Int?,
    val writtenAt: OffsetDateTime?,
    val plannedPrice: BigDecimal?,
    val baseAmount: BigDecimal?,
    val declaredReservePriceCount: Int?,
    val winnerSelectionBasis: String?,
    val reservePriceOpenedAt: OffsetDateTime?,
    val baseAmountUpperCount: Int?,
    val plannedPricePureConstructionCost: BigDecimal?,
)

sealed interface BidNoticeResultScalarProjectionCommand {
    val sourcePayloadId: Long
    val targetId: Long?
    val sourceOperation: BidNoticeResultSourceOperation
    val sourceVersionAt: OffsetDateTime
    val observedAt: OffsetDateTime
    val contentFingerprint: String
    val resultKey: BidNoticeResultExecutionKey

    data class OpeningSummary(
        val sourceItemIndex: Int,
        override val sourcePayloadId: Long,
        override val targetId: Long?,
        override val sourceOperation: BidNoticeResultSourceOperation,
        override val sourceVersionAt: OffsetDateTime,
        override val observedAt: OffsetDateTime,
        override val contentFingerprint: String,
        override val resultKey: BidNoticeResultExecutionKey,
        val openedAt: OffsetDateTime,
        val participantCount: Int?,
        val progress: NaraBidResultOpeningProgress,
        val resultNoticeContents: String?,
    ) : BidNoticeResultScalarProjectionCommand

    data class FinalAward(
        override val sourcePayloadId: Long,
        override val targetId: Long?,
        override val sourceOperation: BidNoticeResultSourceOperation,
        override val sourceVersionAt: OffsetDateTime,
        override val observedAt: OffsetDateTime,
        override val contentFingerprint: String,
        override val resultKey: BidNoticeResultExecutionKey,
        val participantCount: Int?,
        val winnerName: String,
        val winnerBusinessNo: String,
        val winnerCeoName: String?,
        val winnerAddress: String?,
        val winnerPhone: String?,
        val successfulBidAmount: BigDecimal?,
        val successfulBidRate: BigDecimal?,
        val openedAt: OffsetDateTime?,
        val successfulBidDate: LocalDate?,
        val successfulBidOfficer: String?,
    ) : BidNoticeResultScalarProjectionCommand

    data class Failing(
        override val sourcePayloadId: Long,
        override val targetId: Long?,
        override val sourceOperation: BidNoticeResultSourceOperation,
        override val sourceVersionAt: OffsetDateTime,
        override val observedAt: OffsetDateTime,
        override val contentFingerprint: String,
        override val resultKey: BidNoticeResultExecutionKey,
        val reason: String?,
    ) : BidNoticeResultScalarProjectionCommand

    data class Rebid(
        override val sourcePayloadId: Long,
        override val targetId: Long,
        override val sourceOperation: BidNoticeResultSourceOperation,
        override val sourceVersionAt: OffsetDateTime,
        override val observedAt: OffsetDateTime,
        override val contentFingerprint: String,
        override val resultKey: BidNoticeResultExecutionKey,
        val previousBidResultId: Long,
        val bidCloseAt: OffsetDateTime,
        val openAt: OffsetDateTime,
        val reason: String?,
    ) : BidNoticeResultScalarProjectionCommand
}

data class BidNoticeResultScalarNoRowsCommand(
    val sourcePayloadId: Long,
    val targetId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val sourceVersionAt: OffsetDateTime,
    val observedAt: OffsetDateTime,
    val contentFingerprint: String,
    val bidResultIds: List<Long>,
)

data class BidNoticeResultWholeSetFinalizeCommand(
    val targetId: Long,
    val sourceOperation: BidNoticeResultSourceOperation,
    val finalizedAt: OffsetDateTime,
)

data class BidNoticeResultTerminalFailureCommand(
    val processingJobId: Long,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
)
