package kr.co.mate.mate_api.application.port.out.bid.analysis

import java.math.BigDecimal

/** 개찰 분석에 필요한 공고 조건, 예비가격, 참여업체를 한 회차만큼 읽는다. */
fun interface BidOpeningSourcePort {
    /**
     * 저장된 값을 고치거나 추정하지 않고 돌려준다. A값과 순공사원가는 공사에만 적용하므로 다른 업무에 저장된 값은 무시한다.
     *
     * @param bidNoticeId 회차를 소유한 공고 ID
     * @param bidResultId 분석할 개찰 결과 회차 ID
     * @return 회차의 저장값. 공고나 회차가 없거나 지워졌거나, 그 공고의 회차가 아니면 null
     */
    fun find(
        bidNoticeId: Long,
        bidResultId: Long,
    ): BidOpeningSourceReadModel?
}

/** 나라장터에서 모은 개찰 회차 하나의 값이다. 아직 받지 못했거나 나라장터가 주지 않은 값은 null이다. */
data class BidOpeningSourceReadModel(
    val lowerLimitRate: BigDecimal?,
    val baseAmount: BigDecimal?,
    val plannedPrice: BigDecimal?,
    /** 하한율을 곱하지 않는 공사 보험료 등의 합계. A값이 없는 공고는 0, 있는지 아직 확인하지 못한 공고는 null이다. */
    val aValue: BigDecimal?,
    /** 기초금액에 든 순공사원가. 공사가 아니면 null이다. */
    val baseConstructionCost: BigDecimal?,
    /** 개찰 뒤 공개된, 예정가격에 든 순공사원가. 공사가 아니면 null이다. */
    val plannedConstructionCost: BigDecimal?,
    /** 번호 순서대로 놓은 예비가격 */
    val reservePrices: List<ReservePrice>,
    val participants: List<Participant>,
) {
    data class ReservePrice(
        /** 1부터 15까지의 번호 */
        val number: Int,
        val price: BigDecimal,
        /** 예정가격을 정한 네 개에 들었는지 */
        val isDrawn: Boolean,
        /** 참여업체들이 이 번호를 고른 횟수. 공개되지 않으면 null이다. */
        val drawCount: Int?,
    )

    data class Participant(
        /** 나라장터 개찰 순위. 탈락했거나 순위가 없는 업체는 null이다. */
        val openingRank: Int?,
        val companyName: String?,
        val ceoName: String?,
        val bidAmount: BigDecimal?,
        /** 나라장터가 붙인 판정. 예: 정상, 낙찰하한선 미달, 서류미제출 */
        val resultRemark: String?,
        /** 하이픈을 뺀 사업자번호. 로그인한 계정의 회사를 찾는 데만 쓰고 응답에는 넣지 않는다. */
        val businessNumber: String? = null,
        /** 업체의 투찰 성적을 찾는 ID. 사업자번호가 없거나 아직 개찰 분석을 저장하지 않은 업체는 null이다. */
        val bidderId: Int? = null,
    )
}
