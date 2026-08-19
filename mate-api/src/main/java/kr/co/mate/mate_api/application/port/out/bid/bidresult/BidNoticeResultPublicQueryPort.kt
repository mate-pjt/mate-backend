package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

interface BidNoticeResultPublicQueryPort {
    /** 활성 공고의 업무유형과 optional 분류 selection에 맞는 최신 결과 section을 조회한다. */
    fun findSection(condition: BidNoticeResultSectionCondition): BidNoticeResultSectionReadModel?

    /** active 공고의 latest result 소유권을 검증해 참여업체 page를 조회한다. */
    fun findParticipants(condition: BidNoticeResultParticipantPageCondition): BidNoticeResultParticipantPageReadModel?
}

/** 공통 catalog가 검증한 공개 결과 분류 selection을 persistence에 전달한다. */
data class BidNoticeResultSectionCondition(
    val bidNoticeId: Long,
    val businessType: BidType,
    val bidClsfcNo: String?,
)

/** 참여업체 조회에 공고와 result 소유권·page 조건을 전달한다. */
data class BidNoticeResultParticipantPageCondition(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val offset: Int,
    val size: Int,
)

data class BidNoticeResultSectionReadModel(
    val bidNoticeId: Long,
    val noticePlannedOpenAt: OffsetDateTime?,
    val noticeRecheck: Recheck?,
    val results: List<ResultSummary>,
    val collectionFacts: BidNoticeSectionCollectionFacts,
    /** selected 결과 존재 여부와 별개인 공고 전체 active 결과 존재 사실이다. */
    val hasAnyNoticeResults: Boolean = results.isNotEmpty(),
) {
    data class ResultSummary(
        val bidResultId: Long,
        val bidClassificationNo: String,
        val rebidNo: String,
        val resultStatus: BidNoticeResultStatus,
        val plannedOpenAt: OffsetDateTime?,
        val actualOpenAt: OffsetDateTime?,
        val participantCount: Int?,
        val openingResultMessage: String?,
        val openingFirstPlace: Participant?,
        val winner: Winner?,
        val failingReason: String?,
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

data class BidNoticeResultParticipantPageReadModel(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val bidClassificationNo: String,
    val rebidNo: String,
    val participants: List<Participant>,
    val totalElements: Long,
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
