package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.ArgumentMatchers.anyList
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
import java.time.LocalDateTime

@WebMvcTest(IndustryMasterInternalController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class IndustryMasterInternalControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: IndustryMasterUseCase

    @DisplayName("정상 bulk 요청은 200 OK와 저장 count를 반환하고 command 의미를 보존한다")
    @Test
    fun bulkUpsert_validRequest_returnsOkAndMapsCommands() {
        var capturedCommands: List<IndustryMasterUpsertCommand>? = null
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            capturedCommands = invocation.getArgument<List<IndustryMasterUpsertCommand>>(0)
            IndustryMasterUpsertResult(
                requestedCount = 2,
                insertedCount = 1,
                updatedCount = 1,
                skippedDeletedCount = 0,
            )
        }.`when`(useCase).upsertAll(anyCommandList())

        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.receivedCount").value(2))
            .andExpect(jsonPath("$.data.insertedCount").value(1))
            .andExpect(jsonPath("$.data.updatedCount").value(1))
            .andExpect(jsonPath("$.data.skippedCount").value(0))

        val commands = requireNotNull(capturedCommands)

        assertThat(commands).hasSize(2)

        val firstCommand = commands[0]
        assertThat(firstCommand.code).isEqualTo("0031")
        assertThat(firstCommand.name).isEqualTo("전기공사업")
        assertThat(firstCommand.classificationCode).isEqualTo("04")
        assertThat(firstCommand.classificationName).isEqualTo("전기/통신/소방")
        assertThat(firstCommand.baseLawName).isEqualTo("전기공사업법")
        assertThat(firstCommand.baseLawArticle).isEqualTo("제4조")
        assertThat(firstCommand.baseLawUrl).isEqualTo("https://example.com/law/electric")
        assertThat(firstCommand.relatedRegulation).isEqualTo("관련 규정 원문")
        assertThat(firstCommand.includedLicenseText).isEqualTo("포함 면허 원문")
        assertThat(firstCommand.isActive).isFalse()
        assertThat(firstCommand.registeredAt).isEqualTo(LocalDateTime.parse("2020-01-01T00:00:00"))
        assertThat(firstCommand.changedAt).isEqualTo(LocalDateTime.parse("2025-01-01T00:00:00"))
        assertThat(firstCommand.categoryCodes).containsExactly("ELECTRIC_COMM_FIRE")

        val secondCommand = commands[1]
        assertThat(secondCommand.code).isEqualTo("9999")
        assertThat(secondCommand.name).isEqualTo("미분류업")
        assertThat(secondCommand.registeredAt).isNull()
        assertThat(secondCommand.changedAt).isNull()
        assertThat(secondCommand.categoryCodes).containsExactly("ETC")
    }

    @DisplayName("NARA가 아닌 source는 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun bulkUpsert_unsupportedSource_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace(""""source": "NARA"""", """"source": "OTHER"""")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("지원하지 않는 operation은 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun bulkUpsert_unsupportedOperation_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace("getIndstrytyBaseLawrgltInfoList", "unknownOperation")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("items가 비어 있으면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun bulkUpsert_emptyItems_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(itemsJson = "[]")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("item code가 blank이면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun bulkUpsert_blankItemCode_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace(""""code": "0031"""", """"code": "   """")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("item name이 blank이면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun bulkUpsert_blankItemName_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace(""""name": "전기공사업"""", """"name": "   """")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("DB 컬럼보다 긴 item 필드는 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @ParameterizedTest(name = "{0} 필드가 {1}자를 넘으면 400을 반환한다")
    @CsvSource(
        value = [
            "code,20",
            "classificationCode,20",
            "classificationName,100",
            "baseLawName,200",
            "baseLawArticle,200",
        ],
    )
    fun bulkUpsert_itemFieldTooLong_returnsBadRequest(
        fieldName: String,
        maxLength: Int,
    ) {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(itemsJson = singleItemJson(fieldName, "A".repeat(maxLength + 1)))),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @DisplayName("깨진 JSON body는 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    @Test
    fun bulkUpsert_malformedJson_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/industries/bulk-upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"source": "NARA""""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun anyCommandList(): List<IndustryMasterUpsertCommand> = anyList<IndustryMasterUpsertCommand>() ?: emptyList()

    private fun validRequestJson(itemsJson: String = validItemsJson()): String =
        """
        {
          "requestKey": "$REQUEST_KEY",
          "source": "NARA",
          "operation": "getIndstrytyBaseLawrgltInfoList",
          "collectedAt": "2026-07-02T21:20:00",
          "items": $itemsJson
        }
        """.trimIndent()

    private fun validItemsJson(): String =
        """
        [
          {
            "code": "0031",
            "name": "전기공사업",
            "classificationCode": "04",
            "classificationName": "전기/통신/소방",
            "baseLawName": "전기공사업법",
            "baseLawArticle": "제4조",
            "baseLawUrl": "https://example.com/law/electric",
            "relatedRegulation": "관련 규정 원문",
            "includedLicenseText": "포함 면허 원문",
            "active": false,
            "registeredAt": "2020-01-01T00:00:00",
            "changedAt": "2025-01-01T00:00:00",
            "categoryCodes": ["ELECTRIC_COMM_FIRE"]
          },
          {
            "code": "9999",
            "name": "미분류업",
            "categoryCodes": []
          }
        ]
        """.trimIndent()

    private fun singleItemJson(
        fieldName: String,
        fieldValue: String,
    ): String =
        """
        [
          {
            "code": "0031",
            "name": "전기공사업",
            "classificationCode": "04",
            "classificationName": "전기/통신/소방",
            "baseLawName": "전기공사업법",
            "baseLawArticle": "제4조",
            "baseLawUrl": "https://example.com/law/electric",
            "$fieldName": "$fieldValue",
            "categoryCodes": ["ELECTRIC_COMM_FIRE"]
          }
        ]
        """.trimIndent()

    companion object {
        private const val REQUEST_KEY = "nara-industry-master:2026-07-02:001"
    }
}
