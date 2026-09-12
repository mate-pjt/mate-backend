package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadQuery
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemSnapshotRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemExternalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.result.PurchaseItemExternalFailureResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.application.service.bid.collectionrange.ingestionOnlyFence
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemTargetOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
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
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticePurchaseItemCollectionServicesTest {
    @Test
    @DisplayName("snapshot service는 저장소의 immutable target 집계를 그대로 반환하고 재호출 멱등 표시를 보존한다")
    fun snapshot_create_mapsFreshAndDuplicateResults() {
        val port = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val service = BidNoticePurchaseItemTargetSnapshotService(port, CLOCK, ingestionOnlyFence())
        `when`(port.createSnapshot(71L, AT))
            .thenReturn(PurchaseItemSnapshotRecord(71L, 2, 1, false))
            .thenReturn(PurchaseItemSnapshotRecord(71L, 2, 1, true))

        val fresh = service.create(71L)
        val duplicate = service.create(71L)

        assertThat(fresh.selectedTargetCount).isEqualTo(3)
        assertThat(fresh.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
    }

    @Test
    @DisplayName("잘못된 snapshot 입력은 저장 전에 거부된다")
    fun snapshot_invalidRunId_rejectsBeforeWrite() {
        val port = mock(BidNoticePurchaseItemCollectionPort::class.java)

        val exception =
            assertThrows<MateException> { BidNoticePurchaseItemTargetSnapshotService(port, CLOCK, ingestionOnlyFence()).create(0) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        verify(port, never()).createSnapshot(0, AT)
    }

    @Test
    @DisplayName("미해결 target은 모든 window Job이 terminal인 경우에만 상한 내에서 반환된다")
    fun unresolved_readyJobs_returnsTargets() {
        val readiness = mock(NaraSourcePayloadJobReadinessPort::class.java)
        val collection = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val target =
            kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTarget(
                3L,
                4L,
                "20260801",
                "00",
                BidType.GOODS,
                "direct-key",
            )
        `when`(readiness.findReadiness(readinessQuery()))
            .thenReturn(readinessResult())
        `when`(collection.findUnresolved(71L, 3)).thenReturn(listOf(target))

        val result = BidNoticePurchaseItemUnresolvedTargetService(readiness, collection).find(71L, 2)

        assertThat(result.targets).containsExactly(target)
        assertThat(result.limit).isEqualTo(2)
    }

    @Test
    @DisplayName("pending 또는 최종 실패 window Job이 있으면 미해결 target을 읽지 않는다")
    fun unresolved_nonReadyJobs_rejectBeforeTargetRead() {
        listOf(readinessResult(pending = 1), readinessResult(failed = 1)).forEach { state ->
            val readiness = mock(NaraSourcePayloadJobReadinessPort::class.java)
            val collection = mock(BidNoticePurchaseItemCollectionPort::class.java)
            `when`(readiness.findReadiness(readinessQuery())).thenReturn(state)

            assertThrows<MateException> {
                BidNoticePurchaseItemUnresolvedTargetService(readiness, collection).find(71L, 2)
            }
            verify(collection, never()).findUnresolved(71L, 3)
        }
    }

    @Test
    @DisplayName("외부 실패는 RUNNING operation에서 trim된 오류와 target outcome을 원자 저장소에 위임한다")
    fun failure_runningOperation_reportsCanonicalFailure() {
        val operation = mock(NaraCollectionRunOperationAcceptancePort::class.java)
        val collection = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        `when`(operation.lockForPayloadIngestion(71L, NaraCollectionRunOperation.PURCHASE_ITEM))
            .thenReturn(NaraCollectionRunOperationStatus.RUNNING)
        val savedCommand = PurchaseItemExternalFailureCommand(71L, 9L, "direct-key", "NARA_TIMEOUT", "timeout", AT)
        `when`(collection.reportExternalFailure(savedCommand))
            .thenReturn(PurchaseItemExternalFailureResult(9L, false))
        val command =
            BidNoticePurchaseItemCollectionFailureCommand(
                71L,
                9L,
                "direct-key",
                " NARA_TIMEOUT ",
                " timeout ",
                AT,
                null,
                null,
            )

        val result = BidNoticePurchaseItemCollectionFailureService(operation, collection, manual, ingestionOnlyFence()).report(command)

        verify(collection).reportExternalFailure(savedCommand)
        assertThat(result.outcome).isEqualTo(BidNoticePurchaseItemTargetOutcome.EXTERNAL_FAILED.name)
    }

    @Test
    @DisplayName("수동 외부 실패는 현재 processing token과 Run, target, requestKey가 모두 일치해야 저장된다")
    fun failure_manualRequest_fencesOwnershipAndIdentity() {
        val operation = mock(NaraCollectionRunOperationAcceptancePort::class.java)
        val collection = mock(BidNoticePurchaseItemCollectionPort::class.java)
        val manual = mock(BidNoticePurchaseItemManualCollectionPort::class.java)
        val command =
            BidNoticePurchaseItemCollectionFailureCommand(71L, 9L, "direct-key", "TIMEOUT", "timeout", AT, 11L, TOKEN)
        `when`(manual.findByIdForUpdate(11L)).thenReturn(manualRecord())
        `when`(operation.lockForPayloadIngestion(71L, NaraCollectionRunOperation.PURCHASE_ITEM))
            .thenReturn(NaraCollectionRunOperationStatus.RUNNING)
        val saved = PurchaseItemExternalFailureCommand(71L, 9L, "direct-key", "TIMEOUT", "timeout", AT)
        `when`(collection.reportExternalFailure(saved)).thenReturn(PurchaseItemExternalFailureResult(9L, true))

        assertThat(
            BidNoticePurchaseItemCollectionFailureService(operation, collection, manual, ingestionOnlyFence()).report(command).duplicate,
        ).isTrue()
        inOrder(manual, operation, collection).apply {
            verify(manual).findByIdForUpdate(11L)
            verify(operation).lockForPayloadIngestion(71L, NaraCollectionRunOperation.PURCHASE_ITEM)
            verify(collection).reportExternalFailure(saved)
        }

        `when`(manual.findByIdForUpdate(11L)).thenReturn(manualRecord().copy(processingToken = UUID.randomUUID()))
        val exception =
            assertThrows<MateException> {
                BidNoticePurchaseItemCollectionFailureService(operation, collection, manual, ingestionOnlyFence()).report(command)
            }
        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("query service는 저장 결과를 반환하고 존재하지 않는 공고를 RESOURCE_NOT_FOUND로 변환한다")
    fun query_foundAndMissing_preservesBoundaryContract() {
        val port = mock(BidNoticePurchaseItemQueryPort::class.java)
        val selectionResolver = mock(BidNoticeClassificationSelectionResolver::class.java)
        val query = BidNoticePurchaseItemQuery(9L, 0, 20)
        val readQuery = BidNoticePurchaseItemSectionReadQuery(9L, BidType.GOODS, null, 0, 20)
        val saved =
            BidNoticePurchaseItemSectionReadModel(
                bidNoticeId = 9L,
                businessType = BidType.GOODS,
                status = BidNoticeEnrichmentStatus.UNKNOWN,
                collectionFacts =
                    kr.co.mate.mate_api.application.port.out.bid.notice.result
                        .BidNoticeSectionCollectionFacts(false),
                sourceVersionAt = null,
                lastSuccessfulCollectedAt = null,
                summary = BidNoticePurchaseItemSectionReadModel.Summary(0, null, null, 0, 0, null, null),
                items = emptyList(),
                totalElements = 0,
            )
        `when`(selectionResolver.resolve(BidNoticeClassificationSelectionQuery(9L, null)))
            .thenReturn(BidNoticeClassificationSelection.AllClassifications(9L, BidType.GOODS, emptyList()))
        `when`(port.find(readQuery)).thenReturn(saved).thenReturn(null)
        val service = BidNoticePurchaseItemQueryService(selectionResolver, port)

        assertThat(service.get(query).bidNoticeId).isEqualTo(saved.bidNoticeId)
        val exception = assertThrows<MateException> { service.get(query) }
        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    @Test
    @DisplayName("query service는 성공한 품목의 summary와 item availability를 실제 값 완전성으로 계산한다")
    fun query_succeededItems_projectsSummaryAndItemAvailability() {
        val port = mock(BidNoticePurchaseItemQueryPort::class.java)
        val selectionResolver = mock(BidNoticeClassificationSelectionResolver::class.java)
        val query = BidNoticePurchaseItemQuery(10L, 1, 20)
        val readQuery = BidNoticePurchaseItemSectionReadQuery(10L, BidType.GOODS, null, 1, 20)
        val sourceVersionAt = AT.minusMinutes(1)
        val readModel =
            BidNoticePurchaseItemSectionReadModel(
                bidNoticeId = 10L,
                businessType = BidType.GOODS,
                status = BidNoticeEnrichmentStatus.HAS_ROWS,
                collectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PROCESSED,
                        contentStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
                        currentAttemptMatchesContent = true,
                        lastAttemptedAt = AT,
                        lastSuccessfulAt = AT,
                        sourceVersionAt = sourceVersionAt,
                    ),
                sourceVersionAt = sourceVersionAt,
                lastSuccessfulCollectedAt = AT,
                summary =
                    BidNoticePurchaseItemSectionReadModel.Summary(
                        itemCount = 2,
                        totalQuantity = BigDecimal("3"),
                        totalAmount = BigDecimal("5000"),
                        quantityValueCount = 2,
                        unitPriceValueCount = 1,
                        minUnitPrice = BigDecimal("1000"),
                        maxUnitPrice = BigDecimal("1000"),
                    ),
                items =
                    listOf(
                        BidNoticePurchaseItemSectionReadModel.Item(
                            "1",
                            1,
                            "111",
                            "분류",
                            "11101",
                            "세부품명",
                            "규격",
                            BigDecimal("2"),
                            "개",
                            BigDecimal("1000"),
                            "계약 후 10일",
                            10,
                            "현장",
                            "납품",
                        ),
                        BidNoticePurchaseItemSectionReadModel.Item(
                            "1",
                            2,
                            null,
                            null,
                            null,
                            null,
                            null,
                            BigDecimal.ONE,
                            "개",
                            null,
                            null,
                            null,
                            null,
                            null,
                        ),
                    ),
                totalElements = 2,
            )
        `when`(selectionResolver.resolve(BidNoticeClassificationSelectionQuery(10L, null)))
            .thenReturn(BidNoticeClassificationSelection.AllClassifications(10L, BidType.GOODS, emptyList()))
        `when`(port.find(readQuery)).thenReturn(readModel)

        val result = BidNoticePurchaseItemQueryService(selectionResolver, port).get(query)

        assertThat(result.sectionCollectionState.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(result.summary.totalQuantityAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(result.summary.totalAmountAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(result.summary.unitPriceRangeAvailability).isEqualTo(BidNoticeValueAvailability.INCOMPLETE_INPUT)
        assertThat(result.items.map { it.unitPriceAvailability }).containsExactly(
            BidNoticeValueAvailability.PROVIDED,
            BidNoticeValueAvailability.SOURCE_NOT_PROVIDED,
        )
        assertThat(result.items.first().detailedItemName).isEqualTo("세부품명")
        assertThat(result.page).isEqualTo(1)
        assertThat(result.totalElements).isEqualTo(2)
    }

    private fun readinessResult(
        pending: Long = 0,
        failed: Long = 0,
    ) = NaraSourcePayloadJobReadinessResult(
        totalCount = 1,
        pendingCount = pending,
        processedCount = if (pending + failed == 0L) 1 else 0,
        partiallyProcessedCount = 0,
        failedCount = failed,
        terminalCount = if (pending == 0L) 1 else 0,
        itemCount = 1,
        failedItemCount = 0,
    )

    private fun readinessQuery() =
        NaraSourcePayloadJobReadinessQuery(
            71L,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType.REGISTERED_AT,
        )

    private fun manualRecord() =
        PurchaseItemManualCollectionRecord(
            11L,
            UUID.randomUUID(),
            "key",
            7L,
            "20260801",
            "00",
            BidType.GOODS,
            BidNoticePurchaseItemManualCollectionStatus.PROCESSING,
            71L,
            9L,
            "direct-key",
            TOKEN,
            AT.minusHours(1),
            null,
            null,
            null,
            AT.minusHours(2),
            requestedByPrincipal = "test-operator",
            requestedByOperatorId = null,
        )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00Z")
        val CLOCK: Clock = Clock.fixed(AT.toInstant(), ZoneOffset.UTC)
        val TOKEN: UUID = UUID.fromString("00000000-0000-0000-0000-000000000011")
    }
}
