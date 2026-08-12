package kr.co.mate.mate_api.application.service.bid.bidresult.parser

import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

data class BidNoticeResultSourceKey(
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val bidClassificationNo: String,
    val rebidNo: String,
) {
    val sourceItemKey: String = "$bidNoticeNo:$bidNoticeOrder:$bidClassificationNo:$rebidNo"
}

sealed interface NaraBidResultNormalizedItem {
    val itemIndex: Int
    val key: BidNoticeResultSourceKey
    val sourceVersionAt: OffsetDateTime
    val rawItemJson: JsonNode
}

data class NaraBidResultOpeningSummaryItem(
    override val itemIndex: Int,
    override val key: BidNoticeResultSourceKey,
    override val sourceVersionAt: OffsetDateTime,
    val openedAt: OffsetDateTime,
    val participantCount: Int?,
    val openingCompanyInfo: String?,
    val progress: NaraBidResultOpeningProgress,
    val resultNoticeContents: String?,
    override val rawItemJson: JsonNode,
) : NaraBidResultNormalizedItem

enum class NaraBidResultOpeningProgress {
    OPENED,
    FAILED,
    REBID,
}

data class NaraBidResultParticipantItem(
    override val itemIndex: Int,
    override val key: BidNoticeResultSourceKey,
    override val sourceVersionAt: OffsetDateTime,
    val openingRank: String?,
    val businessNo: String,
    val participantName: String?,
    val ceoName: String?,
    val bidAmount: BigDecimal?,
    val bidRate: BigDecimal?,
    val remark: String?,
    val drawNumber1: Int?,
    val drawNumber2: Int?,
    val bidAt: OffsetDateTime?,
    val bidPriceEvaluationValue: BigDecimal?,
    val technicalNatureEvaluationValue: BigDecimal?,
    val technicalEvaluationValue: BigDecimal?,
    val totalEvaluationAmountValue: BigDecimal?,
    override val rawItemJson: JsonNode,
) : NaraBidResultNormalizedItem

data class NaraBidResultFinalAwardItem(
    override val itemIndex: Int,
    override val key: BidNoticeResultSourceKey,
    override val sourceVersionAt: OffsetDateTime,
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
    override val rawItemJson: JsonNode,
) : NaraBidResultNormalizedItem

data class NaraBidResultFailingItem(
    override val itemIndex: Int,
    override val key: BidNoticeResultSourceKey,
    override val sourceVersionAt: OffsetDateTime,
    val reason: String?,
    override val rawItemJson: JsonNode,
) : NaraBidResultNormalizedItem

data class NaraBidResultRebidItem(
    override val itemIndex: Int,
    override val key: BidNoticeResultSourceKey,
    override val sourceVersionAt: OffsetDateTime,
    val bidCloseAt: OffsetDateTime,
    val openAt: OffsetDateTime,
    val reason: String?,
    val jointSupplyAgreementCloseAt: OffsetDateTime?,
    override val rawItemJson: JsonNode,
) : NaraBidResultNormalizedItem

data class NaraBidResultReservePriceItem(
    override val itemIndex: Int,
    override val key: BidNoticeResultSourceKey,
    override val sourceVersionAt: OffsetDateTime,
    val plannedPrice: BigDecimal?,
    val baseAmount: BigDecimal?,
    val declaredReservePriceCount: Int?,
    val candidate: NaraBidResultReservePriceCandidate?,
    val selected: Boolean,
    val drawCount: Int?,
    val winnerSelectionBasis: String?,
    val openedAt: OffsetDateTime?,
    val baseAmountUpperCount: Int?,
    val writtenAt: OffsetDateTime?,
    val plannedPricePureConstructionCost: BigDecimal?,
    override val rawItemJson: JsonNode,
) : NaraBidResultNormalizedItem

data class NaraBidResultReservePriceCandidate(
    val sequenceNo: Int,
    val price: BigDecimal,
)
