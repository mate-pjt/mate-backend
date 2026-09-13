package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionNotice
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionPendingRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.RuntimeFeatureErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.mock
import org.springframework.context.ApplicationEventPublisher
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticeBaseAmountManualCollectionServiceTest {
    private lateinit var manualStub: RecordingManualCollectionPort
    private lateinit var collectionRunStub: RecordingCollectionRunPort
    private lateinit var eventPublisher: RecordingEventPublisher
    private val clock = Clock.fixed(Instant.parse("2026-07-29T05:00:00Z"), ZoneOffset.UTC)
    private lateinit var service: BidNoticeBaseAmountManualCollectionService

    @BeforeEach
    fun setUp() {
        manualStub = RecordingManualCollectionPort()
        collectionRunStub = RecordingCollectionRunPort()
        eventPublisher = RecordingEventPublisher()
        service =
            BidNoticeBaseAmountManualCollectionService(
                manualStub.port,
                collectionRunStub.port,
                BidNoticeBaseAmountBusinessTypePolicy(),
                mock(AdminAuditEventRecorder::class.java),
                eventPublisher,
                clock,
                ManualCollectionAvailabilityPort {},
            )
    }

    @Test
    fun create_disabledEnvironment_rejectsBeforeAnyDatabaseOrEventInteraction() {
        val manualPort = mock(BidNoticeBaseAmountManualCollectionPort::class.java)
        val runPort = mock(NaraCollectionRunPort::class.java)
        val audit = mock(AdminAuditEventRecorder::class.java)
        val events = mock(ApplicationEventPublisher::class.java)
        val disabled =
            BidNoticeBaseAmountManualCollectionService(
                manualPort,
                runPort,
                BidNoticeBaseAmountBusinessTypePolicy(),
                audit,
                events,
                clock,
                ManualCollectionAvailabilityPort { throw MateException(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED) },
            )

        val error = assertThrows<MateException> { disabled.create(command()) }

        assertThat(error.errorCode).isEqualTo(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
        org.mockito.Mockito.verifyNoInteractions(manualPort, runPort, audit, events)
    }

    @DisplayName("신규 수동 요청은 Backend UUID Run key와 canonical 원문 key를 사용하고 commit event를 발행한다")
    @Test
    fun create_newRequest_savesRunAndRequestAndPublishesEvent() {
        manualStub.lockedNotice =
            BidNoticeBaseAmountManualCollectionNotice(BID_NOTICE_ID, "R26BK000001", "000", BidType.CONSTRUCTION)

        val result = service.create(command())

        val runCommand = requireNotNull(collectionRunStub.savedCommand)
        val saved = requireNotNull(manualStub.insertedCommand)
        assertThat(runCommand.collectionRunKey)
            .isEqualTo(BidNoticeBaseAmountManualRequestKey.collectionRunKey(saved.manualExecutionId))
        assertThat(saved.requestKey)
            .isEqualTo(BidNoticeBaseAmountManualRequestKey.requestKey(COLLECTION_RUN_ID, TARGET_TYPE, BID_NOTICE_ID))
        assertThat(result.duplicate).isFalse()
        assertThat(result.manualExecutionId).isEqualTo(saved.manualExecutionId)
        assertThat(eventPublisher.events).hasSize(1)
    }

    @DisplayName("같은 idempotencyKey는 terminal 요청도 그대로 반환하고 새 Run이나 event를 만들지 않는다")
    @Test
    fun create_sameIdempotencyKey_returnsTerminalDuplicate() {
        manualStub.idempotent = record(status = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED)

        val result = service.create(command())

        assertThat(result.duplicate).isTrue()
        assertThat(result.status).isEqualTo(BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED)
        assertThat(collectionRunStub.savedCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("이미 다른 실행기가 claim한 요청은 오류 대신 claimed=false와 빈 token을 반환한다")
    @Test
    fun claim_competition_returnsNotClaimed() {
        val result = service.claim(BidNoticeBaseAmountManualCollectionClaimCommand(REQUEST_ID))

        assertThat(result.claimed).isFalse()
        assertThat(result.processingToken).isNull()
        assertThat(result.collectionRunId).isNull()
    }

    @DisplayName("같은 공고와 대상의 활성 요청은 새 Run이나 event 없이 기존 요청을 반환한다")
    @Test
    fun create_existingActiveTarget_returnsDuplicateWithoutNewRun() {
        manualStub.lockedNotice =
            BidNoticeBaseAmountManualCollectionNotice(BID_NOTICE_ID, "R26BK000001", "000", BidType.CONSTRUCTION)
        manualStub.active = record(status = BidNoticeBaseAmountManualCollectionStatus.PROCESSING)

        val result = service.create(command())

        assertThat(result.duplicate).isTrue()
        assertThat(result.status).isEqualTo(BidNoticeBaseAmountManualCollectionStatus.PROCESSING)
        assertThat(collectionRunStub.savedCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("같은 idempotencyKey가 다른 공고나 대상에 사용되면 C006으로 거부한다")
    @Test
    fun create_sameIdempotencyKeyWithDifferentIdentity_rejectsConflict() {
        val mismatches =
            listOf(
                record(status = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED)
                    .copy(bidNoticeId = BID_NOTICE_ID + 1),
                record(status = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED)
                    .copy(targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE),
            )

        mismatches.forEach { mismatch ->
            manualStub.idempotent = mismatch

            val exception = assertThrows<MateException> { service.create(command()) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        assertThat(collectionRunStub.savedCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @DisplayName("수동 요청 입력의 빈 값, 최대 길이와 양수 경계는 C001로 거부한다")
    @Test
    fun create_invalidInputBoundaries_rejectBeforeLock() {
        val base = command()
        val invalidCommands =
            listOf(
                base.copy(idempotencyKey = " "),
                base.copy(idempotencyKey = "i".repeat(251)),
                base.copy(bidNoticeId = 0),
                base.copy(bidNoticeId = -1),
                base.copy(requestedByPrincipal = "\t"),
                base.copy(requestedByPrincipal = "p".repeat(101)),
                base.copy(requestedByOperatorId = 0),
                base.copy(requestedByOperatorId = -1),
            )

        invalidCommands.forEach { invalid ->
            val exception = assertThrows<MateException> { service.create(invalid) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(manualStub.idempotencyLockCount).isZero()
        assertThat(collectionRunStub.savedCommand).isNull()
    }

    @DisplayName("존재하지 않거나 삭제된 공고는 C001이며 Run과 요청을 만들지 않는다")
    @Test
    fun create_missingActiveNotice_rejectsBeforeRunCreation() {
        val exception = assertThrows<MateException> { service.create(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(collectionRunStub.savedCommand).isNull()
        assertThat(manualStub.insertedCommand).isNull()
        assertThat(eventPublisher.events).isEmpty()
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역 BASE_AMOUNT 수동 요청은 공고 업무 유형을 저장한다")
    fun create_nonConstructionBaseAmount_savesNoticeBusinessType(businessType: BidType) {
        manualStub.lockedNotice =
            BidNoticeBaseAmountManualCollectionNotice(BID_NOTICE_ID, "R26BK000001", "000", businessType)

        service.create(command())

        assertThat(manualStub.insertedCommand?.businessType).isEqualTo(businessType)
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역 A_VALUE 수동 요청은 Run 생성 전에 거부한다")
    fun create_nonConstructionAValue_rejectsBeforeRunCreation(businessType: BidType) {
        manualStub.lockedNotice =
            BidNoticeBaseAmountManualCollectionNotice(BID_NOTICE_ID, "R26BK000001", "000", businessType)

        val exception =
            assertThrows<MateException> {
                service.create(command().copy(targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE))
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(collectionRunStub.savedCommand).isNull()
        assertThat(manualStub.insertedCommand).isNull()
    }

    @DisplayName("claim 성공은 새 token과 Run, 공고, requestKey를 모두 반환한다")
    @Test
    fun claim_pendingRequest_returnsCompleteProcessingIdentity() {
        manualStub.claimResult =
            record(status = BidNoticeBaseAmountManualCollectionStatus.PROCESSING)
                .copy(
                    processingToken = UUID.fromString("383410a5-da10-4e80-a39a-bf8787d45790"),
                    processingStartedAt = OffsetDateTime.now(clock),
                )

        val result = service.claim(BidNoticeBaseAmountManualCollectionClaimCommand(REQUEST_ID))

        assertThat(result.claimed).isTrue()
        assertThat(result.collectionRunId).isEqualTo(COLLECTION_RUN_ID)
        assertThat(result.bidNoticeId).isEqualTo(BID_NOTICE_ID)
        assertThat(result.targetType).isEqualTo(TARGET_TYPE)
        assertThat(result.requestKey)
            .isEqualTo(
                BidNoticeBaseAmountManualRequestKey.requestKey(
                    COLLECTION_RUN_ID,
                    TARGET_TYPE,
                    BID_NOTICE_ID,
                ),
            )
        assertThat(result.processingToken).isEqualTo(manualStub.claimResult?.processingToken)
        assertThat(manualStub.claimedAt).isEqualTo(OffsetDateTime.now(clock))
    }

    @DisplayName("pending 조회 limit은 1과 100을 허용하고 경계 밖 값은 C001로 거부한다")
    @Test
    fun findPending_limitBoundaries_enforceRange() {
        manualStub.pending =
            listOf(
                BidNoticeBaseAmountManualCollectionPendingRecord(REQUEST_ID, OffsetDateTime.now(clock)),
            )

        assertThat(service.findPending(BidNoticeBaseAmountManualCollectionPendingQuery(1)).requests).hasSize(1)
        assertThat(service.findPending(BidNoticeBaseAmountManualCollectionPendingQuery(100)).requests).hasSize(1)
        listOf(0, -1, 101).forEach { invalidLimit ->
            val exception =
                assertThrows<MateException> {
                    service.findPending(BidNoticeBaseAmountManualCollectionPendingQuery(invalidLimit))
                }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    private fun command() =
        BidNoticeBaseAmountManualCollectionCreateCommand(
            idempotencyKey = IDEMPOTENCY_KEY,
            bidNoticeId = BID_NOTICE_ID,
            targetType = TARGET_TYPE,
            requestedByPrincipal = "internal-api",
            requestedByOperatorId = null,
        )

    private fun record(command: BidNoticeBaseAmountManualCollectionInsertCommand): BidNoticeBaseAmountManualCollectionRecord =
        record(
            executionId = command.manualExecutionId,
            idempotencyKey = command.idempotencyKey,
            status = BidNoticeBaseAmountManualCollectionStatus.PENDING,
            requestKey = command.requestKey,
        )

    private fun record(
        executionId: UUID = UUID.fromString("10d04b7d-924f-49f4-8f4d-9441dbbd5f55"),
        idempotencyKey: String = IDEMPOTENCY_KEY,
        status: BidNoticeBaseAmountManualCollectionStatus,
        requestKey: String = BidNoticeBaseAmountManualRequestKey.requestKey(COLLECTION_RUN_ID, TARGET_TYPE, BID_NOTICE_ID),
    ) = BidNoticeBaseAmountManualCollectionRecord(
        requestId = REQUEST_ID,
        manualExecutionId = executionId,
        idempotencyKey = idempotencyKey,
        bidNoticeId = BID_NOTICE_ID,
        bidNtceNo = "R26BK000001",
        bidNtceOrd = "000",
        targetType = TARGET_TYPE,
        businessType = BidType.CONSTRUCTION,
        status = status,
        collectionRunId = COLLECTION_RUN_ID,
        requestKey = requestKey,
        processingJobId = null,
        processingToken = null,
        processingStartedAt = null,
        createdAt = OffsetDateTime.now(clock),
        requestedByPrincipal = "test-operator",
        requestedByOperatorId = null,
        completedAt = null,
    )

    private inner class RecordingManualCollectionPort {
        var idempotent: BidNoticeBaseAmountManualCollectionRecord? = null
        var active: BidNoticeBaseAmountManualCollectionRecord? = null
        var lockedNotice: BidNoticeBaseAmountManualCollectionNotice? = null
        var insertedCommand: BidNoticeBaseAmountManualCollectionInsertCommand? = null
        var claimResult: BidNoticeBaseAmountManualCollectionRecord? = null
        var idempotencyLockCount = 0
        var pending: List<BidNoticeBaseAmountManualCollectionPendingRecord> = emptyList()
        var claimedAt: OffsetDateTime? = null

        val port: BidNoticeBaseAmountManualCollectionPort =
            Proxy.newProxyInstance(
                BidNoticeBaseAmountManualCollectionPort::class.java.classLoader,
                arrayOf(BidNoticeBaseAmountManualCollectionPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "lockIdempotencyKey" -> {
                        idempotencyLockCount += 1
                        Unit
                    }

                    "lockRequestKey" -> Unit
                    "findByIdempotencyKey" -> idempotent
                    "lockActiveNotice" -> lockedNotice
                    "findActive" -> active
                    "insert" -> {
                        val command = args.single() as BidNoticeBaseAmountManualCollectionInsertCommand
                        insertedCommand = command
                        record(command)
                    }

                    "findPending" -> pending
                    "claim" -> {
                        claimedAt = args[2] as OffsetDateTime
                        claimResult
                    }
                    else -> error("이 테스트에서 호출하지 않는 수동 요청 포트 메서드입니다. method=${method.name}")
                }
            } as BidNoticeBaseAmountManualCollectionPort
    }

    private class RecordingCollectionRunPort {
        var savedCommand: NaraCollectionRunSaveCommand? = null

        val port: NaraCollectionRunPort =
            Proxy.newProxyInstance(
                NaraCollectionRunPort::class.java.classLoader,
                arrayOf(NaraCollectionRunPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "saveIfAbsent" -> {
                        savedCommand = args.single() as NaraCollectionRunSaveCommand
                        NaraCollectionRunSaveResult(
                            collectionRunId = COLLECTION_RUN_ID,
                            collectionRunKey = savedCommand?.collectionRunKey ?: error("Run key가 없습니다."),
                            status = NaraCollectionRunStatus.RUNNING,
                            operations =
                                listOf(
                                    NaraCollectionRunOperationSaveResult(
                                        NaraCollectionRunOperation.BASE_AMOUNT,
                                        NaraCollectionRunOperationStatus.PENDING,
                                    ),
                                ),
                            duplicate = false,
                        )
                    }

                    else -> error("이 테스트에서 호출하지 않는 Collection Run 포트 메서드입니다. method=${method.name}")
                }
            } as NaraCollectionRunPort
    }

    private class RecordingEventPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events += event
        }
    }

    private companion object {
        private const val REQUEST_ID = 91L
        private const val COLLECTION_RUN_ID = 81L
        private const val BID_NOTICE_ID = 71L
        private const val IDEMPOTENCY_KEY = "operator-request-20260729-001"
        private val TARGET_TYPE = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT
    }
}
