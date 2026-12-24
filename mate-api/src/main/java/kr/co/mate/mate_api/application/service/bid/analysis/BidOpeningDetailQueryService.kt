package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidDrawOutcomeQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningLadderRowResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPlannedPriceResult
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

/** 요약과 같은 방법으로 회차를 읽고, 화면이 요청한 부분만 계산해 돌려준다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidOpeningDetailQueryService(
    private val reader: BidOpeningAnalysisReader,
) : BidOpeningDetailQueryUseCase {
    override fun getCompanies(query: BidOpeningCompanyPageQuery): BidOpeningPageResult<BidOpeningCompanyResult> {
        requirePage(query.page, query.size)
        return pageOf(readAnalysis(query.opening).companies(query.sort), query.page, query.size)
    }

    override fun getLadder(query: BidOpeningLadderPageQuery): BidOpeningPageResult<BidOpeningLadderRowResult> {
        requirePage(query.page, query.size)
        val fromRate = query.fromRate
        if (fromRate == null || fromRate.signum() < 0 || fromRate >= MAX_RATE || fromRate.stripTrailingZeros().scale() > 1) {
            invalidInput("fromRate는 0 이상 $MAX_RATE 미만이고 소수 첫째 자리까지여야 합니다.")
        }
        return pageOf(readAnalysis(query.opening).ladder(fromRate), query.page, query.size)
    }

    override fun getAmountOutcome(query: BidAmountOutcomeQuery): BidAmountOutcomeResult {
        val amount = query.amount
        if (amount == null || amount.signum() <= 0 || amount >= MAX_AMOUNT || amount.stripTrailingZeros().scale() > AMOUNT_SCALE) {
            invalidInput("amount는 0보다 크고 ${MAX_AMOUNT.toPlainString()} 미만이며 소수 둘째 자리까지여야 합니다.")
        }
        val analysis = readAnalysis(query.opening)
        val replacedAmount = query.replacedAmount
        if (replacedAmount != null && !analysis.hasCompetitorAt(replacedAmount)) invalidInput("replacedAmount를 낸 업체가 이 개찰에 없습니다.")
        return analysis.amountOutcome(amount, replacedAmount)
    }

    override fun getDrawOutcome(query: BidDrawOutcomeQuery): BidPlannedPriceResult {
        val numbers = query.numbers.orEmpty().toSet()
        if (query.numbers?.size != ReservePriceDraw.DRAWN_COUNT ||
            numbers.size != ReservePriceDraw.DRAWN_COUNT ||
            !(1..ReservePriceDraw.RESERVE_PRICE_COUNT).toList().containsAll(numbers)
        ) {
            invalidInput("numbers는 1부터 ${ReservePriceDraw.RESERVE_PRICE_COUNT}까지의 서로 다른 번호 ${ReservePriceDraw.DRAWN_COUNT}개여야 합니다.")
        }
        return readAnalysis(query.opening).drawOutcome(numbers)
    }

    private fun readAnalysis(query: BidOpeningQuery): BidOpeningAnalysis =
        when (val reading = reader.read(query)) {
            is BidOpeningReading.Available -> reading.analysis
            is BidOpeningReading.Unavailable ->
                throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "계산할 수 없는 개찰 결과입니다. id=${query.bidResultId}, status=${reading.status}",
                )
        }

    private fun requirePage(
        page: Int,
        size: Int,
    ) {
        if (page < 0 || size !in 1..MAX_PAGE_SIZE) invalidInput("page는 0 이상이고 size는 1부터 ${MAX_PAGE_SIZE}까지여야 합니다.")
    }

    private fun <T> pageOf(
        items: List<T>,
        page: Int,
        size: Int,
    ): BidOpeningPageResult<T> {
        val from = minOf(page.toLong() * size, items.size.toLong()).toInt()
        return BidOpeningPageResult(items.subList(from, minOf(from + size, items.size)), page, size, totalElements = items.size)
    }

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private companion object {
        const val MAX_PAGE_SIZE = 100
        const val AMOUNT_SCALE = 2
        private val MAX_RATE = BigDecimal(1_000)

        /** 1,000조 원. 저장할 수 있는 투찰금액보다 넉넉히 작다. */
        private val MAX_AMOUNT = BigDecimal("1000000000000000")
    }
}
