package kr.co.mate.mate_api.domain.bidanalysis

import java.math.BigDecimal

/** 나라장터 참여업체 중 가격으로 순위를 겨룬 업체를 가려낸다. */
object BidPriceCompetitorPolicy {
    /** 가격만으로 정해진 판정. 이 밖의 판정(서류 미제출, 적격심사 탈락 등)을 받은 업체는 1순위 후보가 아니었다. */
    private val priceOnlyRemarks = setOf("정상", "낙찰하한선 미달", "예가초과", "순공사원가98%미만")

    /**
     * 1순위 조합을 셀 때 이 업체를 경쟁자로 넣을지 정한다.
     *
     * @param bidAmount 투찰금액(원)
     * @param resultRemark 나라장터가 붙인 판정. 판정 없이 금액만 있는 업체는 정상으로 본다.
     * @return 금액이 있고 가격 말고 다른 이유로 빠지지 않았으면 true
     */
    fun isCompetitor(
        bidAmount: BigDecimal?,
        resultRemark: String?,
    ): Boolean = bidAmount != null && bidAmount.signum() > 0 && (resultRemark.isNullOrBlank() || resultRemark.trim() in priceOnlyRemarks)
}
