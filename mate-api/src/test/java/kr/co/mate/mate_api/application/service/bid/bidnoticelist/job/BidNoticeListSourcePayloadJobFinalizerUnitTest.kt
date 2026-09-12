package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckLifecyclePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeBusinessTypeConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeReannouncementHistoryConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeUpsertResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseFailure
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventRecordingService
import kr.co.mate.mate_api.application.service.bid.toUpsertCommands
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteContext
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobWriteGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeListSourcePayloadJobFinalizerUnitTest {
    private val bidNoticePort = mock(BidNoticePersistencePort::class.java)
    private val attachmentPort = mock(BidNoticeAttachmentPersistencePort::class.java)
    private val constructionCapabilityLimitPort = mock(BidNoticeConstructionCapabilityLimitPersistencePort::class.java)
    private val failurePort = mock(BidNoticeListSourcePayloadFailurePort::class.java)
    private val collectionRunNoticePort = mock(NaraCollectionRunNoticePort::class.java)
    private val processingJobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val recheckLifecyclePort = mock(BidNoticeResultRecheckLifecyclePort::class.java)
    private val alertEventRecordingService = mock(BidNoticeAlertEventRecordingService::class.java)
    private val guard =
        mock(NaraSourcePayloadJobWriteGuard::class.java) {
            when (it.method.name) {
                "beginOwned" -> mock(NaraSourcePayloadJobWriteContext.Legacy::class.java)
                "verifyLockedClaim" -> it.arguments[1]
                else -> null
            }
        }
    private val finalizer =
        BidNoticeListSourcePayloadJobFinalizer(
            bidNoticePort,
            attachmentPort,
            constructionCapabilityLimitPort,
            failurePort,
            collectionRunNoticePort,
            processingJobPort,
            recheckLifecyclePort,
            alertEventRecordingService,
            guard,
        )
    private val jsonMapper = JsonMapper.builder().build()
    private val claim = claim()

    init {
        doAnswer { invocation ->
            val commands =
                @Suppress("UNCHECKED_CAST")
                (invocation.arguments[0] as List<kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand>)
            BidNoticeUpsertResult(
                insertedCount = commands.size,
                updatedCount = 0,
                activeNoticeKeys = commands.map { it.key }.toSet(),
                appliedNoticeKeys = commands.map { it.key }.toSet(),
            )
        }.`when`(bidNoticePort).upsertAll(org.mockito.ArgumentMatchers.anyList())
    }

    @Test
    @DisplayName("정상 item만 있으면 공고 목록 Job을 PROCESSED로 완료한다")
    fun finalize_allItemsSucceeded_completesProcessed() {
        val result = pageResult(parsedItems = listOf(parsedItem(0)), itemFailures = emptyList())
        stubClaimAndCompletion(result)

        assertThat(finalizer.finalize(claim, result)).isTrue()

        val command = verifyCompletion(result)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(command.itemCount).isEqualTo(1)
        assertThat(command.succeededItemCount).isEqualTo(1)
        assertThat(command.failedItemCount).isZero()
        inOrder(alertEventRecordingService, bidNoticePort).also { order ->
            order.verify(alertEventRecordingService).prepareForNoticeUpsert(result.upsertCommands)
            order.verify(bidNoticePort).upsertAll(result.upsertCommands)
        }
        verify(failurePort).saveFailures(emptyList())
    }

    @Test
    @DisplayName("정상과 실패 item이 섞이면 공고를 보존하고 PARTIALLY_PROCESSED로 완료한다")
    fun finalize_mixedItems_completesPartiallyProcessed() {
        val result = pageResult(parsedItems = listOf(parsedItem(0)), itemFailures = listOf(parseFailure(1)))
        stubClaimAndCompletion(result)

        finalizer.finalize(claim, result)

        val command = verifyCompletion(result)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
        assertThat(command.succeededItemCount).isEqualTo(1)
        assertThat(command.failedItemCount).isEqualTo(1)
        verify(failurePort).saveFailures(
            listOf(
                BidNoticeListSourcePayloadFailureSaveCommand(
                    sourcePayloadId = 11L,
                    itemIndex = 1,
                    sourceItemKey = "failed-1",
                    errorCode = NaraBidNoticeListParseErrorCode.ITEM_NOT_OBJECT.name,
                    errorField = null,
                    errorMessage = "invalid item",
                    rawItemJson = jsonMapper.readTree("{}"),
                ),
            ),
        )
    }

    @Test
    @DisplayName("정상 item이 없으면 공고 목록 Job을 FAILED로 완료한다")
    fun finalize_allItemsFailed_completesFailed() {
        val result = pageResult(parsedItems = emptyList(), itemFailures = listOf(parseFailure(0), parseFailure(1)))
        stubClaimAndCompletion(result)

        finalizer.finalize(claim, result)

        val command = verifyCompletion(result)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.FAILED)
        assertThat(command.succeededItemCount).isZero()
        assertThat(command.failedItemCount).isEqualTo(2)
        verifyNoInteractions(alertEventRecordingService)
    }

    @Test
    @DisplayName("stale token worker는 공고·실패·Job 상태를 변경하지 않는다")
    fun finalize_staleToken_skipsAllWrites() {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(null)

        assertThat(finalizer.finalize(claim, pageResult(listOf(parsedItem(0)), emptyList()))).isFalse()

        verifyNoInteractions(bidNoticePort, attachmentPort, constructionCapabilityLimitPort, failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("원문 item 수와 성공·실패 합계가 다르면 저장 전에 영구 실패한다")
    fun finalize_itemCountMismatch_rejectsBeforeWrites() {
        val result = pageResult(listOf(parsedItem(0)), emptyList()).copy(itemCount = 2)
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)

        assertThatThrownBy {
            finalizer.finalize(claim, result)
        }.isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verifyNoInteractions(bidNoticePort, attachmentPort, constructionCapabilityLimitPort, failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("준비 결과에 같은 공고 key가 중복되면 DB가 임의 선택하기 전에 영구 실패한다")
    fun finalize_duplicatePreparedCommandKeys_rejectsBeforeWrites() {
        val parsedItems = listOf(parsedItem(0), parsedItem(1))
        val duplicateCommand = listOf(parsedItems.first()).toUpsertCommands().single()
        val result =
            pageResult(parsedItems, emptyList()).copy(
                upsertCommands = listOf(duplicateCommand, duplicateCommand.copy(noticeName = "다른 내용")),
            )
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)

        assertThatThrownBy {
            finalizer.finalize(claim, result)
        }.isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verifyNoInteractions(bidNoticePort, attachmentPort, constructionCapabilityLimitPort, failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("DB 처리 건수가 저장 대상 수와 다르면 Job 성공으로 확정하지 않는다")
    fun finalize_upsertResultCountMismatch_rejectsCompletion() {
        val result = pageResult(listOf(parsedItem(0)), emptyList())
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doReturn(BidNoticeUpsertResult.EMPTY).`when`(bidNoticePort).upsertAll(result.upsertCommands)

        assertThatThrownBy {
            finalizer.finalize(claim, result)
        }.isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        verifyNoInteractions(failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("기존 공고와 업무 유형이 충돌하면 Job 성공으로 숨기지 않고 영구 실패한다")
    fun finalize_businessTypeConflict_throwsPermanentExceptionBeforeCompletion() {
        val result = pageResult(listOf(parsedItem(0)), emptyList())
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doThrow(BidNoticeBusinessTypeConflictException("persisted=CONSTRUCTION, incoming=GOODS"))
            .`when`(bidNoticePort)
            .upsertAll(result.upsertCommands)

        assertThatThrownBy { finalizer.finalize(claim, result) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("업무 유형", "sourcePayloadId=${result.sourcePayloadId}")

        verifyNoInteractions(failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("새 이전 공고번호가 이미 연결된 이력과 충돌하면 Job 성공으로 숨기지 않고 영구 실패한다")
    fun finalize_reannouncementHistoryConflict_throwsPermanentExceptionBeforeCompletion() {
        val result = pageResult(listOf(parsedItem(0)), emptyList())
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doThrow(BidNoticeReannouncementHistoryConflictException("linked=P1, incoming=P2"))
            .`when`(bidNoticePort)
            .upsertAll(result.upsertCommands)

        assertThatThrownBy { finalizer.finalize(claim, result) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("이전 공고번호", "sourcePayloadId=${result.sourcePayloadId}")

        verifyNoInteractions(failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("수집 실행에는 DB가 반환한 활성 공고 key만 연결한다")
    fun finalize_collectionRun_recordsOnlyActiveNoticeKeys() {
        val parsedItems = listOf(parsedItem(0), parsedItem(1))
        val result =
            pageResult(parsedItems, emptyList()).copy(
                collectionRunId = 101L,
                collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
            )
        val activeKey = result.upsertCommands.last().key
        val actual = claim.copy(collectionRunId = 101L, collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST)
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(actual)
        doReturn(
            BidNoticeUpsertResult(
                insertedCount = 1,
                updatedCount = 0,
                unchangedCount = 1,
                activeNoticeKeys = setOf(activeKey),
                appliedNoticeKeys = setOf(activeKey),
            ),
        ).`when`(bidNoticePort).upsertAll(result.upsertCommands)
        doReturn(true).`when`(processingJobPort).complete(completionCommand(result))

        assertThat(finalizer.finalize(claim, result)).isTrue()

        verify(collectionRunNoticePort).recordNotices(
            NaraCollectionRunNoticeRecordCommand(
                collectionRunId = 101L,
                sourcePayloadId = result.sourcePayloadId,
                noticeKeys = listOf(activeKey),
            ),
        )
    }

    @Test
    @DisplayName("실제 insert·update된 공고의 첨부파일만 전체 교체한다")
    fun finalize_appliedNotices_replacesOnlyTheirAttachments() {
        val result = pageResult(listOf(parsedItem(0), parsedItem(1), parsedItem(2)), emptyList())
        val appliedKeys = setOf(result.upsertCommands[0].key, result.upsertCommands[2].key)
        val replacements =
            result.attachmentReplacements.mapIndexed { index, replacement ->
                replacement.copy(
                    attachments =
                        listOf(
                            BidNoticeAttachmentReplaceCommand.Item(
                                fileOrder = index + 1,
                                fileName = "attachment-$index.pdf",
                                fileUrl = "https://www.g2b.go.kr/file-$index",
                            ),
                        ),
                )
            }
        val prepared = result.copy(attachmentReplacements = replacements)
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doReturn(
            BidNoticeUpsertResult(
                insertedCount = 1,
                updatedCount = 1,
                unchangedCount = 1,
                activeNoticeKeys = result.upsertCommands.map { it.key }.toSet(),
                appliedNoticeKeys = appliedKeys,
            ),
        ).`when`(bidNoticePort).upsertAll(prepared.upsertCommands)
        doReturn(true).`when`(processingJobPort).complete(completionCommand(prepared))

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        verify(attachmentPort).replaceAll(replacements.filter { it.noticeKey in appliedKeys })
        verify(constructionCapabilityLimitPort).replaceAll(
            prepared.sourcePayloadId,
            prepared.processedAt,
            prepared.constructionCapabilityLimitReplacements.filter { it.noticeKey in appliedKeys },
        )
        verify(alertEventRecordingService).prepareForNoticeUpsert(prepared.upsertCommands)
        verify(alertEventRecordingService).recordAppliedNotices(prepared.upsertCommands, appliedKeys, prepared.processedAt)
    }

    @Test
    @DisplayName("같거나 오래된 공고만 있으면 기존 첨부파일을 교체하지 않는다")
    fun finalize_unchangedNotice_doesNotReplaceAttachments() {
        val result = pageResult(listOf(parsedItem(0)), emptyList())
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doReturn(
            BidNoticeUpsertResult(
                insertedCount = 0,
                updatedCount = 0,
                unchangedCount = 1,
                activeNoticeKeys = setOf(result.upsertCommands.single().key),
                appliedNoticeKeys = emptySet(),
            ),
        ).`when`(bidNoticePort).upsertAll(result.upsertCommands)
        doReturn(true).`when`(processingJobPort).complete(completionCommand(result))

        assertThat(finalizer.finalize(claim, result)).isTrue()

        verify(attachmentPort).replaceAll(emptyList())
        verify(constructionCapabilityLimitPort).replaceAll(result.sourcePayloadId, result.processedAt, emptyList())
        verify(alertEventRecordingService).prepareForNoticeUpsert(result.upsertCommands)
        verifyNoMoreInteractions(alertEventRecordingService)
    }

    @Test
    @DisplayName("DB 반영 key에 준비하지 않은 공고가 있으면 첨부파일과 완료를 저장하지 않는다")
    fun finalize_unknownAppliedKey_rejectsBeforeAttachmentAndCompletion() {
        val result = pageResult(listOf(parsedItem(0)), emptyList())
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doReturn(
            BidNoticeUpsertResult(
                insertedCount = 1,
                updatedCount = 0,
                activeNoticeKeys = setOf(result.upsertCommands.single().key),
                appliedNoticeKeys = setOf(BidNoticeSourceKey("UNKNOWN", "00")),
            ),
        ).`when`(bidNoticePort).upsertAll(result.upsertCommands)

        assertThatThrownBy { finalizer.finalize(claim, result) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("준비되지 않은 공고")

        verifyNoInteractions(attachmentPort, failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("DB 반영 key와 첨부파일 교체 대상이 다르면 완료하지 않는다")
    fun finalize_missingAppliedAttachmentReplacement_rejectsBeforeAttachmentAndCompletion() {
        val result = pageResult(listOf(parsedItem(0), parsedItem(1)), emptyList())
        val prepared = result.copy(attachmentReplacements = listOf(result.attachmentReplacements.first()))
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("준비된 공고와 sibling 교체 대상 key")

        verifyNoInteractions(bidNoticePort, attachmentPort, constructionCapabilityLimitPort, failurePort, collectionRunNoticePort)
    }

    @Test
    @DisplayName("DB 쓰기 전에 시공능력 제한 replacement key가 공고 key와 정확히 일치해야 한다")
    fun finalize_missingCapabilityReplacement_rejectsBeforeWrites() {
        val result = pageResult(listOf(parsedItem(0), parsedItem(1)), emptyList())
        val prepared =
            result.copy(
                constructionCapabilityLimitReplacements = listOf(result.constructionCapabilityLimitReplacements.first()),
            )
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("sibling 교체 대상 key")

        verifyNoInteractions(bidNoticePort, attachmentPort, constructionCapabilityLimitPort, failurePort, collectionRunNoticePort)
    }

    private fun stubClaimAndCompletion(result: BidNoticeListSourcePayloadPreparedResult.Page) {
        `when`(processingJobPort.findClaimForUpdate(claim.jobId, claim.processingToken)).thenReturn(claim)
        doReturn(true).`when`(processingJobPort).complete(
            kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand(
                jobId = claim.jobId,
                processingToken = claim.processingToken,
                status =
                    when {
                        result.parseResult.itemFailures.isEmpty() -> NaraSourcePayloadJobStatus.PROCESSED
                        result.parseResult.parsedItems.isEmpty() -> NaraSourcePayloadJobStatus.FAILED
                        else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                    },
                itemCount = result.itemCount,
                succeededItemCount = result.parseResult.parsedItems.size,
                failedItemCount = result.parseResult.itemFailures.size,
                excludedItemCount = 0,
                completedAt = result.processedAt,
            ),
        )
    }

    private fun verifyCompletion(
        result: BidNoticeListSourcePayloadPreparedResult.Page,
    ): kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand {
        val expected = completionCommand(result)
        verify(processingJobPort).complete(expected)
        return expected
    }

    private fun completionCommand(result: BidNoticeListSourcePayloadPreparedResult.Page) =
        kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand(
            jobId = claim.jobId,
            processingToken = claim.processingToken,
            status =
                when {
                    result.parseResult.itemFailures.isEmpty() -> NaraSourcePayloadJobStatus.PROCESSED
                    result.parseResult.parsedItems.isEmpty() -> NaraSourcePayloadJobStatus.FAILED
                    else -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                },
            itemCount = result.itemCount,
            succeededItemCount = result.parseResult.parsedItems.size,
            failedItemCount = result.parseResult.itemFailures.size,
            excludedItemCount = 0,
            completedAt = result.processedAt,
        )

    private fun pageResult(
        parsedItems: List<NaraBidNoticeListParsedItem>,
        itemFailures: List<NaraBidNoticeListParseFailure>,
    ): BidNoticeListSourcePayloadPreparedResult.Page =
        BidNoticeListSourcePayloadPreparedResult.Page(
            sourcePayloadId = 11L,
            itemCount = parsedItems.size + itemFailures.size,
            processedAt = OffsetDateTime.parse("2026-07-15T09:00:01+09:00"),
            collectionRunId = null,
            collectionOperation = null,
            parseResult = NaraBidNoticeListParseResult(parsedItems, itemFailures),
            upsertCommands = parsedItems.toUpsertCommands(),
        )

    private fun parsedItem(index: Int) =
        NaraBidNoticeListParsedItem(
            itemIndex = index,
            bidNtceNo = "2026-$index",
            bidNtceOrd = "00",
            bidType = BidType.CONSTRUCTION,
            sourceVersionAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00").plusSeconds(index.toLong()),
            noticeName = "공고 $index",
            noticePublishedAt = OffsetDateTime.parse("2026-07-15T08:00:00+09:00").plusSeconds(index.toLong()),
            qualificationRegistrationDeadlineAt = null,
            contractMethod = ContractMethod.GENERAL,
            successfulBidMethod = null,
            status = BidNoticeStatus.NORMAL,
            noticeChangedAt = null,
            changeReason = null,
            sourceItemKey = "2026-$index-00",
            rawItemJson = jsonMapper.readTree("{\"bidNtceNm\":\"notice-$index\"}"),
        )

    private fun parseFailure(index: Int) =
        NaraBidNoticeListParseFailure(
            itemIndex = index,
            sourceItemKey = "failed-$index",
            errorCode = NaraBidNoticeListParseErrorCode.ITEM_NOT_OBJECT,
            errorField = null,
            errorMessage = "invalid item",
            rawItemJson = jsonMapper.readTree("{}"),
        )

    private fun claim() =
        NaraSourcePayloadJobClaimResult(
            jobId = 10L,
            payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
            requestKey = "request-key",
            processingToken = UUID.randomUUID(),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = OffsetDateTime.parse("2026-07-15T09:00:00+09:00"),
            itemCount = 1,
            collectionRunId = null,
            collectionOperation = null,
            pageNo = null,
        )
}
