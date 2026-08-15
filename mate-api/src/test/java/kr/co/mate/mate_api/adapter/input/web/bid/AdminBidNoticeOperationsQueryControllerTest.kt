package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditAction
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventPageResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditEventQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.audit.AdminBidNoticeAuditTargetType
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceErrorCode
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTracePageResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQueryUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(AdminBidNoticeOperationsQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class AdminBidNoticeOperationsQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var qualityUseCase: AdminBidNoticeQualityQueryUseCase

    @MockitoBean
    private lateinit var traceUseCase: AdminBidNoticeSourceTraceQueryUseCase

    @MockitoBean
    private lateinit var auditUseCase: AdminBidNoticeAuditEventQueryUseCase

    @Test
    @DisplayName("품질 section은 path ID를 변환하고 빈 이슈도 정상 응답한다")
    fun getQualityIssues_emptyIssues_returnsSectionResponse() {
        var captured: AdminBidNoticeQualityQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            AdminBidNoticeQualityResult(
                bidNoticeId = 17L,
                status = AdminBidNoticeDataQualityStatus.HEALTHY,
                issueCount = 0,
                issues = emptyList(),
                revision = "17:1",
            )
        }.`when`(qualityUseCase).getQualityIssues(anyQualityQuery())

        mockMvc
            .perform(get("/api/v1/admin/bid-notices/17/quality-issues"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.bidNoticeId").value(17))
            .andExpect(jsonPath("$.data.status").value("HEALTHY"))
            .andExpect(jsonPath("$.data.issues").isEmpty)

        assertThat(requireNotNull(captured).bidNoticeId).isEqualTo(17L)
    }

    @Test
    @DisplayName("수집 trace section은 bounded page를 전달하고 원문 필드를 노출하지 않는다")
    fun getSourceTraces_validPage_returnsSafeMetadataOnly() {
        var captured: AdminBidNoticeSourceTraceQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            AdminBidNoticeSourceTracePageResult(emptyList(), page = 2, size = 100, totalElements = 0)
        }.`when`(traceUseCase).getSourceTraces(anyTraceQuery())

        mockMvc
            .perform(
                get("/api/v1/admin/bid-notices/17/source-traces")
                    .param("page", "2")
                    .param("size", "100"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.page").value(2))
            .andExpect(jsonPath("$.data.size").value(100))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("payloadJson"))))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("requestParams"))))

        assertThat(requireNotNull(captured)).isEqualTo(AdminBidNoticeSourceTraceQuery(17L, 2, 100))
    }

    @Test
    @DisplayName("수집 trace 응답은 실제 metadata만 반환하고 원문·인증 정보를 노출하지 않는다")
    fun getSourceTraces_itemResponse_excludesRawPayloadAndCredentials() {
        doAnswer {
            AdminBidNoticeSourceTracePageResult(
                items =
                    listOf(
                        AdminBidNoticeSourceTraceItemResult(
                            operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                            sourceEndpoint = "getBidPblancListInfoServc",
                            requestKey = "request-17",
                            sourcePayloadId = 31L,
                            processingJobId = 41L,
                            collectionRunId = 51L,
                            jobStatus = NaraSourcePayloadJobStatus.FAILED,
                            processingAttemptCount = 2,
                            itemCount = 3,
                            succeededItemCount = 1,
                            failedItemCount = 2,
                            excludedItemCount = 0,
                            errorCode = AdminBidNoticeSourceTraceErrorCode.SOURCE_JOB_FAILED,
                            safeErrorSummary = "처리 실패",
                            fetchedAt = OffsetDateTime.parse("2026-08-13T09:00:00+09:00"),
                            updatedAt = OffsetDateTime.parse("2026-08-13T09:01:00+09:00"),
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            )
        }.`when`(traceUseCase).getSourceTraces(anyTraceQuery())

        mockMvc
            .perform(get("/api/v1/admin/bid-notices/17/source-traces"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].requestKey").value("request-17"))
            .andExpect(jsonPath("$.data.items[0].safeErrorSummary").value("처리 실패"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("payloadJson"))))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("requestParams"))))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("serviceKey"))))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Authorization"))))
    }

    @Test
    @DisplayName("감사 section은 최대 크기를 넘는 page 요청을 use case 호출 전에 거부한다")
    fun getAuditEvents_oversizedPage_rejectsBeforeUseCase() {
        mockMvc
            .perform(get("/api/v1/admin/bid-notices/17/audit-events").param("size", "101"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(auditUseCase)
    }

    @Test
    @DisplayName("감사 section은 manualExecutionId를 노출하고 구식 commandId는 노출하지 않는다")
    fun getAuditEvents_validResult_returnsManualExecutionIdContract() {
        val manualExecutionId = UUID.fromString("8ee7b510-2274-4d79-adce-2112375d3568")
        doAnswer {
            AdminBidNoticeAuditEventPageResult(
                items =
                    listOf(
                        AdminBidNoticeAuditEventItemResult(
                            id = 91L,
                            action = AdminBidNoticeAuditAction.RECOLLECT_BASE_AMOUNT,
                            manualExecutionId = manualExecutionId,
                            targetType = AdminBidNoticeAuditTargetType.BID_NOTICE,
                            targetId = 17L,
                            actorPrincipal = "admin@mate.co.kr",
                            actorOperatorId = 7L,
                            result = AdminBidNoticeAuditResult.ACCEPTED,
                            safeSummary = "기초금액 재수집 요청",
                            errorCode = null,
                            occurredAt = OffsetDateTime.parse("2026-08-14T09:00:00+09:00"),
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            )
        }.`when`(auditUseCase).getAuditEvents(anyAuditQuery())

        mockMvc
            .perform(get("/api/v1/admin/bid-notices/17/audit-events"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].manualExecutionId").value(manualExecutionId.toString()))
            .andExpect(jsonPath("$.data.items[0].commandId").doesNotExist())
    }

    private fun anyQualityQuery(): AdminBidNoticeQualityQuery =
        any(AdminBidNoticeQualityQuery::class.java) ?: AdminBidNoticeQualityQuery(0L)

    private fun anyTraceQuery(): AdminBidNoticeSourceTraceQuery =
        any(AdminBidNoticeSourceTraceQuery::class.java) ?: AdminBidNoticeSourceTraceQuery(0L)

    private fun anyAuditQuery(): AdminBidNoticeAuditEventQuery =
        any(AdminBidNoticeAuditEventQuery::class.java) ?: AdminBidNoticeAuditEventQuery(0L)
}
