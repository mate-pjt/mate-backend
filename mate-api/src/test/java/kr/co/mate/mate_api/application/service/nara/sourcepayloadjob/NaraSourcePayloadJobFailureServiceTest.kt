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
import kr.co.mate.mate_api.application.service.bid.purchaseitem.job.BidNoticePurchaseItemSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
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
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class NaraSourcePayloadJobFailureServiceTest {
    private val port = RecordingFailurePort()
    private val policy =
        object : NaraSourcePayloadJobPolicy {
            override val payloadType = NaraSourcePayloadType.PARTICIPATION_REGION
            override val processingTimeout = Duration.ofMinutes(5)
            override val retryDelay = Duration.ofMinutes(1)
            override val maxProcessingAttempts = 3
            override val recoveryBatchSize = 100
        }
    private val clock = Clock.fixed(Instant.parse("2026-07-13T01:00:00Z"), ZoneOffset.ofHours(9))
    private val bidNoticeListPolicy = BidNoticeListSourcePayloadJobPolicy(SourcePayloadProperties())
    private val licenseLimitPolicy = BidNoticeLicenseLimitSourcePayloadJobPolicy(SourcePayloadProperties())
    private val baseAmountPolicy = BidNoticeBaseAmountSourcePayloadJobPolicy(SourcePayloadProperties())
    private val purchaseItemPolicy = BidNoticePurchaseItemSourcePayloadJobPolicy(SourcePayloadProperties())
    private val industryPolicy = IndustrySourcePayloadJobPolicy(SourcePayloadProperties())
    private val bidResultPolicy = BidNoticeResultSourcePayloadJobPolicy(SourcePayloadProperties())
    private val terminalHandler = RecordingBaseAmountTerminalHandler()
    private val guard =
        mock(NaraSourcePayloadJobWriteGuard::class.java) {
            when (it.method.name) {
                "beginOwned" -> mock(NaraSourcePayloadJobWriteContext.Legacy::class.java)
                "verifyLockedClaim" -> it.arguments[1]
                else -> null
            }
        }
    private val service = createService(port, terminalHandler)

    private fun createService(
        failurePort: RecordingFailurePort,
        handler: NaraSourcePayloadJobTerminalFailureHandler,
    ) = NaraSourcePayloadJobFailureService(
        processingJobPort = failurePort,
        policyRegistry =
            NaraSourcePayloadJobPolicyRegistry(
                listOf(
                    policy,
                    bidNoticeListPolicy,
                    licenseLimitPolicy,
                    baseAmountPolicy,
                    purchaseItemPolicy,
                    bidResultPolicy,
                    industryPolicy,
                ),
            ),
        terminalFailureHandlerRegistry =
            NaraSourcePayloadJobTerminalFailureHandlerRegistry(listOf(handler)),
        clock = clock,
        writeGuard = guard,
    )

    @Test
    @DisplayName("최대 시도 직전의 일시 오류는 RETRY_WAIT와 다음 재시도 시각을 기록한다")
    fun recordFailure_beforeMaxAttempts_marksRetryWait() {
        val result = service.recordFailure(claim(attemptCount = 2), IllegalStateException("temporary"), permanent = false)

        assertThat(result).isTrue()
        assertThat(port.retryCommand?.nextRetryAt).isEqualTo(OffsetDateTime.parse("2026-07-13T10:01:00+09:00"))
        assertThat(port.retryCommand?.errorMessage).isEqualTo("temporary")
        assertThat(port.failedCommand).isNull()
    }

    @Test
    @DisplayName("메시지가 없는 예외는 기본 오류 메시지로 기록한다")
    fun recordFailure_withoutExceptionMessage_usesDefaultMessage() {
        service.recordFailure(claim(attemptCount = 1), RuntimeException(), permanent = false)

        assertThat(port.retryCommand?.errorMessage)
            .isEqualTo("나라장터 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다.")
    }

    @Test
    @DisplayName("공백뿐인 예외 메시지는 기본 오류 메시지로 기록한다")
    fun recordFailure_withBlankExceptionMessage_usesDefaultMessage() {
        service.recordFailure(claim(attemptCount = 1), RuntimeException("   "), permanent = false)

        assertThat(port.retryCommand?.errorMessage)
            .isEqualTo("나라장터 원문 JSON 처리 중 예상하지 못한 오류가 발생했습니다.")
    }

    @Test
    @DisplayName("영구 오류는 남은 시도 횟수와 관계없이 FAILED로 기록한다")
    fun recordFailure_permanentError_marksFailed() {
        val result = service.recordFailure(claim(attemptCount = 1), IllegalArgumentException("invalid"), permanent = true)

        assertThat(result).isTrue()
        assertThat(port.failedCommand?.errorMessage).isEqualTo("invalid")
        assertThat(port.retryCommand).isNull()
    }

    @Test
    @DisplayName("BASE_AMOUNT 재시도 소진은 terminal handler를 호출한 뒤 Job을 FAILED로 기록한다")
    fun recordFailure_baseAmountRetryExhausted_callsHandlerBeforeMarkFailed() {
        val baseClaim = claim(attemptCount = 3, payloadType = NaraSourcePayloadType.BASE_AMOUNT)
        port.lockedClaim = baseClaim

        val result = service.recordFailure(baseClaim, IllegalStateException("exhausted"), permanent = false)

        assertThat(result).isTrue()
        assertThat(terminalHandler.contexts).hasSize(1)
        assertThat(terminalHandler.contexts.single().errorCode).isEqualTo("PROCESSING_RETRY_EXHAUSTED")
        assertThat(terminalHandler.contexts.single().collectionRunId).isEqualTo(70L)
        assertThat(port.failedCommand).isNotNull()
    }

    @Test
    @DisplayName("긴 오류 메시지는 정제한 한 값으로 terminal handler와 FAILED 저장에 전달한다")
    fun recordFailure_withLongMessage_normalizesOnceForEveryTerminalPath() {
        val baseClaim = claim(attemptCount = 3, payloadType = NaraSourcePayloadType.BASE_AMOUNT)
        port.lockedClaim = baseClaim
        val expected = "x".repeat(1000)

        val result =
            service.recordFailure(
                baseClaim,
                IllegalStateException("  ${"x".repeat(1200)}  "),
                permanent = false,
            )

        assertThat(result).isTrue()
        assertThat(terminalHandler.contexts.single().errorMessage).isEqualTo(expected)
        assertThat(port.failedCommand?.errorMessage).isEqualTo(expected)
    }

    @Test
    @DisplayName("terminal handler가 실패하면 Job을 FAILED로 저장하지 않는다")
    fun recordFailure_terminalHandlerFailure_doesNotMarkJobFailed() {
        val localPort = RecordingFailurePort()
        val baseClaim = claim(attemptCount = 1, payloadType = NaraSourcePayloadType.BASE_AMOUNT)
        localPort.lockedClaim = baseClaim
        val localService = createService(localPort, ThrowingBaseAmountTerminalHandler)

        assertThatThrownBy {
            localService.recordFailure(baseClaim, IllegalArgumentException("invalid"), permanent = true)
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessage("terminal failure")

        assertThat(localPort.failedCommand).isNull()
    }

    private fun claim(
        attemptCount: Int,
        payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
    ) = NaraSourcePayloadJobClaimResult(
        jobId = 10L,
        payloadType = payloadType,
        requestKey = "request-key",
        processingToken = UUID.randomUUID(),
        status = NaraSourcePayloadJobStatus.PROCESSING,
        processingAttemptCount = attemptCount,
        processingStartedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
        itemCount = 1,
        collectionRunId = if (payloadType == NaraSourcePayloadType.BASE_AMOUNT) 70L else null,
        collectionOperation = if (payloadType == NaraSourcePayloadType.BASE_AMOUNT) NaraCollectionRunOperation.BASE_AMOUNT else null,
        pageNo = null,
    )
}

private class RecordingFailurePort : NaraSourcePayloadProcessingJobPort {
    var retryCommand: NaraSourcePayloadJobMarkRetryWaitCommand? = null
    var failedCommand: NaraSourcePayloadJobMarkFailedCommand? = null
    var lockedClaim: NaraSourcePayloadJobClaimResult? = null

    override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? = null

    override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean {
        retryCommand = command
        return true
    }

    override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean {
        failedCommand = command
        return true
    }

    override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult = error("호출되지 않습니다.")

    override fun findPayloadType(jobId: Long): NaraSourcePayloadType = error("호출되지 않습니다.")

    override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult = error("호출되지 않습니다.")

    override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

    override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

    override fun findExhaustedRecoveryCandidateForUpdate(command: NaraSourcePayloadJobExhaustedFailureCommand) = error("호출되지 않습니다.")

    override fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean = error("호출되지 않습니다.")

    override fun findClaimForUpdate(
        jobId: Long,
        processingToken: UUID,
    ): NaraSourcePayloadJobClaimResult =
        lockedClaim
            ?: NaraSourcePayloadJobClaimResult(
                jobId = jobId,
                payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
                requestKey = "request-key",
                processingToken = processingToken,
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = 1,
                processingStartedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
                itemCount = 1,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )

    override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean = error("호출되지 않습니다.")
}

private class RecordingBaseAmountTerminalHandler : NaraSourcePayloadJobTerminalFailureHandler {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BASE_AMOUNT
    val contexts = mutableListOf<NaraSourcePayloadJobTerminalFailureContext>()

    override fun handle(context: NaraSourcePayloadJobTerminalFailureContext) {
        contexts += context
    }
}

private data object ThrowingBaseAmountTerminalHandler : NaraSourcePayloadJobTerminalFailureHandler {
    override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BASE_AMOUNT

    override fun handle(context: NaraSourcePayloadJobTerminalFailureContext): Nothing = throw IllegalStateException("terminal failure")
}
