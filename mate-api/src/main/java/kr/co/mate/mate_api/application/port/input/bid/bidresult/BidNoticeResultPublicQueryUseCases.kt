package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

fun interface BidNoticeResultPublicQueryUseCase {
    fun get(query: BidNoticeResultPublicQuery): BidNoticeResultSectionResult
}

data class BidNoticeResultPublicQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String? = null,
)

data class BidNoticeResultSectionResult(
    val bidNoticeId: Long,
    val noticeLevelState: NoticeLevelState?,
    val results: List<ResultSummary>,
    val sectionCollectionState: BidNoticeSectionCollectionState,
    val completeness: BidNoticeResultSectionCompleteness,
) {
    data class NoticeLevelState(
        val resultStatus: BidNoticeResultStatus,
        val plannedOpenAt: OffsetDateTime?,
        val recheck: Recheck?,
    )

    data class ResultSummary(
        val bidResultId: Long,
        val bidClassificationNo: String,
        val rebidNo: String,
        val resultStatus: BidNoticeResultStatus,
        val plannedOpenAt: OffsetDateTime?,
        val actualOpenAt: OffsetDateTime?,
        /** 결과 summary가 존재할 때 null은 나라장터 원천 미제공이며 현재 활성 participant row 수와 별도다. */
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
        val previousRebidNo: String,
        val reason: String?,
        val bidDeadlineAt: OffsetDateTime,
        val openAt: OffsetDateTime,
    )

    data class Recheck(
        val phase: BidNoticeResultRecheckPhase,
        val status: BidNoticeResultRecheckStatus,
        val nextCheckAt: OffsetDateTime?,
    )
}

enum class BidNoticeResultSectionCompleteness {
    NOT_EVALUATED,
    NOT_PUBLISHED,
    RESULTS_AVAILABLE,
}

fun interface BidNoticeResultParticipantQueryUseCase {
    fun get(query: BidNoticeResultParticipantQuery): BidNoticeResultParticipantPageResult
}

data class BidNoticeResultParticipantQuery(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val page: Int,
    val size: Int,
)

data class BidNoticeResultParticipantPageResult(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val bidClassificationNo: String,
    val rebidNo: String,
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
