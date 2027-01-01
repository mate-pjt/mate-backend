package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultParticipantPageResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionCompleteness
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSectionResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 공개 결과 API가 기존 section 상태와 분류별 상태·전체 active 회차를 직렬화하는 payload다. */
data class BidNoticeResultSectionResponse(
    val bidNoticeId: Long,
    val sectionCollectionState: BidNoticeSectionCollectionState,
    val completeness: BidNoticeResultSectionCompleteness,
    val noticeLevelState: NoticeLevelState?,
    val results: List<ResultSummary>,
    val classificationStates: List<ClassificationResultState>,
) {
    /** API가 요청한 한 입찰분류의 결과 완전성과 현재 수집 상태를 직렬화한다. */
    data class ClassificationResultState(
        val bidClsfcNo: String,
        val completeness: BidNoticeResultSectionCompleteness,
        val sectionCollectionState: BidNoticeSectionCollectionState,
    )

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
        /** 1순위 업체가 낙찰됐으면 true, 다른 업체가 낙찰됐으면 false, 미확정이거나 비교할 수 없으면 null이다. */
        val openingFirstPlaceIsWinner: Boolean?,
        val winner: Winner?,
        /** 같은 분류에서 함께 낙찰된 나머지 업체다. 개찰 1순위가 낙찰자면 [winner]에 오고, 한 곳뿐이면 비어 있다. */
        val otherWinners: List<Winner>,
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

/** 요청한 exact 결과 회차 identity와 같은 snapshot의 참여업체 page를 직렬화하는 payload다. */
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

/** application 결과의 분류번호 필드와 enum을 공개 결과 HTTP 계약으로 변환한다. */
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
                    openingFirstPlaceIsWinner = it.openingFirstPlace?.isWinner,
                    winner = it.winner?.toResponse(),
                    otherWinners =
                        it.winner
                            ?.otherWinners
                            .orEmpty()
                            .map { winner -> winner.toResponse() },
                    failing = it.failing?.let { failing -> BidNoticeResultSectionResponse.Failing(failing.reason) },
                    rebid = it.rebid?.toResponse(),
                    recheck = it.recheck?.toResponse(),
                )
            },
        classificationStates =
            classificationStates.map {
                BidNoticeResultSectionResponse.ClassificationResultState(
                    bidClsfcNo = it.bidClassificationNo,
                    completeness = it.completeness,
                    sectionCollectionState = it.sectionCollectionState,
                )
            },
    )

/** 검증된 exact 결과 identity와 pagination metadata를 참여업체 HTTP payload로 변환한다. */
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
