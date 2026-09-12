package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePreparationPort
import org.springframework.stereotype.Service

/** 큰 원문 해석을 먼저 끝내고 짧은 원문·Job·증거 저장 transaction으로 넘긴다. */
@Service
class BidNoticeListSourcePayloadIngestionService(
    private val finalizer: BidNoticeListSourcePayloadIngestionFinalizer,
    private val preparationPort: NaraCollectionCoveragePreparationPort,
    private val coveragePort: NaraCollectionCoveragePort,
) : BidNoticeListSourcePayloadIngestionUseCase {
    override fun ingest(command: BidNoticeListSourcePayloadIngestCommand): BidNoticeListSourcePayloadIngestResult {
        // 원문 파싱은 쓰기 잠금을 잡기 전에 수행하며, 실패 metadata도 저장 단계가 판단한다.
        val strict = command.collectionRunId?.let(coveragePort::findPlan) != null
        val metadata = if (strict) preparationPort.prepare(command) else null
        return finalizer.ingestPrepared(command, metadata)
    }
}
