package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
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
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeListSourcePayloadController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=test-ingestion-token",
        "mate.internal-api.token-required=true",
    ],
)
class BidNoticeListSourcePayloadControllerSecurityTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeListSourcePayloadIngestionUseCase

    @DisplayName("token이 설정된 internal API는 올바른 Bearer token 요청만 통과한다")
    @Test
    fun ingest_validBearerToken_returnsCreated() {
        `when`(useCase.ingest(anyCommand()))
            .thenReturn(createResult())

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer test-ingestion-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.duplicate").value(false))
    }

    @DisplayName("token이 설정된 internal API는 Authorization header가 없으면 401을 반환한다")
    @Test
    fun ingest_missingBearerToken_returnsUnauthorized() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C004"))

        verify(useCase, never()).ingest(anyCommand())
    }

    @DisplayName("token이 설정된 internal API는 Bearer token이 틀리면 401을 반환한다")
    @Test
    fun ingest_invalidBearerToken_returnsUnauthorized() {
        val responseBody =
            mockMvc
                .perform(
                    post("/internal/v1/nara/source-payloads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequestJson()),
                ).andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("C004"))
                .andReturn()
                .response
                .contentAsString

        assertThat(responseBody).doesNotContain("wrong-token")
        assertThat(responseBody).doesNotContain("test-ingestion-token")
        verify(useCase, never()).ingest(anyCommand())
    }

    @DisplayName("token이 설정된 internal API는 Bearer 형식이 아니면 401을 반환한다")
    @Test
    fun ingest_nonBearerAuthorizationHeader_returnsUnauthorized() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .header(HttpHeaders.AUTHORIZATION, "test-ingestion-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C004"))

        verify(useCase, never()).ingest(anyCommand())
    }

    @DisplayName("token이 설정된 internal API는 빈 Bearer token이면 401을 반환한다")
    @Test
    fun ingest_blankBearerToken_returnsUnauthorized() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer   ")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C004"))

        verify(useCase, never()).ingest(anyCommand())
    }

    private fun createResult(): BidNoticeListSourcePayloadIngestResult =
        BidNoticeListSourcePayloadIngestResult(
            id = 101L,
            requestKey = REQUEST_KEY,
            status = NaraSourcePayloadJobStatus.RECEIVED,
            duplicate = false,
        )

    private fun anyCommand(): BidNoticeListSourcePayloadIngestCommand =
        any(BidNoticeListSourcePayloadIngestCommand::class.java) ?: createCommand()

    private fun createCommand(): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = SourceCollectionMode.INCREMENTAL,
            requestKey = REQUEST_KEY,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = jsonMapper.readTree("""{"response":{}}"""),
            fetchedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00"),
        )

    private fun validRequestJson(): String =
        """
        {
          "source": "NARA",
          "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
          "collectionMode": "INCREMENTAL",
          "requestKey": "$REQUEST_KEY",
          "requestParams": {"pageNo": 1, "numOfRows": 100},
          "payloadJson": {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}},
          "fetchedAt": "2026-06-18T03:00:00+09:00"
        }
        """.trimIndent()

    companion object {
        private const val REQUEST_KEY =
            "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100"
    }
}

@WebMvcTest(BidNoticeListSourcePayloadController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=",
        "mate.internal-api.token-required=true",
    ],
)
class BidNoticeListSourcePayloadControllerRequiredTokenMissingSecurityTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeListSourcePayloadIngestionUseCase

    @DisplayName("tokenRequired=true인데 token이 비어 있으면 internal API는 401을 반환한다")
    @Test
    fun ingest_requiredTokenMissingConfiguration_returnsUnauthorized() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C004"))

        verify(useCase, never()).ingest(anyCommand())
    }

    private fun anyCommand(): BidNoticeListSourcePayloadIngestCommand =
        any(BidNoticeListSourcePayloadIngestCommand::class.java) ?: createCommand()

    private fun createCommand(): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = SourceCollectionMode.INCREMENTAL,
            requestKey = REQUEST_KEY,
            requestParams = JsonMapper.builder().build().readTree("""{"pageNo":1}"""),
            payloadJson = JsonMapper.builder().build().readTree("""{"response":{}}"""),
            fetchedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00"),
        )

    private fun validRequestJson(): String =
        """
        {
          "source": "NARA",
          "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
          "collectionMode": "INCREMENTAL",
          "requestKey": "$REQUEST_KEY",
          "requestParams": {"pageNo": 1, "numOfRows": 100},
          "payloadJson": {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}},
          "fetchedAt": "2026-06-18T03:00:00+09:00"
        }
        """.trimIndent()

    companion object {
        private const val REQUEST_KEY =
            "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100"
    }
}
