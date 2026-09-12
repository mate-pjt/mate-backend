package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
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
import kr.co.mate.mate_api.application.service.bid.participationregion.event.BidNoticeParticipationRegionSourcePayloadReceivedPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.event.MateEvent
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEvent
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

class BidNoticeParticipationRegionSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val sourcePayloadPort = FakeSourcePayloadPort()
    private val processingJobPort = FakeProcessingJobPort()
    private val eventPublisher = CapturingEventPublisher()
    private val service =
        BidNoticeParticipationRegionSourcePayloadIngestionService(
            sourcePayloadPort = sourcePayloadPort,
            processingJobPort = processingJobPort,
            operationAcceptancePort =
                NaraCollectionRunOperationAcceptancePort { _, _ ->
                    NaraCollectionRunOperationStatus.PENDING
                },
            eventPublisher = eventPublisher,
            clock = Clock.fixed(Instant.parse("2026-07-09T01:00:00Z"), ZoneId.of("Asia/Seoul")),
            fence =
                kr.co.mate.mate_api.application.service.bid.collectionrange
                    .ingestionOnlyFence(),
        )

    @Test
    @DisplayName("신규 Job이면 연결된 원문 JSON을 저장하고 commit 이후 처리할 Job ID 이벤트를 발행한다")
    fun ingest_newJob_insertsPayloadAndPublishesJobId() {
        val result = service.ingest(command())

        assertThat(sourcePayloadPort.insertCommand?.processingJobId).isEqualTo(JOB_ID)
        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED)
        assertThat(result.duplicate).isFalse()
        val event = eventPublisher.events.single() as MateEvent<*>
        assertThat((event.payload as BidNoticeParticipationRegionSourcePayloadReceivedPayload).jobId).isEqualTo(JOB_ID)
    }

    @Test
    @DisplayName("활성 Job이 이미 있으면 연결 원문을 조회하고 이벤트를 다시 발행하지 않는다")
    fun ingest_duplicateJob_findsLinkedPayloadWithoutEvent() {
        processingJobPort.duplicate = true
        processingJobPort.status = NaraSourcePayloadJobStatus.PROCESSED
        processingJobPort.succeededItemCount = 1
        sourcePayloadPort.savedPayload = sourceResult()

        val result = service.ingest(command())

        assertThat(sourcePayloadPort.requestedProcessingJobIds).containsExactly(JOB_ID)
        assertThat(sourcePayloadPort.insertCommand).isNull()
        assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.duplicate).isTrue()
        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("처리 중이거나 재시도 대기 중인 중복 Job은 기존 API의 RECEIVED 상태로 응답한다")
    fun ingest_duplicateJobInProgress_returnsReceivedStatus() {
        sourcePayloadPort.savedPayload = sourceResult()
        processingJobPort.duplicate = true

        listOf(NaraSourcePayloadJobStatus.PROCESSING, NaraSourcePayloadJobStatus.RETRY_WAIT).forEach { status ->
            processingJobPort.status = status

            val result = service.ingest(command())

            assertThat(result.status).isEqualTo(BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED)
        }
    }

    @Test
    @DisplayName("완료된 중복 Job의 부분 처리와 실패 상태는 기존 결과 상태와 처리 건수를 그대로 반환한다")
    fun ingest_duplicateJobCompletedStatuses_preservesResultStatusAndCounts() {
        processingJobPort.duplicate = true
        sourcePayloadPort.savedPayload = sourceResult()

        mapOf(
            NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED to BidNoticeParticipationRegionSourcePayloadStatus.PARTIALLY_PROCESSED,
            NaraSourcePayloadJobStatus.FAILED to BidNoticeParticipationRegionSourcePayloadStatus.FAILED,
        ).forEach { (jobStatus, expectedStatus) ->
            processingJobPort.status = jobStatus
            processingJobPort.succeededItemCount = 2
            processingJobPort.failedItemCount = 1
            sourcePayloadPort.savedPayload = sourceResult()

            val result = service.ingest(command())

            assertThat(result.status).isEqualTo(expectedStatus)
            assertThat(result.succeededItemCount).isEqualTo(2)
            assertThat(result.failedItemCount).isEqualTo(1)
            assertThat(result.duplicate).isTrue()
        }
    }

    @Test
    @DisplayName("삭제된 Job의 requestKey는 처리 가능한 중복으로 응답하지 않고 재사용을 거부한다")
    fun ingest_deletedJob_throwsRequestKeyReuseError() {
        processingJobPort.duplicate = true
        processingJobPort.deletedAt = OffsetDateTime.parse("2026-07-09T09:00:00+09:00")

        assertThatThrownBy { service.ingest(command()) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED)
            }

        assertThat(sourcePayloadPort.insertCommand).isNull()
        assertThat(sourcePayloadPort.requestedProcessingJobIds).isEmpty()
        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("중복 Job에 연결된 원문이 없으면 데이터 무결성 오류로 중단한다")
    fun ingest_duplicateJobWithoutPayload_throwsMateException() {
        processingJobPort.duplicate = true

        assertThatThrownBy { service.ingest(command()) }
            .isInstanceOf(MateException::class.java)

        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("입력 계약이 잘못되면 Job과 원문을 저장하지 않는다")
    fun ingest_invalidCollectionContext_doesNotPersist() {
        assertThatThrownBy {
            service.ingest(command().copy(collectionRunId = null, collectionOperation = null))
        }.isInstanceOf(MateException::class.java)

        assertThat(processingJobPort.insertCommand).isNull()
        assertThat(sourcePayloadPort.insertCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @Test
    @DisplayName("WINDOW 요청의 pageNo가 없거나 양의 정수가 아니면 저장을 거부한다")
    fun ingest_windowWithInvalidPageNo_doesNotPersist() {
        listOf(
            "{}",
            """{"pageNo":"abc"}""",
            """{"pageNo":"01"}""",
            """{"pageNo":0}""",
            """{"pageNo":-1}""",
            """{"pageNo":1.5}""",
            """{"pageNo":1000000000}""",
        ).forEach { requestParams ->
            processingJobPort.insertCommand = null

            assertThatThrownBy {
                service.ingest(command().copy(requestParams = jsonMapper.readTree(requestParams)))
            }.isInstanceOf(MateException::class.java)

            assertThat(processingJobPort.insertCommand).isNull()
            assertThat(sourcePayloadPort.insertCommand).isNull()
        }
    }

    private class FakeSourcePayloadPort : BidNoticeParticipationRegionSourcePayloadPort {
        var insertCommand: BidNoticeParticipationRegionSourcePayloadInsertCommand? = null
        var savedPayload: BidNoticeParticipationRegionSourcePayloadResult? = null
        val requestedProcessingJobIds = mutableListOf<Long>()

        override fun insert(
            command: BidNoticeParticipationRegionSourcePayloadInsertCommand,
        ): BidNoticeParticipationRegionSourcePayloadResult {
            insertCommand = command
            return sourceResult(command.processingJobId)
        }

        override fun findByProcessingJobId(processingJobId: Long): BidNoticeParticipationRegionSourcePayloadResult? {
            requestedProcessingJobIds += processingJobId
            return savedPayload
        }

        override fun findById(id: Long): BidNoticeParticipationRegionSourcePayloadResult? = error("호출되지 않습니다.")

        override fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult =
            error("호출되지 않습니다.")
    }

    private class FakeProcessingJobPort : NaraSourcePayloadProcessingJobPort {
        override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? = null

        var insertCommand: NaraSourcePayloadJobInsertCommand? = null
        var duplicate: Boolean = false
        var status: NaraSourcePayloadJobStatus = NaraSourcePayloadJobStatus.RECEIVED
        var succeededItemCount: Int = 0
        var failedItemCount: Int = 0
        var deletedAt: OffsetDateTime? = null

        override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult {
            insertCommand = command
            return NaraSourcePayloadJobInsertResult(
                jobId = JOB_ID,
                payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
                requestKey = command.requestKey,
                status = status,
                itemCount = command.itemCount,
                succeededItemCount = succeededItemCount,
                failedItemCount = failedItemCount,
                excludedItemCount = 0,
                duplicate = duplicate,
                deletedAt = deletedAt,
                collectionRunId = command.collectionRunId,
                collectionOperation = command.collectionOperation,
                pageNo = command.pageNo,
            )
        }

        override fun findPayloadType(jobId: Long): NaraSourcePayloadType? = error("호출되지 않습니다.")

        override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

        override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

        override fun findExhaustedRecoveryCandidateForUpdate(command: NaraSourcePayloadJobExhaustedFailureCommand) = error("호출되지 않습니다.")

        override fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean =
            error("호출되지 않습니다.")

        override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult? = error("호출되지 않습니다.")

        override fun findClaimForUpdate(
            jobId: Long,
            processingToken: UUID,
        ): NaraSourcePayloadJobClaimResult? = error("호출되지 않습니다.")

        override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean = error("호출되지 않습니다.")

        override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean = error("호출되지 않습니다.")

        override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean = error("호출되지 않습니다.")
    }

    private class CapturingEventPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events += event
        }

        override fun publishEvent(event: ApplicationEvent) {
            events += event
        }
    }

    private fun command(): BidNoticeParticipationRegionSourcePayloadIngestCommand =
        BidNoticeParticipationRegionSourcePayloadIngestCommand(
            source = "NARA",
            operation = "getBidPblancListInfoPrtcptPsblRgn",
            requestKey = "NARA:PARTICIPATION_REGION:20260709",
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("""{"pageNo":"1"}"""),
            payloadJson = payloadWithOneItem(),
            fetchedAt = OffsetDateTime.parse("2026-07-09T10:00:00+09:00"),
            requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
            collectionRunId = 7,
            collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
        )

    private fun payloadWithOneItem(): JsonNode =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {"items": {"item": {
                  "bidNtceNo": "R25BK00989566",
                  "bidNtceOrd": "000",
                  "lmtSno": "1",
                  "prtcptPsblRgnNm": "전라북도 익산시"
                }}}
              }
            }
            """.trimIndent(),
        )

    private companion object {
        private const val JOB_ID = 50L

        private fun sourceResult(processingJobId: Long = JOB_ID): BidNoticeParticipationRegionSourcePayloadResult =
            BidNoticeParticipationRegionSourcePayloadResult(
                id = 100,
                processingJobId = processingJobId,
                requestKey = "NARA:PARTICIPATION_REGION:20260709",
                bidNtceNo = null,
                bidNtceOrd = null,
                requestParams = JsonMapper.builder().build().readTree("""{"pageNo":"1"}"""),
                payloadJson = JsonMapper.builder().build().readTree("{}"),
                fetchedAt = OffsetDateTime.parse("2026-07-09T10:00:00+09:00"),
                requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
                collectionRunId = 7,
                collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                itemCount = 1,
            )
    }
}
