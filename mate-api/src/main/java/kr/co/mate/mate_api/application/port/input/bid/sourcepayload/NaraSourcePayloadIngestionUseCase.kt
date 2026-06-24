package kr.co.mate.mate_api.application.port.input.bid.sourcepayload

interface NaraSourcePayloadIngestionUseCase {
    fun ingest(command: NaraSourcePayloadIngestCommand): NaraSourcePayloadIngestResult
}
