package kr.co.mate.mate_api.application.port.out.bid.analysis.command

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 회차 하나의 계산 결과를 저장할 때 넘기는 값이다. */
data class BidOpeningAnalysisSaveCommand(
    val opening: DueBidOpeningReadModel,
    val status: BidOpeningAnalysisStatus,
    /**
     * 가격으로 겨룬 업체. 계산한 회차면 낮은 투찰금액부터 놓는다. 금액이 같으면 하한선 미달은 탈락선에서 먼 업체, 나머지는 개찰
     * 순위가 앞선 업체가 먼저다.
     */
    val bidders: List<Bidder>,
    /** status가 AVAILABLE일 때만 있다. */
    val calculation: Calculation?,
    val analyzedAt: OffsetDateTime,
) {
    data class Bidder(
        /** 하이픈을 뺀 사업자번호 */
        val businessNumber: String?,
        val companyName: String?,
    )

    data class Calculation(
        /** 계산에 쓴 기초금액과 A값(원) */
        val baseAmount: BigDecimal,
        val aValue: BigDecimal,
        /** 예정가격이 기초금액의 몇 %인지 */
        val plannedPriceRate: BigDecimal,
        /** 예비가격을 만든 범위. ±2%면 2, ±3%면 3이고 알 수 없으면 null이다. */
        val reservePriceRange: Int?,
        /** 예정가격을 정한 번호 네 개. 모두 공개되지 않았으면 null이다. */
        val drawnNumbers: List<Int>?,
        /** [bidders]와 같은 순서로 놓은 업체별 결과 */
        val companies: List<BidOpeningCompanyResult>,
    )
}
