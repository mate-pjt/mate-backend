package kr.co.mate.mate_api.application.port.input.bid.analysis

import java.math.BigDecimal

/** 공고 목록과 알림에 덧붙일 AI 투찰가와 개찰 결과를 조회한다. */
fun interface BidNoticeAnalysisQueryUseCase {
    /**
     * 화면에 보이는 공고들을 한 번에 조회한다.
     *
     * @param accountId 로그인한 계정 ID
     * @param bidNoticeIds 공고 ID. 1개부터 100개까지
     * @return 요청한 순서의 공고. 같은 ID는 한 번만 담고, 없거나 공개되지 않은 공고는 값이 모두 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException ID가 없거나 너무 많거나 양수가 아니면 입력 오류
     */
    fun getAnalyses(
        accountId: Long,
        bidNoticeIds: List<Long>,
    ): List<BidNoticeAnalysisResult>
}

/** 재입찰을 했거나 입찰분류가 여럿이라 개찰이 여러 번이면, 소속 회사가 참여한 개찰 중 가장 최근 것의 결과다. 참여하지 않았으면 가장 최근 개찰이다. */
data class BidNoticeAnalysisResult(
    val bidNoticeId: Long,
    /** 보여 줄 AI 투찰가가 없으면 null이다. */
    val forecast: Forecast?,
    /** 소속 회사가 놓인 자리. 참여하지 않았으면 null이다. */
    val myCompanyResult: Standing?,
) {
    data class Forecast(
        val bidAmount: BigDecimal,
        /** 개찰에 넣어 본 결과. 개찰 전이거나 아직 넣어 보지 않았으면 null이다. */
        val result: Standing?,
    )

    /** 실제 추첨에서 금액이 놓인 자리다. */
    data class Standing(
        val position: BidAmountPosition,
        val openingRank: Int?,
        /** 하한선 미달 업체 중 탈락선에 몇 번째로 가까운지. 하한선 미달이 아니면 null이다. */
        val belowMinimumOrder: Int?,
        /** 이 금액을 포함해 같은 금액을 낸 업체 수. AI 투찰가가 2 이상이면 순위를 함께 받고, 누가 앞설지는 추첨으로 정한다. */
        val sameAmountCompanyCount: Int,
    )
}
