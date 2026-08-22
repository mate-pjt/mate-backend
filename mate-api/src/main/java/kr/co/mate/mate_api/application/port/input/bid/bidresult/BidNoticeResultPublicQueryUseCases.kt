package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 선택한 공고 분류 범위의 전체 active 결과 이력과 분류별 수집 상태를 조회한다. */
fun interface BidNoticeResultPublicQueryUseCase {
    /** 공고와 optional 분류 query를 검증해 공개 결과 section을 반환한다. */
    fun get(query: BidNoticeResultPublicQuery): BidNoticeResultSectionResult
}

/** 공개 결과 section을 조회할 공고와 optional 입찰분류번호다. */
data class BidNoticeResultPublicQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String? = null,
)

/** 기존 top-level 결과 계약과 요청 범위의 분류별 상태·전체 회차 결과를 함께 전달한다. */
data class BidNoticeResultSectionResult(
    val bidNoticeId: Long,
    val noticeLevelState: NoticeLevelState?,
    val results: List<ResultSummary>,
    val sectionCollectionState: BidNoticeSectionCollectionState,
    val completeness: BidNoticeResultSectionCompleteness,
    val classificationStates: List<ClassificationResultState> = emptyList(),
) {
    /** 응답 범위의 한 분류에 귀속된 결과 완전성과 현재 수집 상태를 함께 전달한다. */
    data class ClassificationResultState(
        val bidClassificationNo: String,
        val completeness: BidNoticeResultSectionCompleteness,
        val sectionCollectionState: BidNoticeSectionCollectionState,
    )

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

/** 공고가 소유한 정확한 active 결과 회차의 참여업체 page를 조회한다. */
fun interface BidNoticeResultParticipantQueryUseCase {
    /** exact 공고·결과 identity와 pagination 조건으로 참여업체를 반환한다. */
    fun get(query: BidNoticeResultParticipantQuery): BidNoticeResultParticipantPageResult
}

/** 참여업체를 조회할 exact 공고·결과 identity와 page 조건이다. */
data class BidNoticeResultParticipantQuery(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val page: Int,
    val size: Int,
)

/** 검증된 결과 회차 identity와 동일 snapshot의 참여업체 count/page를 전달한다. */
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
