package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/**
 * worker가 처리할 Job의 종류별 정책을 선택하고 짧은 독립 트랜잭션에서 작업권을 선점한다.
 */
@Service
class NaraSourcePayloadJobClaimService(
    private val processingJobPort: NaraSourcePayloadProcessingJobPort,
    private val policyRegistry: NaraSourcePayloadJobPolicyRegistry,
    private val clock: Clock,
) {
    /**
     * Job 종류 조회와 조건부 UPDATE만 새 트랜잭션에서 실행한다.
     *
     * 원문 JSON 파싱과 지역 매칭은 이 메서드가 반환된 뒤 트랜잭션 밖에서 수행한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(jobId: Long): NaraSourcePayloadJobClaimResult? {
        val payloadType = processingJobPort.findPayloadType(jobId) ?: return null
        val policy = policyRegistry.get(payloadType)
        val claimedAt = OffsetDateTime.now(clock)

        return processingJobPort.claim(
            NaraSourcePayloadJobClaimCommand(
                jobId = jobId,
                processingToken = UUID.randomUUID(),
                claimedAt = claimedAt,
                staleStartedBefore = claimedAt.minus(policy.processingTimeout),
                maxProcessingAttempts = policy.maxProcessingAttempts,
            ),
        )
    }
}
