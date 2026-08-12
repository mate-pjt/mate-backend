package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueGroup
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDueState
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckRunRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckSnapshotInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeResultRecheckRunServiceTest {
    private val collectionRunPort = mock(NaraCollectionRunPort::class.java)
    private val recheckRunPort = mock(BidNoticeResultRecheckRunPort::class.java)
    private val service =
        BidNoticeResultRecheckRunService(
            collectionRunPort,
            recheckRunPort,
            Clock.fixed(Instant.parse("2026-08-12T00:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    @DisplayName("동일 collectionRunKey와 동일 snapshot 계약은 멱등 응답한다")
    fun create_existingSameSnapshot_returnsDuplicate() {
        val command = command()
        `when`(recheckRunPort.findRunByKey("recheck-key")).thenReturn(existingRecord())

        val result = service.create(command.copy(collectionRunKey = " recheck-key "))

        assertThat(result.duplicate).isTrue()
        assertThat(result.selectedTargetCount).isEqualTo(1)
        assertThat(result.selectedRecheckStateCount).isEqualTo(2)
        assertThat(result.targets.single().sourceOperation)
            .isEqualTo(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK)
    }

    @Test
    @DisplayName("동일 collectionRunKey의 window가 다르면 C007이다")
    fun create_existingKeyWithDifferentWindow_throwsResourceConflict() {
        `when`(recheckRunPort.findRunByKey("recheck-key")).thenReturn(existingRecord())

        val exception = assertThrows<MateException> { service.create(command().copy(windowEnd = END.plusMinutes(1))) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("기존 Run에 recheck marker가 없으면 C006이다")
    fun create_existingKeyWithoutMarker_throwsInternalServerError() {
        `when`(recheckRunPort.findRunByKey("recheck-key")).thenReturn(existingRecord().copy(selectedTargetCount = null))

        val exception = assertThrows<MateException> { service.create(command()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("limit은 1과 100만 경계에 포함하고 0과 101은 거부한다")
    fun create_limitOutsideBoundary_throwsInvalidInput() {
        listOf(0, 101).forEach { invalid ->
            val exception = assertThrows<MateException> { service.create(command().copy(limit = invalid)) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    @Test
    fun `신규 Run은 due 공고를 업종별 요약 operation target으로 저장한다`() {
        val groups =
            listOf(
                due(5, BidType.CONSTRUCTION),
                due(6, BidType.GOODS),
                due(7, BidType.SERVICE),
            )
        val run = savedRun(duplicate = false)
        val targets =
            groups.mapIndexed { index, group ->
                target(
                    targetId = 20L + index,
                    noticeId = group.bidNoticeId,
                    businessType = group.businessType,
                    operation =
                        when (group.businessType) {
                            BidType.CONSTRUCTION -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
                            BidType.GOODS -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG
                            BidType.SERVICE -> BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC
                        },
                )
            }
        `when`(recheckRunPort.lockAndFindDueGroups(NOW, 100)).thenReturn(groups)
        `when`(collectionRunPort.saveIfAbsent(saveCommand())).thenReturn(run)
        `when`(
            recheckRunPort.insertSnapshot(
                BidNoticeResultRecheckSnapshotInsertCommand(
                    10,
                    100,
                    groups.mapIndexed { index, group ->
                        val record = targets[index]
                        kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckTargetInsertItem(
                            group,
                            record.sourceOperation,
                            record.requestKey,
                        )
                    },
                    NOW,
                ),
            ),
        ).thenReturn(targets)

        val result = service.create(command())

        assertThat(result.duplicate).isFalse()
        assertThat(result.selectedTargetCount).isEqualTo(3)
        assertThat(result.selectedRecheckStateCount).isEqualTo(3)
        assertThat(result.targets.map { it.sourceOperation }).containsExactly(
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC,
        )
        verify(collectionRunPort).lockCollectionRunKey("recheck-key")
    }

    @Test
    fun `Run 저장 경쟁에서 duplicate가 되면 저장된 snapshot을 다시 읽어 멱등 응답한다`() {
        `when`(recheckRunPort.lockAndFindDueGroups(NOW, 100)).thenReturn(emptyList())
        `when`(collectionRunPort.saveIfAbsent(saveCommand())).thenReturn(savedRun(duplicate = true))
        `when`(recheckRunPort.findRunByKey("recheck-key")).thenReturn(null, existingRecord())

        val result = service.create(command())

        assertThat(result.duplicate).isTrue()
        assertThat(result.collectionRunId).isEqualTo(10)
    }

    @Test
    fun `입력 key와 window 경계를 검증한다`() {
        listOf(
            command().copy(collectionRunKey = " "),
            command().copy(collectionRunKey = "x".repeat(251)),
            command().copy(windowStart = END.plusSeconds(1)),
        ).forEach { invalid ->
            assertThat(assertThrows<MateException> { service.create(invalid) }.errorCode)
                .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }

    @Test
    fun `기존 Run의 삭제 mode operation marker count 및 target 불변식 위반은 C007 또는 C006이다`() {
        val conflicts =
            listOf(
                existingRecord().copy(deletedAt = NOW),
                existingRecord().copy(collectionMode = NaraCollectionMode.BACKFILL),
                existingRecord().copy(operationCount = 2),
                existingRecord().copy(requestedLimit = 99),
            )
        conflicts.forEach { record ->
            `when`(recheckRunPort.findRunByKey("recheck-key")).thenReturn(record)
            assertThat(assertThrows<MateException> { service.create(command()) }.errorCode)
                .isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        }

        listOf(
            existingRecord().copy(selectedRecheckStateCount = null),
            existingRecord().copy(selectedTargetCount = 2),
            existingRecord().copy(selectedRecheckStateCount = 1),
            existingRecord().copy(targets = listOf(existingRecord().targets.single().copy(reservedStateCount = 0))),
        ).forEach { record ->
            `when`(recheckRunPort.findRunByKey("recheck-key")).thenReturn(record)
            assertThat(assertThrows<MateException> { service.create(command()) }.errorCode)
                .isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    private fun command() = BidNoticeResultRecheckRunCreateCommand("recheck-key", START, END, 100)

    private fun existingRecord(): BidNoticeResultRecheckRunRecord {
        val requestKey =
            BidNoticeResultRecheckRequestKey.create(
                10,
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
                5,
                BidNoticeResultRecheckPhase.OPENING_RESULT,
                NEXT,
            )
        val target =
            BidNoticeResultRecheckTargetRecord(
                20,
                10,
                5,
                "R26BK00000001",
                "000",
                BidType.CONSTRUCTION,
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
                BidNoticeResultRecheckPhase.OPENING_RESULT,
                START,
                NEXT,
                requestKey,
                2,
            )
        return BidNoticeResultRecheckRunRecord(
            10,
            "recheck-key",
            NaraCollectionMode.INCREMENTAL,
            START,
            END,
            NaraCollectionRunStatus.RUNNING,
            null,
            NaraCollectionRunOperationStatus.PENDING,
            1,
            100,
            1,
            2,
            listOf(target),
        )
    }

    private fun due(
        noticeId: Long,
        businessType: BidType,
    ) = BidNoticeResultDueGroup(
        noticeId,
        "R26BK$noticeId",
        "000",
        businessType,
        BidNoticeResultRecheckPhase.OPENING_RESULT,
        NEXT,
        START,
        listOf(BidNoticeResultDueState(noticeId, BidNoticeResultRecheckPhase.OPENING_RESULT, NEXT, START)),
        emptyList(),
    )

    private fun target(
        targetId: Long,
        noticeId: Long,
        businessType: BidType,
        operation: BidNoticeResultSourceOperation,
    ) = BidNoticeResultRecheckTargetRecord(
        targetId,
        10,
        noticeId,
        "R26BK$noticeId",
        "000",
        businessType,
        operation,
        BidNoticeResultRecheckPhase.OPENING_RESULT,
        START,
        NEXT,
        BidNoticeResultRecheckRequestKey.create(10, operation, noticeId, BidNoticeResultRecheckPhase.OPENING_RESULT, NEXT),
        1,
    )

    private fun savedRun(duplicate: Boolean) =
        NaraCollectionRunSaveResult(
            10,
            "recheck-key",
            NaraCollectionRunStatus.RUNNING,
            listOf(NaraCollectionRunOperationSaveResult(NaraCollectionRunOperation.BID_RESULT, NaraCollectionRunOperationStatus.PENDING)),
            duplicate,
        )

    private fun saveCommand() =
        NaraCollectionRunSaveCommand(
            "recheck-key",
            NaraCollectionMode.INCREMENTAL,
            START,
            END,
            listOf(NaraCollectionRunOperation.BID_RESULT),
            NOW,
        )

    private companion object {
        val START: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val END: OffsetDateTime = OffsetDateTime.parse("2026-08-12T01:00:00Z")
        val NEXT: OffsetDateTime = OffsetDateTime.parse("2026-08-12T02:00:00Z")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
    }
}
