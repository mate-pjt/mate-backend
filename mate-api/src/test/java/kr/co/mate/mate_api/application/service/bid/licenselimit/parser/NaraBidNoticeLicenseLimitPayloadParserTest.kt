package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidNoticeLicenseLimitPayloadParserTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val parser = NaraBidNoticeLicenseLimitPayloadParser()

    @Test
    @DisplayName("정상 배열 item은 제한그룹, 제한순번, 요구면허, 허용업종 후보를 파싱한다")
    fun parse_arrayItems_returnsParsedItems() {
        val result = parser.parse(payloadWithItems(arrayItemsJson()))

        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.itemCount).isEqualTo(2)

        val first = result.parsedItems.first()
        assertThat(first.itemIndex).isZero()
        assertThat(first.bidNtceNo).isEqualTo("R25BK00937461")
        assertThat(first.bidNtceOrd).isEqualTo("000")
        assertThat(first.sourceItemKey).isEqualTo("R25BK00937461:000:1:1")
        assertThat(first.groupNo).isEqualTo(1)
        assertThat(first.sequenceNo).isEqualTo(1)
        assertThat(first.requiredLicense?.rawText).isEqualTo("전기공사업/0037")
        assertThat(first.requiredLicense?.name).isEqualTo("전기공사업")
        assertThat(first.requiredLicense?.code).isEqualTo("0037")
        assertThat(first.allowedIndustries)
            .extracting<String> { it.code }
            .containsExactly("0036", "0001")
        assertThat(first.majorFieldRaw).isEqualTo("[1^토공사]")
        assertThat(first.rawLicenseName).isEqualTo("전기공사업/0037")
        assertThat(first.rawAllowedIndustryList).isEqualTo("[정보통신공사업/0036],[토목공사업/0001]")
        assertThat(first.rawItemJson["bidNtceNo"].stringValue()).isEqualTo("R25BK00937461")
    }

    @Test
    @DisplayName("단건 object item도 배열과 같은 중간 모델로 파싱한다")
    fun parse_objectItem_returnsSingleParsedItem() {
        val result =
            parser.parse(
                payloadWithItems("""{"item":${itemJson(groupNo = "2", sequenceNo = "3", licenseName = "정보통신공사업/0036")}}"""),
            )

        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems.single().sourceItemKey).isEqualTo("R25BK00937461:000:2:3")
        assertThat(
            result.parsedItems
                .single()
                .requiredLicense
                ?.name,
        ).isEqualTo("정보통신공사업")
        assertThat(
            result.parsedItems
                .single()
                .requiredLicense
                ?.code,
        ).isEqualTo("0036")
    }

    @Test
    @DisplayName("나라장터 envelope가 깨지면 batch failure를 반환한다")
    fun parse_invalidEnvelope_returnsBatchFailure() {
        val result = parser.parse(jsonMapper.readTree("""{"response":{"body":{}}}"""))

        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.batchFailure?.errorCode).isEqualTo(NaraBidNoticeLicenseLimitParseErrorCode.INVALID_ENVELOPE)
        assertThat(result.batchFailure?.errorField).isEqualTo("response.header")
    }

    @Test
    @DisplayName("나라장터 resultCode가 정상이 아니면 batch failure를 반환한다")
    fun parse_naraErrorResult_returnsBatchFailure() {
        val result =
            parser.parse(
                jsonMapper.readTree(
                    """
                    {
                      "response": {
                        "header": {"resultCode": "99", "resultMsg": "ERROR"},
                        "body": {"items": {"item": []}}
                      }
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result.batchFailure?.errorCode).isEqualTo(NaraBidNoticeLicenseLimitParseErrorCode.NARA_RESULT_ERROR)
        assertThat(result.batchFailure?.errorField).isEqualTo("response.header.resultCode")
        assertThat(result.itemCount).isZero()
    }

    @Test
    @DisplayName("item 단위 오류는 item failure로 분리하고 정상 item은 유지한다")
    fun parse_invalidItems_returnsItemFailuresWithParsedItems() {
        val result =
            parser.parse(
                payloadWithItems(
                    """
                    {
                      "item": [
                        ${itemJson()},
                        "not-object",
                        ${itemJson(bidNtceNo = "", groupNo = "1", sequenceNo = "1")},
                        ${itemJson(groupNo = "0", sequenceNo = "1")},
                        ${itemJson(groupNo = "1", sequenceNo = "x")}
                      ]
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result.batchFailure).isNull()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.itemFailures)
            .extracting<NaraBidNoticeLicenseLimitParseErrorCode> { it.errorCode }
            .containsExactly(
                NaraBidNoticeLicenseLimitParseErrorCode.ITEM_NOT_OBJECT,
                NaraBidNoticeLicenseLimitParseErrorCode.MISSING_BID_NOTICE_NO,
                NaraBidNoticeLicenseLimitParseErrorCode.INVALID_GROUP_NO,
                NaraBidNoticeLicenseLimitParseErrorCode.INVALID_SEQUENCE_NO,
            )
        assertThat(result.itemCount).isEqualTo(5)
    }

    private fun payloadWithItems(itemsJson: String) =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {
                  "resultCode": "00",
                  "resultMsg": "NORMAL SERVICE."
                },
                "body": {
                  "items": $itemsJson
                }
              }
            }
            """.trimIndent(),
        )

    private fun arrayItemsJson(): String =
        """
        {
          "item": [
            ${itemJson()},
            ${itemJson(groupNo = "1", sequenceNo = "2", licenseName = "소프트웨어사업자/1468", allowed = "")}
          ]
        }
        """.trimIndent()

    private fun itemJson(
        bidNtceNo: String = "R25BK00937461",
        groupNo: String = "1",
        sequenceNo: String = "1",
        licenseName: String = "전기공사업/0037",
        allowed: String = "[정보통신공사업/0036],[토목공사업/0001]",
    ): String =
        """
        {
          "bidNtceNo": "$bidNtceNo",
          "bidNtceOrd": "000",
          "lmtGrpNo": "$groupNo",
          "lmtSno": "$sequenceNo",
          "lcnsLmtNm": "$licenseName",
          "permsnIndstrytyList": "$allowed",
          "indstrytyMfrcFldList": "[1^토공사]"
        }
        """.trimIndent()
}
