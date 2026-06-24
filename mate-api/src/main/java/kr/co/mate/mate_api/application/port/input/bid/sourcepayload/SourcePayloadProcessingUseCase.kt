package kr.co.mate.mate_api.application.port.input.bid.sourcepayload

interface SourcePayloadProcessingUseCase {
    fun process(sourcePayloadId: Long): SourcePayloadProcessResult
}
