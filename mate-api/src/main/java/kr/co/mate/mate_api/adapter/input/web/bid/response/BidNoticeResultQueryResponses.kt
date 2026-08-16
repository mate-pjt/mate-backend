package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantPageResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

data class BidNoticeResultSectionResponse(
    val bidNoticeId: Long,
    val sectionCollectionState: BidNoticeSectionCollectionState,
    val completeness: BidNoticeResultSectionCompleteness,
    val noticeLevelState: NoticeLevelState?,
    val results: List<ResultSummary>,
) {
    data class NoticeLevelState(
        val resultStatus: String,
        val plannedOpenAt: OffsetDateTime?,
        val recheck: Recheck?,
    )

    data class ResultSummary(
        val bidResultId: Long,
        val bidClsfcNo: String,
        val rbidNo: String,
        val resultStatus: String,
        val plannedOpenAt: OffsetDateTime?,
        val actualOpenAt: OffsetDateTime?,
        /** 결과 summary가 존재할 때 null은 나라장터 원천 미제공을 뜻한다. */
        val participantCount: Int?,
        val openingResultMessage: String?,
        val openingFirstPlace: Participant?,
        val winner: Winner?,
        val failing: Failing?,
        val rebid: Rebid?,
        val recheck: Recheck?,
    )

    data class Participant(
        val rank: String?,
        val companyName: String?,
        val ceoName: String?,
        val bidAt: OffsetDateTime?,
        val bidRate: BigDecimal?,
        val bidAmount: BigDecimal?,
        val resultRemark: String?,
    )

    data class Winner(
        val companyName: String,
        val businessNo: String,
        val ceoName: String?,
        val address: String?,
        val phone: String?,
        val successfulBidAmount: BigDecimal?,
        val successfulBidRate: BigDecimal?,
        val successfulBidDate: LocalDate?,
    )

    data class Failing(
        val reason: String?,
    )

    data class Rebid(
        val previousBidResultId: Long,
        val previousRbidNo: String,
        val reason: String?,
        val bidDeadlineAt: OffsetDateTime,
        val openAt: OffsetDateTime,
    )

    data class Recheck(
        val phase: String,
        val status: String,
        val nextCheckAt: OffsetDateTime?,
    )
}

data class BidNoticeResultParticipantPageResponse(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val bidClsfcNo: String,
    val rbidNo: String,
    val participants: List<Participant>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
    val hasNext: Boolean,
) {
    data class Participant(
        val rank: String?,
        val companyName: String?,
        val ceoName: String?,
        val bidAt: OffsetDateTime?,
        val bidRate: BigDecimal?,
        val bidAmount: BigDecimal?,
        val resultRemark: String?,
    )
}

fun BidNoticeResultSectionResult.toResponse() =
    BidNoticeResultSectionResponse(
        bidNoticeId = bidNoticeId,
        sectionCollectionState = sectionCollectionState,
        completeness = completeness,
        noticeLevelState =
            noticeLevelState?.let {
                BidNoticeResultSectionResponse.NoticeLevelState(
                    resultStatus = it.resultStatus.name,
                    plannedOpenAt = it.plannedOpenAt,
                    recheck = it.recheck?.toResponse(),
                )
            },
        results =
            results.map {
                BidNoticeResultSectionResponse.ResultSummary(
                    bidResultId = it.bidResultId,
                    bidClsfcNo = it.bidClassificationNo,
                    rbidNo = it.rebidNo,
                    resultStatus = it.resultStatus.name,
                    plannedOpenAt = it.plannedOpenAt,
                    actualOpenAt = it.actualOpenAt,
                    participantCount = it.participantCount,
                    openingResultMessage = it.openingResultMessage,
                    openingFirstPlace = it.openingFirstPlace?.toResponse(),
                    winner = it.winner?.toResponse(),
                    failing = it.failing?.let { failing -> BidNoticeResultSectionResponse.Failing(failing.reason) },
                    rebid = it.rebid?.toResponse(),
                    recheck = it.recheck?.toResponse(),
                )
            },
    )

fun BidNoticeResultParticipantPageResult.toResponse() =
    BidNoticeResultParticipantPageResponse(
        bidNoticeId = bidNoticeId,
        bidResultId = bidResultId,
        bidClsfcNo = bidClassificationNo,
        rbidNo = rebidNo,
        participants =
            participants.map {
                BidNoticeResultParticipantPageResponse.Participant(
                    rank = it.rank,
                    companyName = it.companyName,
                    ceoName = it.ceoName,
                    bidAt = it.bidAt,
                    bidRate = it.bidRate,
                    bidAmount = it.bidAmount,
                    resultRemark = it.resultRemark,
                )
            },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

private fun BidNoticeResultSectionResult.Participant.toResponse() =
    BidNoticeResultSectionResponse.Participant(rank, companyName, ceoName, bidAt, bidRate, bidAmount, resultRemark)

private fun BidNoticeResultSectionResult.Winner.toResponse() =
    BidNoticeResultSectionResponse.Winner(
        companyName,
        businessNo,
        ceoName,
        address,
        phone,
        successfulBidAmount,
        successfulBidRate,
        successfulBidDate,
    )

private fun BidNoticeResultSectionResult.Rebid.toResponse() =
    BidNoticeResultSectionResponse.Rebid(previousBidResultId, previousRebidNo, reason, bidDeadlineAt, openAt)

private fun BidNoticeResultSectionResult.Recheck.toResponse() = BidNoticeResultSectionResponse.Recheck(phase.name, status.name, nextCheckAt)
