package kr.co.mate.mate_api.application.service.bid.purchaseitem.job

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemSourcePayloadRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetRecord
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.NaraBidNoticePurchaseItemPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticePurchaseItemSourcePayloadJobHandlerTest {
    private val mapper = JsonMapper.builder().build()

    @Test
    @DisplayName("handler는 claim과 연결된 source를 읽어 target 기준으로 파싱한 준비 결과를 만든다")
    fun prepare_validSource_returnsTypedPreparedResult() {
        val sourcePort = mock(BidNoticePurchaseItemSourcePayloadPort::class.java)
        val collectionPort = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val finalizer = mock(BidNoticePurchaseItemSourcePayloadJobFinalizer::class.java)
        val source = source()
        `when`(sourcePort.findByProcessingJobId(JOB_ID)).thenReturn(source)
        `when`(collectionPort.findTargets(RUN_ID, BidType.GOODS)).thenReturn(listOf(target()))
        val handler = handler(sourcePort, collectionPort, finalizer)

        val prepared = handler.prepare(claim()) as BidNoticePurchaseItemPreparedResult

        assertThat(prepared.sourcePayloadId).isEqualTo(SOURCE_ID)
        assertThat(prepared.parsed.rows).hasSize(1)
        assertThat(prepared.payloadType).isEqualTo(NaraSourcePayloadType.PURCHASE_ITEM)
    }

    @Test
    @DisplayName("source가 없거나 claim 식별자 및 접수 itemCount가 다르면 영구 실패한다")
    fun prepare_missingOrMismatchedSource_rejectsPermanentFailure() {
        val sourcePort = mock(BidNoticePurchaseItemSourcePayloadPort::class.java)
        val collectionPort = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val handler = handler(sourcePort, collectionPort, mock())
        `when`(sourcePort.findByProcessingJobId(JOB_ID)).thenReturn(null)
        assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }

        `when`(sourcePort.findByProcessingJobId(JOB_ID)).thenReturn(source().copy(requestKey = "other"))
        assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }

        `when`(sourcePort.findByProcessingJobId(JOB_ID)).thenReturn(source().copy(itemCount = 2))
        `when`(collectionPort.findTargets(RUN_ID, BidType.GOODS)).thenReturn(listOf(target()))
        assertThrows<NaraSourcePayloadJobPermanentException> { handler.prepare(claim()) }
    }

    @Test
    @DisplayName("finalize는 PURCHASE_ITEM 준비 결과만 현재 claim과 함께 finalizer에 전달한다")
    fun finalize_typedResult_delegatesAndRejectsOtherType() {
        val finalizer = mock(BidNoticePurchaseItemSourcePayloadJobFinalizer::class.java)
        val handler = handler(mock(), mock(), finalizer)
        val prepared =
            BidNoticePurchaseItemPreparedResult(
                SOURCE_ID,
                0,
                kr.co.mate.mate_api.application.service.bid.purchaseitem.parser
                    .PurchaseItemParseResult(0, emptyList(), emptyList(), 0),
                null,
                AT,
            )
        `when`(finalizer.finalize(claim(), prepared)).thenReturn(true)

        assertThat(handler.finalize(claim(), prepared)).isTrue()
        verify(finalizer).finalize(claim(), prepared)

        val other =
            object : NaraSourcePayloadJobPreparedResult {
                override val payloadType = NaraSourcePayloadType.BASE_AMOUNT
            }
        assertThrows<NaraSourcePayloadJobPermanentException> { handler.finalize(claim(), other) }
    }

    private fun handler(
        source: BidNoticePurchaseItemSourcePayloadPort,
        collection: BidNoticePurchaseItemCollectionPort,
        finalizer: BidNoticePurchaseItemSourcePayloadJobFinalizer,
    ) = BidNoticePurchaseItemSourcePayloadJobHandler(
        source,
        collection,
        NaraBidNoticePurchaseItemPayloadParser(),
        finalizer,
        CLOCK,
    )

    private fun claim() =
        NaraSourcePayloadJobClaimResult(
            JOB_ID,
            NaraSourcePayloadType.PURCHASE_ITEM,
            REQUEST_KEY,
            TOKEN,
            NaraSourcePayloadJobStatus.PROCESSING,
            1,
            AT.minusMinutes(1),
            1,
            RUN_ID,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            1,
            BidType.GOODS,
        )

    private fun source() =
        PurchaseItemSourcePayloadRecord(
            SOURCE_ID,
            JOB_ID,
            REQUEST_KEY,
            "NARA",
            "operation",
            "INCREMENTAL",
            mapper.readTree("{}"),
            mapper.readTree(
                """{"response":{"body":{"items":{"item":{"bidNtceNo":"20260801","bidNtceOrd":"00","bidClsfcNo":"A","prdctSno":1}}}}}""",
            ),
            AT.minusMinutes(2),
            RUN_ID,
            BidType.GOODS,
            NaraBidNoticeQueryType.REGISTERED_AT,
            1,
            null,
            null,
            1,
            null,
        )

    private fun target() =
        PurchaseItemTargetRecord(
            81L,
            RUN_ID,
            91L,
            "20260801",
            "00",
            BidType.GOODS,
            "direct-key",
            BidNoticePurchaseItemTargetOutcome.PENDING,
            null,
        )

    private companion object {
        const val JOB_ID = 31L
        const val SOURCE_ID = 41L
        const val RUN_ID = 71L
        const val REQUEST_KEY = "purchase-window-1"
        val TOKEN: UUID = UUID.fromString("00000000-0000-0000-0000-000000000031")
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00Z")
        val CLOCK: Clock = Clock.fixed(AT.toInstant(), ZoneOffset.UTC)
    }
}
