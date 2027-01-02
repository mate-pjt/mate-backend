package kr.co.mate.mate_api.application.port.out.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Collections

interface BidNoticeResultPublicQueryPort {
    /** 삭제되지 않은 공고 결과를 모든 분류·회차에 걸쳐 검산하고 요청한 분류 범위의 결과를 조회한다. */
    fun findSection(condition: BidNoticeResultSectionCondition): BidNoticeResultSectionReadModel?

    /** 삭제되지 않은 공고가 요청한 개찰 결과 회차를 소유하는지 검증해 참여업체 page를 조회한다. */
    fun findParticipants(condition: BidNoticeResultParticipantPageCondition): BidNoticeResultParticipantPageReadModel?
}

/** 공통 catalog가 검증한 공개 결과 분류 selection을 persistence에 전달한다. */
class BidNoticeResultSectionCondition(
    val bidNoticeId: Long,
    val businessType: BidType,
    canonicalBidClassificationNos: List<String>,
    val scope: BidNoticeResultSectionScope,
    val selectedBidClassificationNo: String? = null,
) {
    val canonicalBidClassificationNos: List<String> =
        Collections.unmodifiableList(ArrayList(canonicalBidClassificationNos))

    override fun equals(other: Any?): Boolean =
        other is BidNoticeResultSectionCondition &&
            bidNoticeId == other.bidNoticeId &&
            businessType == other.businessType &&
            canonicalBidClassificationNos == other.canonicalBidClassificationNos &&
            scope == other.scope &&
            selectedBidClassificationNo == other.selectedBidClassificationNo

    override fun hashCode(): Int =
        listOf(bidNoticeId, businessType, canonicalBidClassificationNos, scope, selectedBidClassificationNo).hashCode()

    override fun toString(): String =
        "BidNoticeResultSectionCondition(bidNoticeId=$bidNoticeId, businessType=$businessType, " +
            "canonicalBidClassificationNos=$canonicalBidClassificationNos, scope=$scope, " +
            "selectedBidClassificationNo=$selectedBidClassificationNo)"
}

/** full canonical catalog와 분리해 section 응답에 포함할 분류 범위를 지정한다. */
enum class BidNoticeResultSectionScope {
    NOTICE,
    ALL_CLASSIFICATIONS,
    SELECTED_CLASSIFICATION,
}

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
    val allActiveResultIdentities: List<ResultIdentity> =
        results.map { ResultIdentity(it.bidResultId, it.bidClassificationNo, it.rebidNo) },
    val classificationFacts: List<ClassificationFacts> = emptyList(),
    /** selected 결과 존재 여부와 별개인 공고 전체 active 결과 존재 사실이다. */
    val hasAnyNoticeResults: Boolean = results.isNotEmpty(),
) {
    /** 전체 active 결과 검산과 응답 scope 필터에 사용하는 정확한 결과 ID·분류·회차 identity다. */
    data class ResultIdentity(
        val bidResultId: Long,
        val bidClassificationNo: String,
        val rebidNo: String,
    )

    /** notice aggregate를 복사하지 않고 한 요청 분류에 귀속된 성공·실패·저장 결과 근거를 전달한다. */
    data class ClassificationFacts(
        val bidClassificationNo: String,
        val hasSuccessfulEvidence: Boolean,
        val hasNoDataEvidence: Boolean,
        val hasFailureEvidence: Boolean,
        val hasResults: Boolean,
        val collectionFacts: BidNoticeSectionCollectionFacts,
    )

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
