package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemCollectionFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionClaimRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionCompleteRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemManualCollectionFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticePurchaseItemSourcePayloadIngestRequest
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemCollectionFailureResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionClaimResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTerminalResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSectionResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotResult
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemUnresolvedTargetsResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminRequestActor
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.Authentication
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticePurchaseItemControllersTest {
    @Test
    @DisplayName("target snapshot은 신규 201과 중복 200을 구분한다")
    fun createTargets_duplicateFlag_mapsHttpStatus() {
        var duplicate = false
        val controller = internalController { BidNoticePurchaseItemTargetSnapshotResult(7L, 2, 1, 1, duplicate) }

        assertThat(controller.createTargets(7L).statusCode).isEqualTo(HttpStatus.CREATED)
        duplicate = true
        assertThat(controller.createTargets(7L).statusCode).isEqualTo(HttpStatus.OK)
    }

    @Test
    @DisplayName("구매품목 조회는 상태·nullable 합계·페이지 수를 응답에 보존한다")
    fun get_validQuery_mapsSectionContract() {
        var captured: BidNoticePurchaseItemQuery? = null
        val controller =
            BidNoticePurchaseItemQueryController { query ->
                captured = query
                BidNoticePurchaseItemSectionResult(
                    bidNoticeId = query.bidNoticeId,
                    businessType = BidType.GOODS,
                    status = BidNoticeEnrichmentStatus.FETCH_FAILED,
                    sourceVersionAt = null,
                    lastSuccessfulCollectedAt = null,
                    summary =
                        BidNoticePurchaseItemSectionResult.Summary(
                            itemCount = 101,
                            totalQuantity = null,
                            totalQuantityAvailability = BidNoticeValueAvailability.NOT_EVALUATED,
                            totalAmount = null,
                            minUnitPrice = null,
                            maxUnitPrice = null,
                            totalAmountAvailability = BidNoticeValueAvailability.NOT_EVALUATED,
                            unitPriceRangeAvailability = BidNoticeValueAvailability.NOT_EVALUATED,
                        ),
                    items = emptyList(),
                    page = query.page,
                    size = query.size,
                    totalElements = 101,
                    sectionCollectionState =
                        BidNoticeSectionCollectionState(
                            BidNoticeSectionCollectionStatus.FAILED,
                            BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED,
                            BidNoticeSectionFreshness.NO_SUCCESS,
                            null,
                            null,
                            null,
                        ),
                )
            }

        val response = controller.get(42L, 1, 50, "2")

        assertThat(captured).isEqualTo(BidNoticePurchaseItemQuery(42L, 1, 50, "2"))
        assertThat(response.body?.data?.status).isEqualTo("FETCH_FAILED")
        assertThat(
            response.body
                ?.data
                ?.summary
                ?.totalAmount,
        ).isNull()
        assertThat(response.body?.data?.totalPages).isEqualTo(3)
    }

    @Test
    @DisplayName("구매품목 조회는 음수 page, 범위 밖 size와 offset overflow를 거부한다")
    fun get_invalidPagination_rejectsBeforeUseCase() {
        val controller = BidNoticePurchaseItemQueryController { error("호출되면 안 됩니다") }

        assertThatThrownBy { controller.get(1L, -1, 50) }.isInstanceOf(MateException::class.java)
        assertThatThrownBy { controller.get(1L, 0, 101) }.isInstanceOf(MateException::class.java)
        assertThatThrownBy { controller.get(1L, Int.MAX_VALUE, 100) }.isInstanceOf(MateException::class.java)
    }

    @Test
    @DisplayName("내부 controller는 source, 외부 실패와 미해결 target 명령을 응답 상태와 함께 보존한다")
    fun internalOperations_mapPipelineContracts() {
        val controller = internalController { BidNoticePurchaseItemTargetSnapshotResult(7L, 0, 0, 0, false) }
        val mapper = JsonMapper.builder().build()
        val ingest =
            controller.ingest(
                BidNoticePurchaseItemSourcePayloadIngestRequest(
                    "NARA",
                    BidNoticePurchaseItemSourceOperation.GOODS.apiOperation,
                    NaraCollectionMode.INCREMENTAL,
                    "key",
                    mapper.readTree("{}"),
                    mapper.readTree("{}"),
                    AT,
                    7L,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                ),
            )
        val failure = controller.reportFailure(BidNoticePurchaseItemCollectionFailureRequest(7L, 8L, "direct", "TIMEOUT", "timeout", AT))
        val unresolved = controller.unresolved(7L, 10)

        assertThat(ingest.statusCode).isEqualTo(HttpStatus.CREATED)
        assertThat(failure.body?.data?.outcome).isEqualTo("EXTERNAL_FAILED")
        assertThat(unresolved.body?.data?.limit).isEqualTo(10)
    }

    @Test
    @DisplayName("수동 내부 controller는 claim token과 성공·실패 terminal 명령을 requestId에 결합한다")
    fun manualInternalController_mapsClaimAndTerminalCallbacks() {
        val token = UUID.fromString("00000000-0000-0000-0000-000000000061")
        val controller =
            BidNoticePurchaseItemManualCollectionInternalController(
                { requestId, triggerGeneration ->
                    BidNoticePurchaseItemManualCollectionClaimResult(
                        requestId,
                        true,
                        7L,
                        NaraCollectionMode.MANUAL_REPAIR,
                        NaraCollectionRunOperation.PURCHASE_ITEM,
                        8L,
                        9L,
                        "20260801",
                        "00",
                        BidType.GOODS,
                        BidNoticePurchaseItemSourceOperation.GOODS,
                        "direct",
                        token,
                        triggerGeneration,
                    )
                },
                { command -> terminal(command.requestId, BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED) },
                { command -> terminal(command.requestId, BidNoticePurchaseItemManualCollectionStatus.FAILED) },
            )

        assertThat(
            controller
                .claim(11L, BidNoticePurchaseItemManualCollectionClaimRequest(3L))
                .body
                ?.data
                ?.sourceOperation,
        ).isEqualTo(BidNoticePurchaseItemSourceOperation.GOODS.apiOperation)
        assertThat(
            controller
                .claim(11L, BidNoticePurchaseItemManualCollectionClaimRequest(3L))
                .body
                ?.data
                ?.processingToken,
        ).isEqualTo(token)
        assertThat(
            controller
                .claim(11L, BidNoticePurchaseItemManualCollectionClaimRequest(3L))
                .body
                ?.data
                ?.triggerGeneration,
        ).isEqualTo(3L)
        assertThat(
            controller
                .complete(11L, BidNoticePurchaseItemManualCollectionCompleteRequest(token))
                .body
                ?.data
                ?.status,
        ).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED)
        assertThat(
            controller
                .fail(11L, BidNoticePurchaseItemManualCollectionFailureRequest(token, "TIMEOUT", "timeout"))
                .body
                ?.data
                ?.status,
        ).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.FAILED)
    }

    @Test
    @DisplayName("수동 claim HTTP JSON은 triggerGeneration을 요청에서 읽어 응답에 보존한다")
    fun manualClaim_httpJson_roundTripsTriggerGeneration() {
        var capturedGeneration: Long? = null
        val controller =
            BidNoticePurchaseItemManualCollectionInternalController(
                { requestId, triggerGeneration ->
                    capturedGeneration = triggerGeneration
                    BidNoticePurchaseItemManualCollectionClaimResult(
                        requestId,
                        false,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        triggerGeneration,
                    )
                },
                { error("complete가 호출되면 안 됩니다") },
                { error("failure가 호출되면 안 됩니다") },
            )
        val mockMvc = MockMvcBuilders.standaloneSetup(controller).build()

        mockMvc
            .perform(
                post("/internal/v1/nara/purchase-item-collection-requests/11/claim")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"triggerGeneration":7}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.claimed").value(false))
            .andExpect(jsonPath("$.data.triggerGeneration").value(7))

        assertThat(capturedGeneration).isEqualTo(7L)
    }

    @Test
    @DisplayName("수동 admin controller는 인증 actor를 생성 명령에 결합하고 202를 반환한다")
    fun manualAdminController_mapsActorAndAcceptedStatus() {
        var captured: BidNoticePurchaseItemManualCollectionCreateCommand? = null
        val executionId = UUID.fromString("00000000-0000-0000-0000-000000000062")
        val controller =
            BidNoticePurchaseItemManualCollectionAdminController(
                { command ->
                    captured = command
                    BidNoticePurchaseItemManualCollectionCreateResult(
                        11L,
                        executionId,
                        BidNoticePurchaseItemManualCollectionStatus.PENDING,
                        7L,
                        8L,
                        false,
                    )
                },
                AdminRequestActorResolver { AdminRequestActor("admin@test", 3L) },
            )

        val response = controller.create(BidNoticePurchaseItemManualCollectionCreateRequest("key", 9L), mock(Authentication::class.java))

        assertThat(response.statusCode).isEqualTo(HttpStatus.ACCEPTED)
        assertThat(captured).isEqualTo(BidNoticePurchaseItemManualCollectionCreateCommand("key", 9L, "admin@test", 3L))
    }

    private fun terminal(
        requestId: Long,
        status: BidNoticePurchaseItemManualCollectionStatus,
    ) = BidNoticePurchaseItemManualCollectionTerminalResult(
        requestId,
        status,
        7L,
        NaraCollectionRunOperation.PURCHASE_ITEM,
        if (status == BidNoticePurchaseItemManualCollectionStatus.FAILED) {
            NaraCollectionRunOperationStatus.FAILED
        } else {
            NaraCollectionRunOperationStatus.COMPLETED
        },
        false,
    )

    private fun internalController(snapshot: () -> BidNoticePurchaseItemTargetSnapshotResult) =
        BidNoticePurchaseItemInternalController(
            snapshotUseCase =
                object : kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotUseCase {
                    override fun create(
                        collectionRunId: Long,
                        rangeOwnership: kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership?,
                    ) = snapshot()
                },
            ingestionUseCase = {
                BidNoticePurchaseItemSourcePayloadIngestResult(1L, 2L, "key", NaraSourcePayloadJobStatus.RECEIVED, false)
            },
            failureUseCase = {
                BidNoticePurchaseItemCollectionFailureResult(it.collectionRunId, it.collectionTargetId, "EXTERNAL_FAILED", false)
            },
            unresolvedUseCase = { runId, limit -> BidNoticePurchaseItemUnresolvedTargetsResult(runId, limit, emptyList()) },
        )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00Z")
    }
}
