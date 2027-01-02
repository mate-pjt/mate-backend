package kr.co.mate.mate_api.application.port.input.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.global.exception.MateException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 사용자에게 공개된 공고에서 선택한 분류 범위의 개찰 결과 이력과 수집 상태를 조회한다. */
fun interface BidNoticeResultPublicQueryUseCase {
    /**
     * 공고가 사용자에게 공개됐는지와 선택한 분류번호가 해당 공고에 속하는지 확인한 뒤 개찰결과를 반환한다.
     *
     * @param query 결과를 조회할 공고 ID와, 물품·용역 공고에서 선택한 분류번호가 있다면 그 값
     * @return 요청 분류 범위의 결과 이력과 분류별 수집 상태
     * @throws MateException 공고가 없거나 삭제·미공개 상태이거나 선택 분류가 없는 경우
     */
    fun get(query: BidNoticeResultPublicQuery): BidNoticeResultSectionResult
}

/** 개찰 결과를 조회할 공고와, 물품·용역 공고에서 선택한 분류번호를 담는다. */
data class BidNoticeResultPublicQuery(
    val bidNoticeId: Long,
    val bidClsfcNo: String? = null,
)

/** 공고 전체의 개찰 상태와 요청 범위에 속한 분류별 상태 및 회차 결과를 함께 전달한다. */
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
        /** 값이 null이면 나라장터가 참여업체 수를 주지 않은 것이며, 현재 저장된 참여업체 건수와는 별개다. */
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
        /** 개찰 1순위와 최종 낙찰자의 사업자번호 일치 여부다. 낙찰 전이거나 비교할 수 없으면 null이다. */
        val isWinner: Boolean?,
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
        /** 같은 분류에서 함께 낙찰된 나머지 업체다. 한 곳뿐이면 비어 있다. */
        val otherWinners: List<Winner> = emptyList(),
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

/** 사용자에게 공개된 공고의 특정 개찰 회차에 참여한 업체를 페이지로 조회한다. */
fun interface BidNoticeResultParticipantQueryUseCase {
    /**
     * 사용자에게 공개된 공고에서 요청한 개찰결과 회차의 참여업체를 반환한다.
     *
     * @param query 공개 공고·결과 회차 ID와 0부터 시작하는 페이지 조건
     * @return 해당 결과 회차의 참여업체와 전체 수 및 다음 페이지 여부
     * @throws MateException 공고가 없거나 삭제·미공개 상태이거나 결과 회차가 없는 경우
     */
    fun get(query: BidNoticeResultParticipantQuery): BidNoticeResultParticipantPageResult
}

/** 참여업체를 조회할 공고·개찰 회차 식별자와 페이지 번호·크기를 담는다. */
data class BidNoticeResultParticipantQuery(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val page: Int,
    val size: Int,
)

/** 확인된 개찰 회차 정보와 같은 조회 시점의 참여업체 목록·전체 건수를 전달한다. */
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
