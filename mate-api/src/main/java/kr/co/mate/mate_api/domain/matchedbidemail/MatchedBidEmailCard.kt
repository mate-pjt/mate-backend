package kr.co.mate.mate_api.domain.matchedbidemail

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.Instant

/** 조회 당시 공고 표시 값과 실제로 조건을 통과한 분류들을 보존하는 이메일 카드다. 원문 URL은 보관하지 않는다. */
data class MatchedBidEmailCard(
    val bidNoticeId: Long,
    val noticeName: String,
    val bidType: BidType,
    val demandAgencyName: String?,
    val bidEndAt: Instant?,
    val estimatedPrice: Long?,
    val classifications: List<MatchedBidEmailClassification>,
) {
    init {
        require(bidNoticeId > 0 && noticeName.isNotBlank()) { "추천 공고 식별 값이 올바르지 않습니다." }
        require(classifications.isNotEmpty()) { "추천 카드는 적어도 한 표시 행이 필요합니다." }
        require(classifications.map { it.bidClsfcNo }.distinct().size == classifications.size) { "추천 분류가 중복되었습니다." }
    }

    /**
     * 진단 문자열에는 공고 ID와 분류 수만 남겨 저장된 본문이 로그에 섞이지 않게 한다.
     * @return 제목·기관명·금액·분류 내용을 제외한 식별 요약
     */
    override fun toString(): String = "MatchedBidEmailCard(bidNoticeId=$bidNoticeId, classificationCount=${classifications.size})"
}

/** 조건을 독립적으로 통과한 표시 행이다. 분류 미확인 또는 공사는 번호 null을 보존하며 가짜 번호를 만들지 않는다. */
data class MatchedBidEmailClassification(
    val bidClsfcNo: String?,
    val baseAmount: BigDecimal?,
)

/** 공고별 독립 조회 행을 카드로 묶는다. 같은 제목이라도 다른 공고 ID면 별도 카드다. */
object MatchedBidEmailCards {
    /**
     * 조건을 통과한 분류만 공고 ID별로 합치며 입력 공고 순서를 유지한다.
     * @param rows 각 공고의 표시 값과 통과한 한 개 이상의 분류가 담긴 조회 결과
     * @return 공고당 한 카드. 입력이 비었으면 빈 목록이며 빈 이메일을 만들 근거가 아니다.
     * @throws IllegalArgumentException 같은 공고·분류의 표시 값이 서로 충돌하면 준비를 중단한다.
     */
    fun group(rows: List<MatchedBidEmailCard>): List<MatchedBidEmailCard> =
        rows.groupBy { it.bidNoticeId }.values.map { notices ->
            val first = notices.first()
            require(notices.all { it.copy(classifications = first.classifications) == first }) { "공고 표시 값이 일치하지 않습니다." }
            val classifications = notices.flatMap { it.classifications }.distinct()
            first.copy(classifications = classifications)
        }
}
