package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.baseamount.job.BidNoticeBaseAmountSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.licenselimit.job.BidNoticeLicenseLimitSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.participationregion.job.BidNoticeParticipationRegionSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.purchaseitem.job.BidNoticePurchaseItemSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class NaraSourcePayloadJobClaimServiceTest {
    private val port = RecordingProcessingJobPort()
    private val properties = SourcePayloadProperties()
    private val participationRegionPolicy = BidNoticeParticipationRegionSourcePayloadJobPolicy(properties)
    private val bidNoticeListPolicy = BidNoticeListSourcePayloadJobPolicy(properties)
    private val licenseLimitPolicy = BidNoticeLicenseLimitSourcePayloadJobPolicy(properties)
    private val baseAmountPolicy = BidNoticeBaseAmountSourcePayloadJobPolicy(properties)
    private val purchaseItemPolicy = BidNoticePurchaseItemSourcePayloadJobPolicy(properties)
    private val industryPolicy = IndustrySourcePayloadJobPolicy(SourcePayloadProperties())
    private val bidResultPolicy = BidNoticeResultSourcePayloadJobPolicy(properties)
    private val policyRegistry =
        NaraSourcePayloadJobPolicyRegistry(
            listOf(
                participationRegionPolicy,
                bidNoticeListPolicy,
                licenseLimitPolicy,
                baseAmountPolicy,
                purchaseItemPolicy,
                bidResultPolicy,
                industryPolicy,
            ),
        )
    private val clock = Clock.fixed(Instant.parse("2026-07-13T01:00:00Z"), ZoneOffset.ofHours(9))
    private val guard =
        mock(NaraSourcePayloadJobWriteGuard::class.java) {
            when (it.method.name) {
                "beginClaim" -> mock(NaraSourcePayloadJobWriteContext.Legacy::class.java)
                "verifyLockedClaim" -> it.arguments[1]
                else -> null
            }
        }
    private val service = NaraSourcePayloadJobClaimService(port, policyRegistry, clock, guard)

    @Test
    @DisplayName("Job 종류의 timeout과 최대 시도 횟수를 적용해 선점 command를 만든다")
    fun claim_existingJob_appliesPayloadTypePolicy() {
        service.claim(10L)

        val command = requireNotNull(port.claimCommand)
        assertThat(command.jobId).isEqualTo(10L)
        assertThat(command.maxProcessingAttempts).isEqualTo(3)
        assertThat(Duration.between(command.staleStartedBefore, command.claimedAt)).isEqualTo(Duration.ofMinutes(5))
    }

    @Test
    @DisplayName("존재하지 않는 Job은 선점 command를 만들지 않고 null을 반환한다")
    fun claim_missingJob_returnsNullWithoutClaiming() {
        port.payloadType = null

        val result = service.claim(404L)

        assertThat(result).isNull()
        assertThat(port.claimCommand).isNull()
    }

    @Test
    @DisplayName("지원하는 Job 종류의 정책이 없으면 registry 생성을 거부한다")
    fun registry_missingPolicy_throwsIllegalArgumentException() {
        assertThatThrownBy { NaraSourcePayloadJobPolicyRegistry(emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    @DisplayName("같은 Job 종류의 정책이 중복 등록되면 registry 생성을 거부한다")
    fun registry_duplicatePolicy_throwsIllegalArgumentException() {
        assertThatThrownBy {
            NaraSourcePayloadJobPolicyRegistry(
                listOf(
                    participationRegionPolicy,
                    participationRegionPolicy,
                    bidNoticeListPolicy,
                    licenseLimitPolicy,
                    baseAmountPolicy,
                    purchaseItemPolicy,
                    bidResultPolicy,
                    industryPolicy,
                ),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}

private class RecordingProcessingJobPort : NaraSourcePayloadProcessingJobPort {
    var payloadType: NaraSourcePayloadType? = NaraSourcePayloadType.PARTICIPATION_REGION
    var claimCommand: NaraSourcePayloadJobClaimCommand? = null

    override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? = null

    override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult = error("호출되지 않습니다.")

    override fun findPayloadType(jobId: Long): NaraSourcePayloadType? = payloadType

    override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult? {
        claimCommand = command
        return null
    }

    override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

    override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

    override fun findExhaustedRecoveryCandidateForUpdate(command: NaraSourcePayloadJobExhaustedFailureCommand) = error("호출되지 않습니다.")

    override fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean = error("호출되지 않습니다.")

    override fun findClaimForUpdate(
        jobId: Long,
        processingToken: UUID,
    ): NaraSourcePayloadJobClaimResult? = error("호출되지 않습니다.")

    override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean = error("호출되지 않습니다.")

    override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean = error("호출되지 않습니다.")

    override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean = error("호출되지 않습니다.")
}
