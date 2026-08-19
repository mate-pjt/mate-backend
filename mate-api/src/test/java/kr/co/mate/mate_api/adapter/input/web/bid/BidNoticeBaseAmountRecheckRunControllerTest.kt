package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunTarget
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeBaseAmountRecheckRunController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeBaseAmountRecheckRunControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeBaseAmountRecheckRunCreateUseCase

    @Test
    @DisplayName("대상이 있는 신규 Run은 201을 반환한다")
    fun create_newRun_returnsCreated() {
        `when`(useCase.create(anyCommand())).thenReturn(result(collectionRunId = 91L, duplicate = false))

        mockMvc
            .perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(requestJson()))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.collectionRunId").value(91))
            .andExpect(jsonPath("$.data.selectedTargetCount").value(1))
            .andExpect(jsonPath("$.data.targets[0].businessType").value("CONSTRUCTION"))
            .andExpect(jsonPath("$.data.targets[0].requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.duplicate").value(false))
    }

    @Test
    @DisplayName("같은 키의 기존 Run은 200을 반환한다")
    fun create_duplicateRun_returnsOk() {
        `when`(useCase.create(anyCommand())).thenReturn(result(collectionRunId = 91L, duplicate = true))

        mockMvc
            .perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(requestJson()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.selectedTargetCount").value(1))
            .andExpect(jsonPath("$.data.targets[0].requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.duplicate").value(true))
    }

    @Test
    @DisplayName("대상이 없으면 Run 없이 200을 반환한다")
    fun create_emptyTargets_returnsOkWithoutRun() {
        `when`(useCase.create(anyCommand())).thenReturn(result(collectionRunId = null, duplicate = false))

        mockMvc
            .perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(requestJson()))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.collectionRunId").doesNotExist())
            .andExpect(jsonPath("$.data.selectedTargetCount").value(0))
    }

    @Test
    @DisplayName("공백 Run key는 C001로 거부하고 use case를 호출하지 않는다")
    fun create_blankRunKey_rejectsWithC001() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(requestJson(collectionRunKey = "  ")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verify(useCase, never()).create(anyCommand())
    }

    @Test
    @DisplayName("Run key 251자는 C001로 거부하고 use case를 호출하지 않는다")
    fun create_runKeyOverDbLimit_rejectsWithC001() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(requestJson(collectionRunKey = "K".repeat(251))),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verify(useCase, never()).create(anyCommand())
    }

    @Test
    @DisplayName("limit 하한과 상한 밖 값은 C001로 거부하고 use case를 호출하지 않는다")
    fun create_limitOutsideBoundary_rejectsWithC001() {
        listOf(0, 101).forEach { limit ->
            mockMvc
                .perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(requestJson(limit = limit)))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
        }

        verify(useCase, never()).create(anyCommand())
    }

    @Test
    @DisplayName("역전된 window는 C001로 거부하고 use case를 호출하지 않는다")
    fun create_reversedWindow_rejectsWithC001() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        requestJson(
                            windowStart = "2026-08-05T01:00:01Z",
                            windowEnd = "2026-08-05T01:00:00Z",
                        ),
                    ),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verify(useCase, never()).create(anyCommand())
    }

    @Suppress("UNCHECKED_CAST")
    private fun anyCommand(): BidNoticeBaseAmountRecheckRunCreateCommand =
        any(BidNoticeBaseAmountRecheckRunCreateCommand::class.java) ?: commandPlaceholder()

    private fun result(
        collectionRunId: Long?,
        duplicate: Boolean,
    ) = BidNoticeBaseAmountRecheckRunCreateResult(
        collectionRunId = collectionRunId,
        collectionRunKey = "base-amount-recheck:test",
        runStatus = collectionRunId?.let { NaraCollectionRunStatus.RUNNING },
        operationStatus = collectionRunId?.let { NaraCollectionRunOperationStatus.PENDING },
        targets = collectionRunId?.let { listOf(target()) }.orEmpty(),
        duplicate = duplicate,
    )

    private fun target() =
        BidNoticeBaseAmountRecheckRunTarget(
            bidNoticeId = 1L,
            bidNtceNo = "R26BK000001",
            bidNtceOrd = "00",
            targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            nextCheckAt = OffsetDateTime.parse("2026-08-05T00:50:00Z"),
            requestKey = REQUEST_KEY,
        )

    private fun commandPlaceholder() =
        BidNoticeBaseAmountRecheckRunCreateCommand(
            collectionRunKey = "placeholder",
            windowStart = OffsetDateTime.parse("2026-08-05T00:55:00Z"),
            windowEnd = OffsetDateTime.parse("2026-08-05T01:00:00Z"),
            limit = 1,
        )

    private fun requestJson(
        collectionRunKey: String = "base-amount-recheck:test",
        windowStart: String = "2026-08-05T00:55:00Z",
        windowEnd: String = "2026-08-05T01:00:00Z",
        limit: Int = 100,
    ) = """
        {
          "collectionRunKey": "$collectionRunKey",
          "windowStart": "$windowStart",
          "windowEnd": "$windowEnd",
          "limit": $limit
        }
        """.trimIndent()

    private companion object {
        private const val ENDPOINT = "/internal/v1/nara/base-amount-recheck-runs"
        private const val REQUEST_KEY = "BASE_AMOUNT_RECHECK:91:BASE_AMOUNT:1:2026-08-05T00:50:00Z"
    }
}
