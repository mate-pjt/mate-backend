package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadClaimCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadClaimResult
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@Service
class SourcePayloadClaimService(
    private val sourcePayloadProcessingPort: SourcePayloadProcessingPort,
    private val properties: SourcePayloadProperties,
    private val clock: Clock,
) {
    /**
     * source payload 하나를 짧은 독립 트랜잭션에서 PROCESSING으로 선점한다.
     *
     * JSON parsing이나 공고 upsert를 이 트랜잭션에 넣지 않아 DB lock 보유 시간을 짧게 유지한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(sourcePayloadId: Long): SourcePayloadClaimResult? {
        val claimedAt = OffsetDateTime.now(clock)

        return sourcePayloadProcessingPort.claim(
            SourcePayloadClaimCommand(
                sourcePayloadId = sourcePayloadId,
                processingToken = UUID.randomUUID(),
                claimedAt = claimedAt,
                staleStartedBefore = claimedAt.minus(properties.processingTimeout),
            ),
        )
    }
}
