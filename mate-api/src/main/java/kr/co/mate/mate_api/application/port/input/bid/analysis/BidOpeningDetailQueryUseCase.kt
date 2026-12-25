package kr.co.mate.mate_api.application.port.input.bid.analysis

import java.math.BigDecimal

/**
 * 끝난 개찰 하나를 업체별, 구간별로 들여다보고, 금액이나 추첨 번호가 달랐다면 어땠을지 계산한다.
 *
 * 모든 조회는 계산할 수 있는 회차에만 답한다. ID가 양수가 아니면 입력 오류, 공개된 공고의 회차가 아니거나 계산할 수 없는
 * 회차면 조회 대상 없음([kr.co.mate.mate_api.global.exception.MateException])으로 끝난다.
 */
interface BidOpeningDetailQueryUseCase {
    /**
     * 가격으로 겨룬 업체를 요청한 순서로 한 쪽씩 돌려준다.
     *
     * @param query 회차, 정렬, 쪽
     * @return 업체 한 쪽. 마지막 쪽을 넘으면 비어 있다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 쪽 번호나 크기가 범위를 벗어난 경우
     */
    fun getCompanies(query: BidOpeningCompanyPageQuery): BidOpeningPageResult<BidOpeningCompanyResult>

    /**
     * 사정률 0.1%p 구간 하나에 든 예정가격 후보와 업체를 낮은 금액부터 한 쪽씩 돌려준다.
     *
     * 예정가격 후보는 그 가격의 탈락선 자리에 놓는다. 그 가격이 뽑혔을 때의 1순위는 줄 순서가 아니라 후보에 담긴 1순위 금액과 업체로
     * 판단한다. 1순위 업체가 다음 구간에 있어 이 목록에 없을 수 있기 때문이다.
     *
     * @param query 회차, 구간의 시작 비율, 쪽
     * @return 구간 한 쪽. 후보도 업체도 없는 구간은 비어 있다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 구간이나 쪽이 범위를 벗어난 경우
     */
    fun getLadder(query: BidOpeningLadderPageQuery): BidOpeningPageResult<BidOpeningLadderRowResult>

    /**
     * 다른 업체의 금액은 그대로 두고 한 업체가 이 금액을 냈다면 어땠을지 계산한다.
     *
     * @param query 회차, 바꿔 볼 금액, 이미 참여한 업체라면 실제로 낸 금액
     * @return 실제 예정가격에서의 자리와 1순위 확률
     * @throws kr.co.mate.mate_api.global.exception.MateException 금액이 없거나 범위를 벗어났거나, 실제로 낸 금액이 참여 금액이 아닌 경우
     */
    fun getAmountOutcome(query: BidAmountOutcomeQuery): BidAmountOutcomeResult

    /**
     * 예비가격 번호 네 개가 뽑혔다면 예정가격과 1순위가 어땠을지 계산한다.
     *
     * @param query 회차와 번호 네 개
     * @return 그 번호의 예정가격, 탈락선, 1순위
     * @throws kr.co.mate.mate_api.global.exception.MateException 1부터 15까지의 서로 다른 번호 네 개가 아닌 경우
     */
    fun getDrawOutcome(query: BidDrawOutcomeQuery): BidPlannedPriceResult
}

enum class BidOpeningCompanySort {
    /** 개찰 순위 순서. 탈락한 업체는 탈락선에 가까운 순서로 뒤에 온다. */
    RANK,

    /** 1순위 확률이 높은 순서 */
    PROBABILITY,
}

data class BidOpeningCompanyPageQuery(
    val opening: BidOpeningQuery,
    val sort: BidOpeningCompanySort,
    /** 0부터 센다. */
    val page: Int,
    val size: Int,
)

data class BidOpeningLadderPageQuery(
    val opening: BidOpeningQuery,
    /** 구간의 시작 비율(%). 0.1 단위다. */
    val fromRate: BigDecimal?,
    /** 0부터 센다. */
    val page: Int,
    val size: Int,
)

data class BidAmountOutcomeQuery(
    val opening: BidOpeningQuery,
    val amount: BigDecimal?,
    /** 이미 참여한 업체가 실제로 낸 금액. 있으면 이 금액을 낸 업체 한 곳을 빼고 계산해 자기 자신과 겨루지 않게 한다. */
    val replacedAmount: BigDecimal?,
)

data class BidDrawOutcomeQuery(
    val opening: BidOpeningQuery,
    val numbers: List<Int>?,
)

/** 개찰 하나에서 자른 한 쪽이다. */
data class BidOpeningPageResult<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Int,
) {
    val totalPages: Int = if (totalElements == 0) 0 else (totalElements - 1) / size + 1
    val hasNext: Boolean = page < totalPages - 1

    /** 쪽 정보는 그대로 두고 항목만 바꾼다. */
    fun <R> map(transform: (T) -> R): BidOpeningPageResult<R> = BidOpeningPageResult(items.map(transform), page, size, totalElements)
}

/** 구간을 낮은 금액부터 펼친 한 줄이다. */
sealed interface BidOpeningLadderRowResult {
    data class PlannedPrice(
        val plannedPrice: BidPlannedPriceResult,
    ) : BidOpeningLadderRowResult

    data class Company(
        val company: BidOpeningCompanyResult,
    ) : BidOpeningLadderRowResult
}

/** 추첨으로 나올 수 있는 예정가격 하나와, 그 가격이 뽑혔을 때의 개찰 결과다. */
data class BidPlannedPriceResult(
    val price: BigDecimal,
    /** 기초금액 대비 비율(%) */
    val rate: BigDecimal,
    /** 1,365개 조합 중 이 가격이 나오는 조합 수 */
    val combinationCount: Int,
    /** 실제로 뽑힌 예정가격인지 */
    val isActual: Boolean,
    /** 이 가격일 때의 탈락선 */
    val minimumAmount: BigDecimal,
    /** 이 가격일 때의 1순위 금액. 탈락선과 예정가격 사이에 아무도 없으면 null이다. */
    val firstPlaceAmount: BigDecimal?,
    /** 1순위 금액을 낸 업체 수. 2 이상이면 나라장터가 추첨으로 한 곳을 고르고, 1순위가 없으면 0이다. */
    val firstPlaceCompanyCount: Int,
    /** 1순위 금액을 낸 업체가 한 곳일 때 그 이름. 여러 곳이면 누가 1순위인지 정해지지 않아 null이다. */
    val firstPlaceCompanyName: String?,
)

/** 한 업체가 어떤 금액을 냈을 때의 결과다. */
data class BidAmountOutcomeResult(
    val bidAmount: BigDecimal,
    /** 탈락선이 투찰금액과 같아지는 예정가격의 기초금액 대비 비율(%) */
    val bidRate: BigDecimal,
    /** 실제 예정가격에서의 자리 */
    val position: BidAmountPosition,
    /** 실제 예정가격에서 몇 번째로 낮은 유효 금액인지. 탈락하면 null이다. */
    val expectedRank: Int?,
    /** 하한선 미달 업체 중 탈락선에 몇 번째로 가까운지. 하한선 미달이 아니면 null이다. */
    val belowMinimumOrder: Int?,
    val combinationCount: Int,
    /** 이 업체를 포함해 같은 금액을 낸 업체 수 */
    val sameAmountCompanyCount: Int,
    val firstPlaceProbability: BigDecimal,
    val averageMultiple: BigDecimal,
)
