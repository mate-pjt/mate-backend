package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryInclusionReconciliationResult
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(IndustryInclusionReconciliationController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=test-ingestion-token",
        "mate.internal-api.token-required=true",
    ],
)
class IndustryInclusionReconciliationControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: IndustryInclusionReconciliationUseCase

    @Test
    @DisplayName("인증된 빈 요청은 기본 limit 200으로 보강하고 CommonResponse cursor를 반환한다")
    fun reconcile_authenticatedDefaultRequest_returnsCommonResponseAndMapsDefaultLimit() {
        var captured: IndustryInclusionReconciliationCommand? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            IndustryInclusionReconciliationResult(2, 3, 42L, true)
        }.`when`(useCase).reconcile(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer test-ingestion-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.processedRequirementCount").value(2))
            .andExpect(jsonPath("$.data.updatedSnapshotCount").value(3))
            .andExpect(jsonPath("$.data.nextRequirementId").value(42))
            .andExpect(jsonPath("$.data.hasMore").value(true))

        assertThat(captured).isEqualTo(IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 200))
    }

    @Test
    @DisplayName("token이 필요한 internal API는 Authorization header가 없으면 C004를 반환한다")
    fun reconcile_missingToken_returnsUnauthorized() {
        mockMvc
            .perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C004"))

        verify(useCase, never()).reconcile(anyCommand())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "{\"afterRequirementId\":0,\"limit\":200}",
            "{\"afterRequirementId\":-1,\"limit\":200}",
            "{\"limit\":0}",
            "{\"limit\":501}",
            "{\"limit\":null}",
        ],
    )
    @DisplayName("잘못된 cursor 또는 limit은 C001로 use case 호출 전에 거부한다")
    fun reconcile_invalidRequest_returnsBadRequest(requestBody: String) {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer test-ingestion-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(requestBody),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verify(useCase, never()).reconcile(anyCommand())
    }

    private fun anyCommand(): IndustryInclusionReconciliationCommand =
        any(IndustryInclusionReconciliationCommand::class.java) ?: IndustryInclusionReconciliationCommand(null, 200)

    private companion object {
        private const val ENDPOINT = "/internal/v1/industry-inclusion-reconciliations"
    }
}
