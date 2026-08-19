package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountCollectionFailureReportRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountCollectionTargetAdminPageRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountManualCollectionAdminPageRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountManualCollectionCreateRequest
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminDetailResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResumeResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminDetailResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionClaimResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionPendingResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.security.AdminRequestActor
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.TestingAuthenticationToken
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeBaseAmountOperationsControllersTest {
    @DisplayName("관리자 수동 요청 API는 actor와 요청을 command로 바꾸고 202를 반환하며 목록·상세를 위임한다")
    @Test
    fun manualController_allEndpoints_mapContracts() {
        var capturedCreate: BidNoticeBaseAmountManualCollectionCreateCommand? = null
        val createUseCase =
            kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionCreateUseCase {
                capturedCreate = it
                BidNoticeBaseAmountManualCollectionCreateResult(
                    REQUEST_ID,
                    EXECUTION_ID,
                    BidNoticeBaseAmountManualCollectionStatus.PENDING,
                    RUN_ID,
                    false,
                )
            }
        val queryUseCase =
            object : BidNoticeBaseAmountManualCollectionAdminQueryUseCase {
                override fun findRequests(query: BidNoticeBaseAmountManualCollectionAdminPageQuery) =
                    BidNoticeBaseAmountManualCollectionAdminPageResult(listOf(manualItem()), 0, 20, 1)

                override fun findRequest(requestId: Long) =
                    BidNoticeBaseAmountManualCollectionAdminDetailResult(
                        manualItem(),
                        "idem",
                        "request-key",
                        null,
                        null,
                    )
            }
        val actorResolver = AdminRequestActorResolver { AdminRequestActor(principal = it.name, operatorId = 11L) }
        val controller = BidNoticeBaseAmountManualCollectionController(createUseCase, queryUseCase, actorResolver)

        val created =
            controller.create(
                BidNoticeBaseAmountManualCollectionCreateRequest(
                    "idem",
                    BID_NOTICE_ID,
                    BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                ),
                TestingAuthenticationToken("operator", "N/A"),
            )
        val page = controller.findRequests(BidNoticeBaseAmountManualCollectionAdminPageRequest())
        val detail = controller.findRequest(REQUEST_ID)

        assertThat(created.statusCode).isEqualTo(HttpStatus.ACCEPTED)
        assertThat(capturedCreate?.requestedByPrincipal).isEqualTo("operator")
        assertThat(capturedCreate?.requestedByOperatorId).isEqualTo(11L)
        assertThat(
            page.body
                ?.data
                ?.items
                ?.single()
                ?.requestId,
        ).isEqualTo(REQUEST_ID)
        assertThat(
            page.body
                ?.data
                ?.items
                ?.single()
                ?.requestedByOperatorId,
        ).isEqualTo(11L)
        assertThat(detail.body?.data?.requestKey).isEqualTo("request-key")
    }

    @DisplayName("관리자 대상 API는 목록·상세·재개 식별자를 각 use case에 전달한다")
    @Test
    fun targetController_allEndpoints_mapContracts() {
        var detailQuery: BidNoticeBaseAmountCollectionTargetAdminDetailQuery? = null
        val queryUseCase =
            object : BidNoticeBaseAmountCollectionTargetAdminQueryUseCase {
                override fun findTargets(query: BidNoticeBaseAmountCollectionTargetAdminPageQuery) =
                    BidNoticeBaseAmountCollectionTargetAdminPageResult(listOf(targetItem()), 0, 20, 1)

                override fun findTarget(query: BidNoticeBaseAmountCollectionTargetAdminDetailQuery) =
                    BidNoticeBaseAmountCollectionTargetAdminDetailResult(targetItem(), emptyList()).also {
                        detailQuery = query
                    }
            }
        val controller =
            BidNoticeBaseAmountCollectionTargetAdminController(
                queryUseCase,
            ) { command ->
                BidNoticeBaseAmountCollectionTargetResumeResult(
                    command.bidNoticeId,
                    command.targetType,
                    BidNoticeBaseAmountTechnicalStatus.ACTIVE,
                    0,
                    null,
                    null,
                    NOW,
                )
            }

        val page = controller.findTargets(BidNoticeBaseAmountCollectionTargetAdminPageRequest())
        val detail =
            controller.findTarget(BID_NOTICE_ID, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        val resumed =
            controller.resume(BID_NOTICE_ID, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)

        assertThat(page.body?.data?.items).hasSize(1)
        assertThat(detailQuery?.bidNoticeId).isEqualTo(BID_NOTICE_ID)
        assertThat(
            detail.body
                ?.data
                ?.target
                ?.businessStatus,
        ).isEqualTo("UNCHECKED")
        assertThat(resumed.body?.data?.technicalStatus).isEqualTo(BidNoticeBaseAmountTechnicalStatus.ACTIVE)
    }

    @DisplayName("internal 수동 API는 pending limit과 claim ID를 전달하고 결과를 응답한다")
    @Test
    fun internalController_allEndpoints_mapContracts() {
        var pendingLimit: Int? = null
        var claimId: Long? = null
        val controller =
            BidNoticeBaseAmountManualCollectionInternalController(
                pendingUseCase = {
                    pendingLimit = it.limit
                    BidNoticeBaseAmountManualCollectionPendingResult(
                        listOf(BidNoticeBaseAmountManualCollectionPendingItem(REQUEST_ID, NOW)),
                    )
                },
                claimUseCase = {
                    claimId = it.requestId
                    BidNoticeBaseAmountManualCollectionClaimResult(
                        REQUEST_ID,
                        true,
                        RUN_ID,
                        BID_NOTICE_ID,
                        "R26BK001",
                        "000",
                        BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                        BidType.CONSTRUCTION,
                        "request-key",
                        PROCESSING_TOKEN,
                    )
                },
            )

        val pending = controller.findPending(37)
        val claimed = controller.claim(REQUEST_ID)

        assertThat(pendingLimit).isEqualTo(37)
        assertThat(
            pending.body
                ?.data
                ?.requests
                ?.single()
                ?.requestId,
        ).isEqualTo(REQUEST_ID)
        assertThat(claimId).isEqualTo(REQUEST_ID)
        assertThat(claimed.body?.data?.businessType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(claimed.body?.data?.processingToken).isEqualTo(PROCESSING_TOKEN)
    }

    @DisplayName("실패 보고 API는 모든 식별·오류 필드를 command로 보존한다")
    @Test
    fun failureController_validRequest_mapsCommandAndResponse() {
        var captured: kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionFailureReportCommand? =
            null
        val controller =
            BidNoticeBaseAmountCollectionFailureController {
                captured = it
                BidNoticeBaseAmountCollectionFailureReportResult(
                    it.requestKey,
                    false,
                    BidNoticeBaseAmountTechnicalStatus.ACTIVE,
                    1,
                    NOW.plusMinutes(10),
                    null,
                )
            }

        val response =
            controller.report(
                BidNoticeBaseAmountCollectionFailureReportRequest(
                    requestKey = "request-key",
                    collectionRunId = RUN_ID,
                    bidNoticeId = BID_NOTICE_ID,
                    targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                    nextCheckAt = NOW,
                    errorCode = "NARA-500",
                    errorMessage = "일시 장애",
                ),
            )

        assertThat(captured?.collectionRunId).isEqualTo(RUN_ID)
        assertThat(captured?.businessType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(captured?.errorMessage).isEqualTo("일시 장애")
        assertThat(response.body?.data?.consecutiveFailureCount).isEqualTo(1)
    }

    private fun targetItem() =
        BidNoticeBaseAmountCollectionTargetAdminItem(
            BID_NOTICE_ID,
            "R26BK001",
            "000",
            "운영 API 테스트",
            BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            "UNCHECKED",
            BidNoticeBaseAmountTechnicalStatus.ACTIVE,
            0,
            null,
            null,
            null,
            null,
            null,
            null,
        )

    private fun manualItem() =
        BidNoticeBaseAmountManualCollectionAdminItem(
            REQUEST_ID,
            EXECUTION_ID,
            BID_NOTICE_ID,
            "R26BK001",
            "000",
            "운영 API 테스트",
            BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            BidNoticeBaseAmountManualCollectionStatus.PENDING,
            RUN_ID,
            null,
            null,
            null,
            null,
            null,
            "operator",
            11L,
            NOW,
        )

    private companion object {
        private const val REQUEST_ID = 81L
        private const val RUN_ID = 501L
        private const val BID_NOTICE_ID = 71L
        private val EXECUTION_ID = UUID.fromString("e303856f-7682-4c99-a53d-1eddb97f775d")
        private val PROCESSING_TOKEN = UUID.fromString("54e87f9d-2696-44fc-b2eb-092ab5f9d851")
        private val NOW = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
    }
}
