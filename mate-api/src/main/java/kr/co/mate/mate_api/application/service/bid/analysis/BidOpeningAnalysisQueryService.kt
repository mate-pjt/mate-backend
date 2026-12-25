package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningSummaryResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 저장된 개찰 결과를 읽어 요청할 때마다 계산한다.
 *
 * 결과를 따로 저장하지 않아 수집이 고쳐지면 다음 요청부터 바로 반영된다. 읽는 도중 수집이 회차를 바꿔 써도 예비가격과
 * 참여업체가 섞이지 않도록 한 시점의 자료만 본다.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidOpeningAnalysisQueryService(
    private val reader: BidOpeningAnalysisReader,
) : BidOpeningAnalysisQueryUseCase {
    override fun getSummary(query: BidOpeningQuery): BidOpeningSummaryResult =
        when (val reading = reader.read(query)) {
            is BidOpeningReading.Unavailable -> BidOpeningSummaryResult(reading.status, competition = null, draw = null)
            is BidOpeningReading.Available ->
                BidOpeningSummaryResult(
                    status = BidOpeningAnalysisStatus.AVAILABLE,
                    competition = reading.analysis.competition(),
                    draw = reading.analysis.reservePriceDraw(),
                )
        }
}
