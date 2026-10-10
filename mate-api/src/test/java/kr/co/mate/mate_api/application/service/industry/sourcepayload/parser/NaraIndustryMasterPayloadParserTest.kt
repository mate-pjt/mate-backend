package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime

class NaraIndustryMasterPayloadParserTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val parser = NaraIndustryMasterPayloadParser(NaraIndustryInclusionRelationParser())

    @Test
    @DisplayName("정상 items.item 배열은 업종 마스터 의미로 파싱된다")
    fun parse_validItemArray_returnsParsedItems() {
        val result = parser.parse(validPayload(itemsJson = validItemsArrayJson()))

        assertThat(result.isSuccess).isTrue()
        assertThat(result.batchFailure).isNull()
        assertThat(result.parsedItems).hasSize(2)

        val first = result.parsedItems[0]
        assertThat(first.itemIndex).isZero()
        assertThat(first.code).isEqualTo("0031")
        assertThat(first.name).isEqualTo("전기공사업")
        assertThat(first.classificationCode).isEqualTo("04")
        assertThat(first.classificationName).isEqualTo("전기/통신/소방")
        assertThat(first.baseLawName).isEqualTo("전기공사업법")
        assertThat(first.baseLawArticle).isEqualTo("제4조")
        assertThat(first.baseLawUrl).isEqualTo("https://example.com/law/electric")
        assertThat(first.relatedRegulation).isEqualTo("관련 규정 원문")
        assertThat(first.includedLicenseText).isEqualTo("[1^0037^전기공사업^0031^전기공사업]")
        assertThat(first.isActive).isFalse()
        assertThat(first.registeredAt).isEqualTo(LocalDateTime.parse("2020-01-01T00:00:00"))
        assertThat(first.changedAt).isEqualTo(LocalDateTime.parse("2025-01-01T00:00:00"))
        assertThat(first.categoryCodes).containsExactly("ETC")

        val second = result.parsedItems[1]
        assertThat(second.itemIndex).isEqualTo(1)
        assertThat(second.code).isEqualTo("0036")
        assertThat(second.name).isEqualTo("정보통신공사업")
        assertThat(second.classificationCode).isEqualTo("05")
        assertThat(second.classificationName).isEqualTo("정보통신")
        assertThat(second.baseLawName).isEqualTo("정보통신공사업법")
        assertThat(second.baseLawArticle).isEqualTo("제14조")
        assertThat(second.isActive).isTrue()
        assertThat(second.registeredAt).isEqualTo(LocalDateTime.parse("2024-07-01T12:30:45"))
        assertThat(second.changedAt).isEqualTo(LocalDateTime.parse("2024-07-02T00:00:00"))
        assertThat(second.categoryCodes).containsExactly("ETC")
    }

    @Test
    @DisplayName("단건 items.item 객체는 업종 item 1개로 파싱된다")
    fun parse_singleItemObject_returnsOneParsedItem() {
        val result = parser.parse(validPayload(itemsJson = """{"item": ${singleItemJson()}}"""))

        assertThat(result.isSuccess).isTrue()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems.single().itemIndex).isZero()
        assertThat(result.parsedItems.single().code).isEqualTo("0031")
        assertThat(result.parsedItems.single().name).isEqualTo("전기공사업")
    }

    @Test
    @DisplayName("null items는 정상 빈 페이지로 처리하지 않는다")
    fun parse_missingItems_returnsBatchFailure() {
        val result = parser.parse(validPayload(itemsJson = "null"))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemCount).isZero()
    }

    @Test
    @DisplayName("response envelope가 없으면 batch failure를 반환한다")
    fun parse_missingResponse_returnsBatchFailure() {
        val result = parser.parse(json("""{"header":{"resultCode":"00"}}"""))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.batchFailure?.errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.INVALID_ENVELOPE)
        assertThat(result.batchFailure?.errorField).isEqualTo("response")
    }

    @Test
    @DisplayName("나라장터 resultCode가 정상 코드가 아니면 batch failure를 반환한다")
    fun parse_naraResultError_returnsBatchFailure() {
        val result = parser.parse(validPayload(resultCode = "99", resultMsg = "SERVICE ERROR"))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.batchFailure?.errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.NARA_RESULT_ERROR)
        assertThat(result.batchFailure?.errorField).isEqualTo("response.header.resultCode")
        assertThat(result.batchFailure?.errorMessage).doesNotContain("99")
        assertThat(result.batchFailure?.errorMessage).doesNotContain("SERVICE ERROR")
    }

    @Test
    @DisplayName("item이 JSON 객체가 아니면 batch failure를 반환한다")
    fun parse_nonObjectItem_returnsBatchFailure() {
        val result = parser.parse(validPayload(itemsJson = """{"item": ["raw-item"]}"""))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.ITEM_NOT_OBJECT)
        assertThat(result.itemFailures.single().errorField).isEqualTo("items")
    }

    @Test
    @DisplayName("업종 코드가 없으면 batch failure를 반환한다")
    fun parse_missingIndustryCode_returnsBatchFailure() {
        val result = parser.parse(validPayload(itemsJson = """{"item": {"indstrytyNm": "전기공사업"}}"""))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.MISSING_INDUSTRY_CODE)
        assertThat(result.itemFailures.single().errorField).isEqualTo("indstrytyCd")
    }

    @Test
    @DisplayName("item 목록 중 필수값이 누락되면 실패 결과에도 원문 item 수를 보존한다")
    fun parse_missingIndustryCodeInItemArray_keepsRawItemCount() {
        val result =
            parser.parse(
                validPayload(
                    itemsJson =
                        """
                        {
                          "item": [
                            ${singleItemJson()},
                            {"indstrytyNm": "정보통신공사업"}
                          ]
                        }
                        """.trimIndent(),
                ),
            )

        assertThat(result.isSuccess).isFalse()
        assertThat(result.itemCount).isEqualTo(2)
        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.MISSING_INDUSTRY_CODE)
    }

    @Test
    @DisplayName("업종명이 없으면 batch failure를 반환한다")
    fun parse_missingIndustryName_returnsBatchFailure() {
        val result = parser.parse(validPayload(itemsJson = """{"item": {"indstrytyCd": "0031"}}"""))

        assertThat(result.isSuccess).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.MISSING_INDUSTRY_NAME)
        assertThat(result.itemFailures.single().errorField).isEqualTo("indstrytyNm")
    }

    @Test
    fun mixedItems_keepValidBasicInfoAndRelationFailurePositions() {
        val result =
            parser.parse(
                validPayload(
                    itemsJson = """[
            {"indstrytyCd":"0001","indstrytyNm":"업종A"},
            {"indstrytyNm":"누락"},
            {"indstrytyCd":"0003","indstrytyNm":"업종B","inclsnLcns":"[1^0001^^0003^]"},
            false
        ]""",
                ),
            )
        assertThat(result.itemCount).isEqualTo(4)
        assertThat(result.parsedItems.map { it.code }).containsExactly("0001", "0003")
        assertThat(result.failedItemCount).isEqualTo(3)
        assertThat(result.deferredRelationItemCount).isEqualTo(1)
        assertThat(result.itemFailures.filter { it.scope == "RELATION" }.map { it.groupIndex }).containsExactly(1, 1)
        assertThat(result.parsedItems.last().relationDeferred).isTrue()
        assertThat(result.parsedItems.last().inclusionRelations).isEmpty()
    }

    @Test
    fun duplicateCodes_failBothPositionsAndPreserveUnrelatedItem() {
        val result =
            parser.parse(
                validPayload(
                    itemsJson = """[
            {"indstrytyCd":"0001","indstrytyNm":"A"},
            {"indstrytyCd":"0001","indstrytyNm":"A"},
            {"indstrytyCd":"0002","indstrytyNm":"B"}
        ]""",
                ),
            )
        assertThat(result.parsedItems.map { it.code }).containsExactly("0002")
        assertThat(result.itemFailures.map { it.itemIndex }).containsExactly(0, 1)
        assertThat(result.itemFailures.map { it.errorCode }).containsOnly(NaraIndustryMasterParseErrorCode.DUPLICATE_INDUSTRY_CODE)
    }

    @Test
    fun nonStringRelations_areDeferredAndCannotClearStoredText() {
        listOf("[]", "{}", "1", "true").forEach { relation ->
            val result = parser.parse(validPayload(itemsJson = """[{"indstrytyCd":"0001","indstrytyNm":"A","inclsnLcns":$relation}]"""))
            assertThat(result.parsedItems.single().includedLicenseTextValid).isFalse()
            assertThat(result.parsedItems.single().relationDeferred).isTrue()
            assertThat(result.failedItemCount).isEqualTo(1)
        }
    }

    @Test
    fun malformedItems_areNotEmptySuccess() {
        listOf("null", "{}", "\"bad\"", """{"item":null}""").forEach { items ->
            assertThat(parser.parse(validPayload(itemsJson = items)).batchFailure).isNotNull()
        }
        listOf("[]", """{"item":[]}""").forEach { items ->
            assertThat(parser.parse(validPayload(itemsJson = items)).isSuccess).isTrue()
        }
    }

    @Test
    fun fieldLength_isIsolatedBeforeDatabaseWrite() {
        val result =
            parser.parse(
                validPayload(
                    itemsJson = """[
            {"indstrytyCd":"${"x".repeat(21)}","indstrytyNm":"A"},
            {"indstrytyCd":"0002","indstrytyNm":"B"}
        ]""",
                ),
            )
        assertThat(result.parsedItems.map { it.code }).containsExactly("0002")
        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraIndustryMasterParseErrorCode.INVALID_FIELD)
    }

    private fun validPayload(
        resultCode: String = "00",
        resultMsg: String = "NORMAL SERVICE.",
        itemsJson: String = validItemsArrayJson(),
    ): JsonNode =
        json(
            """
            {
              "response": {
                "header": {
                  "resultCode": "$resultCode",
                  "resultMsg": "$resultMsg"
                },
                "body": {
                  "items": $itemsJson
                }
              }
            }
            """.trimIndent(),
        )

    private fun validItemsArrayJson(): String =
        """
        {
          "item": [
            ${singleItemJson()},
            {
              "indstrytyCd": "0036",
              "indstrytyNm": "정보통신공사업",
              "indstrytyClsfcCd": "05",
              "indstrytyClsfcNm": "정보통신",
              "baseLawordNm": "정보통신공사업법",
              "baseLawordArtclClauseNm": "제14조",
              "indstrytyUseYn": "Y",
              "indstrytyRgstDt": "20240701123045",
              "indstrytyChgDt": "20240702"
            }
          ]
        }
        """.trimIndent()

    private fun singleItemJson(): String =
        """
        {
          "indstrytyCd": "0031",
          "indstrytyNm": "전기공사업",
          "indstrytyClCd": "04",
          "indstrytyClNm": "전기/통신/소방",
          "bsisLawNm": "전기공사업법",
          "bsisLawArtclClauseNm": "제4조",
          "baseLawordUrl": "https://example.com/law/electric",
          "rltnRgltCntnts": "관련 규정 원문",
          "inclsnLcns": "[1^0037^전기공사업^0031^전기공사업]",
          "indstrytyUseYn": "N",
          "indstrytyRgstDt": "2020-01-01T00:00:00",
          "indstrytyChgDt": "2025-01-01 00:00:00"
        }
        """.trimIndent()

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)
}
