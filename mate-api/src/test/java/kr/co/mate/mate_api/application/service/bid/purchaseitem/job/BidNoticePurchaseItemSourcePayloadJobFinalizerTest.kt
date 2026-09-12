package kr.co.mate.mate_api.application.service.bid.purchaseitem.job

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemFailure
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemFinalizeResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.PurchaseItemParseResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticePurchaseItemSourcePayloadJobFinalizerTest {
    private val sourcePort: BidNoticePurchaseItemSourcePayloadPort = mock(BidNoticePurchaseItemSourcePayloadPort::class.java)
    private val jobPort: NaraSourcePayloadProcessingJobPort = mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val finalizer =
        BidNoticePurchaseItemSourcePayloadJobFinalizer(
            sourcePort,
            jobPort,
            kr.co.mate.mate_api.application.service.nara.sourcepayloadjob
                .normalizationOnlyWriteGuard(),
        )
    private val token = UUID.fromString("00000000-0000-0000-0000-000000000061")
    private val at = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")
    private val claim =
        NaraSourcePayloadJobClaimResult(
            41L,
            NaraSourcePayloadType.PURCHASE_ITEM,
            "request-key",
            token,
            NaraSourcePayloadJobStatus.PROCESSING,
            1,
            at,
            2,
            7L,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            1,
            BidType.GOODS,
        )

    @Test
    @DisplayName("정상 해석된 PURCHASE_ITEM 페이지의 모든 item 실패는 PARTIALLY_PROCESSED로 완료한다")
    fun finalize_allItemsFailed_completesAsPartiallyProcessed() {
        val raw = JsonMapper.builder().build().readTree("{}")
        val prepared =
            BidNoticePurchaseItemPreparedResult(
                sourcePayloadId = 51L,
                sourceItemCount = 2,
                parsed =
                    PurchaseItemParseResult(
                        2,
                        emptyList(),
                        listOf(
                            PurchaseItemFailure(0, 11L, "INVALID", null, "invalid", raw),
                            PurchaseItemFailure(1, 11L, "INVALID", null, "invalid", raw),
                        ),
                        0,
                    ),
                directTargetId = 11L,
                processedAt = at,
            )
        val finalizeCommand =
            PurchaseItemFinalizeCommand(
                prepared.sourcePayloadId,
                prepared.processedAt,
                prepared.parsed.rows,
                prepared.parsed.failures,
                prepared.parsed.excludedCount,
                prepared.directTargetId,
            )
        val completeCommand =
            NaraSourcePayloadJobCompleteCommand(
                claim.jobId,
                token,
                NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                2,
                0,
                2,
                0,
                at,
            )
        `when`(jobPort.findClaimForUpdate(claim.jobId, token)).thenReturn(claim)
        `when`(sourcePort.finalize(finalizeCommand)).thenReturn(PurchaseItemFinalizeResult(0, 2, 0))
        `when`(jobPort.complete(completeCommand)).thenReturn(true)

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        verify(sourcePort).finalize(finalizeCommand)
        verify(jobPort).complete(completeCommand)
    }

    @Test
    @DisplayName("현재 processing token을 잃은 worker는 staging과 Job 상태를 변경하지 않는다")
    fun finalize_staleToken_changesNothing() {
        `when`(jobPort.findClaimForUpdate(claim.jobId, token)).thenReturn(null)
        val prepared = BidNoticePurchaseItemPreparedResult(51L, 0, PurchaseItemParseResult(0, emptyList(), emptyList(), 0), 11L, at)

        assertThat(finalizer.finalize(claim, prepared)).isFalse()

        verifyNoInteractions(sourcePort)
    }
}
