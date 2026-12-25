package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCollectionRunTargetsInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeBaseAmountRecheckRunServiceTest {
    private val collectionTargetPort: BidNoticeBaseAmountCollectionTargetPort = mock()
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort = mock()
    private val collectionRunPort: NaraCollectionRunPort = mock()
    private val clock = Clock.fixed(Instant.parse("2026-08-05T01:00:00Z"), ZoneOffset.UTC)
    private val service = BidNoticeBaseAmountRecheckRunService(collectionTargetPort, runTargetPort, collectionRunPort, clock)

    @Test
    @DisplayName("advisory lock 뒤 기존 Run을 조회하고 신규 Run과 canonical snapshot을 저장한다")
    fun create_newRun_locksBeforeLookupAndSavesCanonicalSnapshot() {
        val selected = target(1L)
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(null)
        `when`(collectionTargetPort.refreshLockAndFindTargets(anyReadQuery()))
            .thenReturn(BidNoticeBaseAmountCollectionTargetReadResult(listOf(selected), 0))
        `when`(collectionRunPort.saveIfAbsent(anySaveCommand())).thenReturn(savedRun())

        val result = service.create(command())

        val order = inOrder(collectionRunPort, runTargetPort, collectionTargetPort)
        order.verify(collectionRunPort).lockCollectionRunKey(COLLECTION_RUN_KEY)
        order.verify(runTargetPort).findRunByKey(COLLECTION_RUN_KEY)
        order.verify(collectionTargetPort).refreshLockAndFindTargets(anyReadQuery())
        order.verify(collectionRunPort).saveIfAbsent(anySaveCommand())
        order.verify(runTargetPort).insertTargets(anyInsertCommand())
        verify(runTargetPort, times(1)).findRunByKey(COLLECTION_RUN_KEY)

        val captor = ArgumentCaptor.forClass(BidNoticeBaseAmountCollectionRunTargetsInsertCommand::class.java)
        verify(runTargetPort).insertTargets(captor.capture() ?: insertCommandPlaceholder())
        val inserted = captor.value
        assertThat(inserted.targets.single().requestKey)
            .isEqualTo("BASE_AMOUNT_RECHECK:91:BASE_AMOUNT:1:2026-08-05T00:50:00Z")
        assertThat(result.duplicate).isFalse()
        assertThat(result.targets).hasSize(1)
    }

    @Test
    @DisplayName("같은 계약의 기존 Run은 대상 재선택 없이 immutable snapshot을 반환한다")
    fun create_duplicateKey_returnsStoredSnapshot() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(storedRun(listOf(snapshot(1L))))

        val result = service.create(command())

        assertThat(result.duplicate).isTrue()
        assertThat(result.collectionRunId).isEqualTo(91L)
        assertThat(result.targets.single().requestKey)
            .isEqualTo("BASE_AMOUNT_RECHECK:91:BASE_AMOUNT:1:2026-08-05T00:50:00Z")
        verify(collectionTargetPort, never()).refreshLockAndFindTargets(anyReadQuery())
        verify(collectionRunPort, never()).saveIfAbsent(anySaveCommand())
    }

    @Test
    @DisplayName("선택 대상이 없으면 Run과 snapshot을 저장하지 않는다")
    fun create_noTarget_returnsEmptyWithoutRun() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(null)
        `when`(collectionTargetPort.refreshLockAndFindTargets(anyReadQuery()))
            .thenReturn(BidNoticeBaseAmountCollectionTargetReadResult(emptyList(), 0))

        val result = service.create(command())

        assertThat(result.collectionRunId).isNull()
        assertThat(result.targets).isEmpty()
        assertThat(result.duplicate).isFalse()
        verify(collectionRunPort, never()).saveIfAbsent(anySaveCommand())
        verify(runTargetPort, never()).insertTargets(anyInsertCommand())
    }

    @Test
    @DisplayName("최대 100개 대상은 하나의 batch snapshot으로 저장한다")
    fun create_hundredTargets_savesOneBatch() {
        val selected = (1L..100L).map(::target)
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(null)
        `when`(collectionTargetPort.refreshLockAndFindTargets(anyReadQuery()))
            .thenReturn(BidNoticeBaseAmountCollectionTargetReadResult(selected, 0))
        `when`(collectionRunPort.saveIfAbsent(anySaveCommand())).thenReturn(savedRun())

        val result = service.create(command(limit = 100))

        val captor = ArgumentCaptor.forClass(BidNoticeBaseAmountCollectionRunTargetsInsertCommand::class.java)
        verify(runTargetPort).insertTargets(captor.capture() ?: insertCommandPlaceholder())
        assertThat(captor.value.targets).hasSize(100)
        assertThat(result.targets).hasSize(100)
    }

    @Test
    @DisplayName("limit 101은 persistence 호출 전에 입력 오류로 거부한다")
    fun create_limitOverHundred_rejectsBeforePersistence() {
        assertThatThrownBy { service.create(command(limit = 101)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }

        verifyNoInteractions(collectionTargetPort, runTargetPort, collectionRunPort)
    }

    @Test
    @DisplayName("공백 Run key는 persistence 호출 전에 입력 오류로 거부한다")
    fun create_blankRunKey_rejectsBeforePersistence() {
        assertThatThrownBy { service.create(command(collectionRunKey = "  ")) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }

        verifyNoInteractions(collectionTargetPort, runTargetPort, collectionRunPort)
    }

    @Test
    @DisplayName("Run key 251자는 persistence 호출 전에 입력 오류로 거부한다")
    fun create_runKeyOverDbLimit_rejectsBeforePersistence() {
        assertThatThrownBy { service.create(command(collectionRunKey = "K".repeat(251))) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }

        verifyNoInteractions(collectionTargetPort, runTargetPort, collectionRunPort)
    }

    @Test
    @DisplayName("window가 역전되면 persistence 호출 전에 입력 오류로 거부한다")
    fun create_reversedWindow_rejectsBeforePersistence() {
        assertThatThrownBy { service.create(command(windowStart = WINDOW_END.plusSeconds(1))) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }

        verifyNoInteractions(collectionTargetPort, runTargetPort, collectionRunPort)
    }

    @Test
    @DisplayName("limit 0은 persistence 호출 전에 입력 오류로 거부한다")
    fun create_zeroLimit_rejectsBeforePersistence() {
        assertThatThrownBy { service.create(command(limit = 0)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }

        verifyNoInteractions(collectionTargetPort, runTargetPort, collectionRunPort)
    }

    @Test
    @DisplayName("같은 instant를 다른 offset으로 요청하면 기존 Run을 멱등 반환한다")
    fun create_sameInstantsWithDifferentOffsets_returnsStoredSnapshot() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(storedRun(listOf(snapshot(1L))))

        val result =
            service.create(
                command(
                    windowStart = WINDOW_START.withOffsetSameInstant(ZoneOffset.ofHours(9)),
                    windowEnd = WINDOW_END.withOffsetSameInstant(ZoneOffset.ofHours(9)),
                ),
            )

        assertThat(result.duplicate).isTrue()
        verify(collectionTargetPort, never()).refreshLockAndFindTargets(anyReadQuery())
    }

    @Test
    @DisplayName("범용 Run 저장 경쟁에서 중복을 반환하면 저장된 snapshot을 다시 읽어 멱등 반환한다")
    fun create_saveRaceReturnsDuplicate_readsStoredSnapshot() {
        val stored = storedRun(listOf(snapshot(1L)))
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(null, stored)
        `when`(collectionTargetPort.refreshLockAndFindTargets(anyReadQuery()))
            .thenReturn(BidNoticeBaseAmountCollectionTargetReadResult(listOf(target(1L)), 0))
        `when`(collectionRunPort.saveIfAbsent(anySaveCommand())).thenReturn(savedRun().copy(duplicate = true))

        val result = service.create(command())

        assertThat(result.duplicate).isTrue()
        assertThat(result.targets).containsExactlyElementsOf(stored.targets.map { it.toExpectedTarget() })
        verify(runTargetPort, times(2)).findRunByKey(COLLECTION_RUN_KEY)
        verify(runTargetPort, never()).insertTargets(anyInsertCommand())
    }

    @Test
    @DisplayName("범용 Run 저장이 중복이라면서 저장된 Run을 반환하지 못하면 내부 오류로 거부한다")
    fun create_saveRaceWithoutStoredRun_rejectsAsInternalError() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(null)
        `when`(collectionTargetPort.refreshLockAndFindTargets(anyReadQuery()))
            .thenReturn(BidNoticeBaseAmountCollectionTargetReadResult(listOf(target(1L)), 0))
        `when`(collectionRunPort.saveIfAbsent(anySaveCommand())).thenReturn(savedRun().copy(duplicate = true))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        verify(runTargetPort, never()).insertTargets(anyInsertCommand())
    }

    @Test
    @DisplayName("기존 키의 mode가 다르면 충돌로 거부한다")
    fun create_existingKeyWithDifferentMode_rejectsAsConflict() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY))
            .thenReturn(storedRun(listOf(snapshot(1L))).copy(collectionMode = NaraCollectionMode.BACKFILL))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("기존 키의 windowStart가 다르면 충돌로 거부한다")
    fun create_existingKeyWithDifferentWindowStart_rejectsAsConflict() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY))
            .thenReturn(storedRun(listOf(snapshot(1L))).copy(windowStart = WINDOW_START.minusSeconds(1)))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("기존 키의 windowEnd가 다르면 충돌로 거부한다")
    fun create_existingKeyWithDifferentWindowEnd_rejectsAsConflict() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY))
            .thenReturn(storedRun(listOf(snapshot(1L))).copy(windowEnd = WINDOW_END.plusSeconds(1)))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("기존 키가 BASE_AMOUNT 단일 operation이 아니면 충돌로 거부한다")
    fun create_existingKeyWithDifferentOperation_rejectsAsConflict() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY))
            .thenReturn(storedRun(listOf(snapshot(1L))).copy(operationStatus = null))

        assertError(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("기존 Run의 snapshot이 비어 있으면 저장 일관성 오류로 거부한다")
    fun create_existingRunWithoutSnapshot_rejectsAsInternalError() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(storedRun(emptyList()))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("기존 Run의 snapshot이 101개면 저장 일관성 오류로 거부한다")
    fun create_existingRunWithTooManyTargets_rejectsAsInternalError() {
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(storedRun((1L..101L).map(::snapshot)))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("기존 snapshot에 공고와 대상 유형 중복이 있으면 저장 일관성 오류로 거부한다")
    fun create_existingRunWithDuplicateTarget_rejectsAsInternalError() {
        val duplicatedTarget = snapshot(1L).copy(id = 2L, requestKey = "different")
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY))
            .thenReturn(storedRun(listOf(snapshot(1L), duplicatedTarget)))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("기존 snapshot에 requestKey 중복이 있으면 저장 일관성 오류로 거부한다")
    fun create_existingRunWithDuplicateRequestKey_rejectsAsInternalError() {
        val duplicatedRequestKey = snapshot(2L).copy(requestKey = snapshot(1L).requestKey)
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY))
            .thenReturn(storedRun(listOf(snapshot(1L), duplicatedRequestKey)))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("기존 snapshot의 canonical requestKey가 깨졌으면 저장 일관성 오류로 거부한다")
    fun create_existingRunWithInvalidCanonicalKey_rejectsAsInternalError() {
        val invalidSnapshot = snapshot(1L).copy(requestKey = "invalid")
        `when`(runTargetPort.findRunByKey(COLLECTION_RUN_KEY)).thenReturn(storedRun(listOf(invalidSnapshot)))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun assertError(expected: GlobalErrorCode) {
        assertThatThrownBy { service.create(command()) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(expected)
            }
    }

    private fun command(
        collectionRunKey: String = "  $COLLECTION_RUN_KEY  ",
        windowStart: OffsetDateTime = WINDOW_START,
        windowEnd: OffsetDateTime = WINDOW_END,
        limit: Int = 100,
    ) = BidNoticeBaseAmountRecheckRunCreateCommand(
        collectionRunKey = collectionRunKey,
        windowStart = windowStart,
        windowEnd = windowEnd,
        limit = limit,
    )

    private fun BidNoticeBaseAmountCollectionRunTargetRecord.toExpectedTarget() =
        kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunTarget(
            bidNoticeId = bidNoticeId,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            targetType = targetType,
            businessType = businessType,
            nextCheckAt = selectedNextCheckAt,
            requestKey = requestKey,
        )

    private fun target(id: Long) =
        BidNoticeBaseAmountCollectionTargetReadModel(
            bidNoticeId = id,
            bidNtceNo = "R26BK${id.toString().padStart(6, '0')}",
            bidNtceOrd = "00",
            recheckBaseDate = NOW.plusDays(1),
            nextCheckAt = NOW.minusMinutes(10),
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
        )

    private fun snapshot(id: Long) =
        BidNoticeBaseAmountCollectionRunTargetRecord(
            id = id,
            collectionRunId = 91L,
            bidNoticeId = id,
            bidNtceNo = "R26BK${id.toString().padStart(6, '0')}",
            bidNtceOrd = "00",
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            selectedNextCheckAt = NOW.minusMinutes(10),
            requestKey = "BASE_AMOUNT_RECHECK:91:BASE_AMOUNT:$id:2026-08-05T00:50:00Z",
        )

    private fun storedRun(targets: List<BidNoticeBaseAmountCollectionRunTargetRecord>) =
        BidNoticeBaseAmountCollectionRunRecord(
            collectionRunId = 91L,
            collectionRunKey = COLLECTION_RUN_KEY,
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
            runStatus = NaraCollectionRunStatus.RUNNING,
            operationStatus = NaraCollectionRunOperationStatus.PENDING,
            operationCount = 1,
            targets = targets,
        )

    private fun savedRun() =
        NaraCollectionRunSaveResult(
            collectionRunId = 91L,
            collectionRunKey = COLLECTION_RUN_KEY,
            status = NaraCollectionRunStatus.RUNNING,
            operations =
                listOf(
                    NaraCollectionRunOperationSaveResult(
                        operation = NaraCollectionRunOperation.BASE_AMOUNT,
                        status = NaraCollectionRunOperationStatus.PENDING,
                    ),
                ),
            duplicate = false,
        )

    @Suppress("UNCHECKED_CAST")
    private fun anyReadQuery(): BidNoticeBaseAmountCollectionTargetReadQuery =
        any(BidNoticeBaseAmountCollectionTargetReadQuery::class.java) ?: readQueryPlaceholder()

    @Suppress("UNCHECKED_CAST")
    private fun anySaveCommand(): NaraCollectionRunSaveCommand = any(NaraCollectionRunSaveCommand::class.java) ?: saveCommandPlaceholder()

    @Suppress("UNCHECKED_CAST")
    private fun anyInsertCommand(): BidNoticeBaseAmountCollectionRunTargetsInsertCommand =
        any(BidNoticeBaseAmountCollectionRunTargetsInsertCommand::class.java) ?: insertCommandPlaceholder()

    private fun readQueryPlaceholder() = BidNoticeBaseAmountCollectionTargetReadQuery(NOW, 1)

    private fun saveCommandPlaceholder() =
        NaraCollectionRunSaveCommand(
            collectionRunKey = "placeholder",
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = WINDOW_START,
            windowEnd = WINDOW_END,
            operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
            startedAt = NOW,
        )

    private fun insertCommandPlaceholder() =
        BidNoticeBaseAmountCollectionRunTargetsInsertCommand(
            collectionRunId = 0L,
            targets = emptyList(),
            createdAt = NOW,
        )

    private companion object {
        private const val COLLECTION_RUN_KEY = "base-amount-recheck:2026-08-05T01:00:00Z"
        private val NOW = OffsetDateTime.parse("2026-08-05T01:00:00Z")
        private val WINDOW_START = OffsetDateTime.parse("2026-08-05T00:55:00Z")
        private val WINDOW_END = OffsetDateTime.parse("2026-08-05T01:00:00Z")
    }
}
