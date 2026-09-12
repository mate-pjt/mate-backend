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
    private val writeGuard: NaraSourcePayloadJobWriteGuard,
) {
    /**
     * 실제 run 소속을 확인하고 상위 권한 뒤 job을 선점한다. 파싱은 반환 뒤 TX 밖에서 수행한다.
     * @param jobId 실행기에 제출된 실제 job ID다.
     * @return 미존재·선점 조건 불일치는 null이며 성공 시 실제 DB 필드와 서버 owner다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한 거절은 token/시도 횟수 UPDATE까지 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(jobId: Long): NaraSourcePayloadJobClaimResult? {
        val guard = writeGuard.beginClaim(jobId) ?: return null
        val payloadType = processingJobPort.findPayloadType(jobId) ?: return null
        val policy = policyRegistry.get(payloadType)
        val claimedAt = OffsetDateTime.now(clock)
        val token = UUID.randomUUID()

        val actual =
            processingJobPort.claim(
                NaraSourcePayloadJobClaimCommand(
                    jobId = jobId,
                    processingToken = token,
                    claimedAt = claimedAt,
                    staleStartedBefore = claimedAt.minus(policy.processingTimeout),
                    maxProcessingAttempts = policy.maxProcessingAttempts,
                ),
            ) ?: return null
        // 실제 conditional UPDATE의 반환값을 대조한 뒤 늦은 잠금 대기 동안 만료되지 않았는지 마지막 확인한다.
        val owned = writeGuard.verifyLockedClaim(guard, actual, token)
        writeGuard.finish(guard)
        return owned
    }
}
