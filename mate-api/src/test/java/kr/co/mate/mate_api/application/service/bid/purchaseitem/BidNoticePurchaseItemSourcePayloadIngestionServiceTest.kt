package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemDirectPageCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticePurchaseItemSourcePayloadIngestionServiceTest {
    private val mapper = JsonMapper.builder().build()

    @Test
    @DisplayName("신규 window 원문은 itemCount가 같은 Job과 source를 저장하고 commit 이벤트를 발행한다")
    fun ingest_newWindow_savesConsistentJobAndSource() {
        val fixture = Fixture()
        val command = windowCommand()
        val expectedJob = jobCommand(command, NaraBidNoticeQueryType.REGISTERED_AT, 2)
        val expectedSource = sourceCommand(command, 31L, NaraBidNoticeQueryType.REGISTERED_AT, 2)
        `when`(fixture.job.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(null)
        `when`(fixture.job.insertIfAbsent(expectedJob)).thenReturn(jobResult(command, 2))
        `when`(fixture.source.insert(expectedSource)).thenReturn(sourceRecord(command, 31L, 2))

        val result = fixture.service.ingest(command)

        assertThat(result.sourcePayloadId).isEqualTo(41L)
        assertThat(result.duplicate).isFalse()
        assertThat(fixture.events).hasSize(1)
    }

    @Test
    @DisplayName("같은 논리 요청은 payload와 fetchedAt이 달라도 저장된 식별 계약이 같으면 기존 결과를 반환한다")
    fun ingest_logicalDuplicate_returnsExistingWithoutSecondWrite() {
        val fixture = Fixture()
        val command = windowCommand().copy(payloadJson = mapper.readTree("""{"new":true}"""), fetchedAt = AT.plusHours(1))
        val job = jobResult(command, 2).copy(duplicate = true)
        `when`(fixture.job.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(job)
        `when`(fixture.source.findByProcessingJobId(job.jobId)).thenReturn(sourceRecord(command, job.jobId, 2))

        val result = fixture.service.ingest(command)

        assertThat(result.duplicate).isTrue()
        assertThat(fixture.events).isEmpty()
        verify(fixture.job, never()).insertIfAbsent(jobCommand(command, NaraBidNoticeQueryType.REGISTERED_AT, 2))
    }

    @Test
    @DisplayName("수동 direct 원문은 현재 request token과 canonical page key를 확인한 뒤 target page를 접수한다")
    fun ingest_manualDirect_fencesTokenAndAcceptsCanonicalPage() {
        val fixture = Fixture()
        val command = directCommand()
        val manual = manualRecord()
        val direct = directPage(command)
        `when`(fixture.manual.findByIdForUpdate(REQUEST_ID)).thenReturn(manual)
        `when`(fixture.collection.acceptDirectPage(direct)).thenReturn(target())
        `when`(fixture.job.findByRequestKeyIncludingDeleted(command.requestKey)).thenReturn(null)
        `when`(fixture.job.insertIfAbsent(jobCommand(command, NaraBidNoticeQueryType.BID_NOTICE_NO, 1)))
            .thenReturn(jobResult(command, 1))
        `when`(fixture.source.insert(sourceCommand(command, 31L, NaraBidNoticeQueryType.BID_NOTICE_NO, 1)))
            .thenReturn(sourceRecord(command, 31L, 1))

        assertThat(fixture.service.ingest(command).duplicate).isFalse()
        inOrder(fixture.manual, fixture.operation, fixture.collection).apply {
            verify(fixture.manual).findByIdForUpdate(REQUEST_ID)
            verify(fixture.operation).lockForPayloadIngestion(RUN_ID, NaraCollectionRunOperation.PURCHASE_ITEM)
            verify(fixture.collection).acceptDirectPage(direct)
        }
    }

    @Test
    @DisplayName("수동 token 불일치와 terminal operation은 Job 또는 source 저장 전에 거부된다")
    fun ingest_invalidOwnershipOrOperation_rejectsBeforePersistence() {
        val stale = Fixture()
        `when`(stale.manual.findByIdForUpdate(REQUEST_ID)).thenReturn(manualRecord().copy(processingToken = UUID.randomUUID()))
        assertError(GlobalErrorCode.RESOURCE_CONFLICT) { stale.service.ingest(directCommand()) }

        val terminal = Fixture(NaraCollectionRunOperationStatus.COMPLETED)
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { terminal.service.ingest(windowCommand()) }
        assertThat(stale.events).isEmpty()
        assertThat(terminal.events).isEmpty()
    }

    private inner class Fixture(
        status: NaraCollectionRunOperationStatus = NaraCollectionRunOperationStatus.RUNNING,
    ) {
        val collection = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val source = mock(BidNoticePurchaseItemSourcePayloadPort::class.java)
        val job = mock(NaraSourcePayloadProcessingJobPort::class.java)
        val operation = mock(NaraCollectionRunOperationAcceptancePort::class.java)
        val events = mutableListOf<Any>()
        val service =
            BidNoticePurchaseItemSourcePayloadIngestionService(
                operation,
                collection,
                manual,
                source,
                job,
                ApplicationEventPublisher { event -> events += event },
                CLOCK,
                kr.co.mate.mate_api.application.service.bid.collectionrange
                    .ingestionOnlyFence(),
            )

        init {
            `when`(operation.lockForPayloadIngestion(RUN_ID, NaraCollectionRunOperation.PURCHASE_ITEM)).thenReturn(status)
        }
    }

    private fun windowCommand() =
        BidNoticePurchaseItemSourcePayloadIngestCommand(
            "NARA",
            BidNoticePurchaseItemSourceOperation.GOODS,
            NaraCollectionMode.INCREMENTAL,
            "purchase-window-1",
            mapper.readTree("""{"inqryDiv":"1","pageNo":"1"}"""),
            mapper.readTree("""{"response":{"body":{"items":{"item":[{},{}]}}}}"""),
            AT.minusMinutes(1),
            RUN_ID,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            null,
            null,
            null,
            null,
        )

    private fun directCommand(): BidNoticePurchaseItemSourcePayloadIngestCommand {
        val seed = BidNoticePurchaseItemRequestKey.seed(RUN_ID, NOTICE_ID, BidType.GOODS)
        return windowCommand().copy(
            collectionMode = NaraCollectionMode.MANUAL_REPAIR,
            requestKey = BidNoticePurchaseItemRequestKey.page(seed, 1),
            requestParams = mapper.readTree("""{"inqryDiv":"2","pageNo":"1"}"""),
            payloadJson = mapper.readTree("""{"response":{"body":{"items":{"item":{}}}}}"""),
            collectionTargetId = TARGET_ID,
            targetPageCount = 1,
            manualCollectionRequestId = REQUEST_ID,
            manualProcessingToken = TOKEN,
        )
    }

    private fun jobCommand(
        command: BidNoticePurchaseItemSourcePayloadIngestCommand,
        queryType: NaraBidNoticeQueryType,
        itemCount: Int,
    ) = NaraSourcePayloadJobInsertCommand(
        NaraSourcePayloadType.PURCHASE_ITEM,
        command.requestKey,
        RUN_ID,
        NaraCollectionRunOperation.PURCHASE_ITEM,
        queryType,
        1,
        itemCount,
        AT,
        BidType.GOODS,
    )

    private fun sourceCommand(
        command: BidNoticePurchaseItemSourcePayloadIngestCommand,
        jobId: Long,
        queryType: NaraBidNoticeQueryType,
        itemCount: Int,
    ) = PurchaseItemSourcePayloadInsertCommand(
        jobId,
        command.requestKey,
        command.source,
        command.operation.apiOperation,
        command.collectionMode.name,
        command.requestParams,
        command.payloadJson,
        command.fetchedAt,
        RUN_ID,
        BidType.GOODS,
        queryType,
        1,
        command.collectionTargetId,
        command.targetPageCount,
        itemCount,
        AT,
        command.manualCollectionRequestId,
    )

    private fun jobResult(
        command: BidNoticePurchaseItemSourcePayloadIngestCommand,
        itemCount: Int,
    ) = NaraSourcePayloadJobInsertResult(
        31L,
        NaraSourcePayloadType.PURCHASE_ITEM,
        command.requestKey,
        NaraSourcePayloadJobStatus.RECEIVED,
        itemCount,
        0,
        0,
        0,
        false,
        null,
        RUN_ID,
        NaraCollectionRunOperation.PURCHASE_ITEM,
        if (command.collectionTargetId == null) NaraBidNoticeQueryType.REGISTERED_AT else NaraBidNoticeQueryType.BID_NOTICE_NO,
        1,
        BidType.GOODS,
    )

    private fun sourceRecord(
        command: BidNoticePurchaseItemSourcePayloadIngestCommand,
        jobId: Long,
        itemCount: Int,
    ) = PurchaseItemSourcePayloadRecord(
        41L,
        jobId,
        command.requestKey,
        "NARA",
        command.operation.apiOperation,
        command.collectionMode.name,
        command.requestParams,
        command.payloadJson,
        command.fetchedAt,
        RUN_ID,
        BidType.GOODS,
        if (command.collectionTargetId == null) NaraBidNoticeQueryType.REGISTERED_AT else NaraBidNoticeQueryType.BID_NOTICE_NO,
        1,
        command.collectionTargetId,
        command.targetPageCount,
        itemCount,
        command.manualCollectionRequestId,
    )

    private fun directPage(command: BidNoticePurchaseItemSourcePayloadIngestCommand) =
        PurchaseItemDirectPageCommand(RUN_ID, TARGET_ID, BidType.GOODS, command.requestKey, 1, 1, AT)

    private fun target() =
        PurchaseItemTargetRecord(
            TARGET_ID,
            RUN_ID,
            NOTICE_ID,
            "20260801",
            "00",
            BidType.GOODS,
            BidNoticePurchaseItemRequestKey.seed(RUN_ID, NOTICE_ID, BidType.GOODS),
            BidNoticePurchaseItemTargetOutcome.PENDING,
            1,
        )

    private fun manualRecord() =
        PurchaseItemManualCollectionRecord(
            REQUEST_ID,
            UUID.randomUUID(),
            "manual-key",
            NOTICE_ID,
            "20260801",
            "00",
            BidType.GOODS,
            BidNoticePurchaseItemManualCollectionStatus.PROCESSING,
            RUN_ID,
            TARGET_ID,
            BidNoticePurchaseItemRequestKey.seed(RUN_ID, NOTICE_ID, BidType.GOODS),
            TOKEN,
            AT.minusHours(1),
            null,
            null,
            null,
            AT.minusHours(2),
            requestedByPrincipal = "test-operator",
            requestedByOperatorId = null,
        )

    private fun assertError(
        errorCode: GlobalErrorCode,
        block: () -> Unit,
    ) {
        val exception = assertThrows<MateException>(block)
        assertThat(exception.errorCode).isEqualTo(errorCode)
    }

    private companion object {
        const val RUN_ID = 71L
        const val TARGET_ID = 81L
        const val NOTICE_ID = 91L
        const val REQUEST_ID = 101L
        val TOKEN: UUID = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00Z")
        val CLOCK: Clock = Clock.fixed(AT.toInstant(), ZoneOffset.UTC)
    }
}
