package kr.co.mate.mate_api.application.port.out.bid.sourcepayload

import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadInsertResult

interface SourcePayloadIngestionPort {
    fun insertIfAbsent(command: SourcePayloadInsertCommand): SourcePayloadInsertResult

    fun findByProcessingJobId(processingJobId: Long): SourcePayloadInsertResult?
}
