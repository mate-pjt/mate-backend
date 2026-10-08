package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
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
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@WebMvcTest(IndustrySourcePayloadController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class IndustrySourcePayloadControllerTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: IndustrySourcePayloadIngestionUseCase

    @DisplayName("정상 raw ingest 요청은 200 OK와 처리 count를 반환하고 command 원문 의미를 보존한다")
    @Test
    fun ingest_validRequest_returnsOkAndMapsCommand() {
        var capturedCommand: IndustrySourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            createResult()
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.sourcePayloadId").value(101))
            .andExpect(jsonPath("$.data.requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.status").value("PROCESSED"))
            .andExpect(jsonPath("$.data.receivedItemCount").value(2))
            .andExpect(jsonPath("$.data.processedItemCount").value(2))
            .andExpect(jsonPath("$.data.failedItemCount").value(0))
            .andExpect(jsonPath("$.data.insertedCount").value(1))
            .andExpect(jsonPath("$.data.updatedCount").value(1))
            .andExpect(jsonPath("$.data.skippedCount").value(0))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        val command = requireNotNull(capturedCommand)

        assertThat(command.source).isEqualTo("NARA")
        assertThat(command.operation).isEqualTo("getIndstrytyBaseLawrgltInfoList")
        assertThat(command.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(command.requestParams).isEqualTo(jsonMapper.readTree("""{"pageNo":1,"numOfRows":3000}"""))
        assertThat(command.payloadJson["response"]["header"]["resultCode"].stringValue()).isEqualTo("00")
        assertThat(command.payloadJson["response"]["body"]["items"]["item"][0]["indstrytyCd"].stringValue()).isEqualTo("0031")
        assertThat(command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-07-02T21:20:00+09:00"))
    }

    @DisplayName("NARA가 아닌 source는 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun ingest_unsupportedSource_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(source = "OTHER")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("I004"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("지원하지 않는 operation은 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun ingest_unsupportedOperation_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(operation = "unknownOperation")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("I004"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("requestParams가 JSON 객체가 아니면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun ingest_nonObjectRequestParams_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestParams = "[]")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("I004"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("payloadJson이 JSON 객체가 아니면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @ParameterizedTest
    @ValueSource(strings = ["[]", "null", "\"raw-payload\""])
    fun ingest_nonObjectPayloadJson_returnsBadRequest(payloadJson: String) {
        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(payloadJson = payloadJson)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("I004"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("fetchedAt이 없으면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun ingest_missingFetchedAt_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(fetchedAt = null)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("I004"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("깨진 JSON body는 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun ingest_malformedJson_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/industry-master/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"source": "NARA""""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun createResult(): IndustrySourcePayloadIngestResult =
        IndustrySourcePayloadIngestResult(
            sourcePayloadId = 101L,
            requestKey = REQUEST_KEY,
            status = IndustrySourcePayloadStatus.PROCESSED,
            receivedItemCount = 2,
            processedItemCount = 2,
            failedItemCount = 0,
            insertedCount = 1,
            updatedCount = 1,
            skippedCount = 0,
            duplicate = false,
            processingJobId = 201L,
        )

    private fun anyCommand(): IndustrySourcePayloadIngestCommand =
        any(IndustrySourcePayloadIngestCommand::class.java) ?: IndustrySourcePayloadIngestCommand(
            source = "NARA",
            operation = "getIndstrytyBaseLawrgltInfoList",
            requestKey = REQUEST_KEY,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = jsonMapper.readTree("""{"response":{}}"""),
            fetchedAt = OffsetDateTime.parse("2026-07-02T21:20:00+09:00"),
        )

    private fun validRequestJson(
        source: String = "NARA",
        operation: String = "getIndstrytyBaseLawrgltInfoList",
        requestParams: String = """{"pageNo": 1, "numOfRows": 3000}""",
        payloadJson: String = validPayloadJson(),
        fetchedAt: String? = "2026-07-02T21:20:00+09:00",
    ): String =
        """
        {
          "source": "$source",
          "operation": "$operation",
          "requestKey": "$REQUEST_KEY",
          "requestParams": $requestParams,
          "payloadJson": $payloadJson${fetchedAtField(fetchedAt)}
        }
        """.trimIndent()

    private fun fetchedAtField(fetchedAt: String?): String = fetchedAt?.let { ""","fetchedAt": "$it"""" } ?: ""

    private fun validPayloadJson(): String =
        """
        {
          "response": {
            "header": {
              "resultCode": "00",
              "resultMsg": "NORMAL SERVICE."
            },
            "body": {
              "items": {
                "item": [
                  {
                    "indstrytyCd": "0031",
                    "indstrytyNm": "전기공사업"
                  },
                  {
                    "indstrytyCd": "0036",
                    "indstrytyNm": "정보통신공사업"
                  }
                ]
              }
            }
          }
        }
        """.trimIndent()

    companion object {
        private const val REQUEST_KEY = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-02"
    }
}
