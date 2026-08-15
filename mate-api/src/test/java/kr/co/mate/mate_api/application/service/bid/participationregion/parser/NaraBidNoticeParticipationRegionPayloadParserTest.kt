package kr.co.mate.mate_api.application.service.bid.participationregion.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class NaraBidNoticeParticipationRegionPayloadParserTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val parser = NaraBidNoticeParticipationRegionPayloadParser()

    @Test
    @DisplayName("정상 배열 item은 공고번호, 공고차수, 제한순번, 참가가능지역명을 파싱한다")
    fun parse_arrayItems_returnsParsedItems() {
        val result = parser.parse(payloadWithItems(arrayItemsJson()))

        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.itemCount).isEqualTo(2)

        val first = result.parsedItems.first()
        assertThat(first.itemIndex).isZero()
        assertThat(first.bidNtceNo).isEqualTo("R25BK00989566")
        assertThat(first.bidNtceOrd).isEqualTo("000")
        assertThat(first.limitSequenceNo).isEqualTo(1)
        assertThat(first.rawRegionName).isEqualTo("전라남도 고흥군")
        assertThat(first.regionReferenceDate).isEqualTo(java.time.LocalDate.parse("2026-08-12"))
        assertThat(first.sourceItemKey).isEqualTo("R25BK00989566:000:1:전라남도 고흥군")
        assertThat(first.rawItemJson["prtcptPsblRgnNm"].stringValue()).isEqualTo("전라남도 고흥군")
    }

    @Test
    @DisplayName("단건 object item도 배열과 같은 중간 모델로 파싱한다")
    fun parse_objectItem_returnsSingleParsedItem() {
        val result = parser.parse(payloadWithItems("""{"item":${itemJson(regionName = "광주광역시")}}"""))

        assertThat(result.batchFailure).isNull()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems.single().rawRegionName).isEqualTo("광주광역시")
    }

    @Test
    @DisplayName("items가 빈 object면 처리할 item이 없는 정상 결과를 반환한다")
    fun parse_emptyItemsObject_returnsEmptyParsedResult() {
        val result = parser.parse(payloadWithItems("{}"))

        assertThat(result.batchFailure).isNull()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.itemCount).isZero()
    }

    @Test
    @DisplayName("items 자체가 배열이어도 item 목록으로 변환한다")
    fun parse_itemsArray_returnsParsedItems() {
        val result = parser.parse(payloadWithItems("[${itemJson(regionName = "대전광역시")}]"))

        assertThat(result.batchFailure).isNull()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems.single().rawRegionName).isEqualTo("대전광역시")
    }

    @Test
    @DisplayName("나라장터 envelope가 깨지면 batch failure를 반환한다")
    fun parse_invalidEnvelope_returnsBatchFailure() {
        val result = parser.parse(jsonMapper.readTree("""{"response":{"body":{}}}"""))

        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.batchFailure?.errorCode).isEqualTo(NaraBidNoticeParticipationRegionParseErrorCode.INVALID_ENVELOPE)
        assertThat(result.batchFailure?.errorField).isEqualTo("response.header")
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
                        ${itemJson(bidNtceNo = "")},
                        ${itemJson(bidNtceOrd = "")},
                        ${itemJson(regionName = "")},
                        ${itemJson(limitSequenceNo = "x")},
                        ${itemJson(registrationDate = "2026-02-30 10:00:00")}
                      ]
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result.batchFailure).isNull()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.itemFailures)
            .extracting<NaraBidNoticeParticipationRegionParseErrorCode> { it.errorCode }
            .containsExactly(
                NaraBidNoticeParticipationRegionParseErrorCode.ITEM_NOT_OBJECT,
                NaraBidNoticeParticipationRegionParseErrorCode.MISSING_BID_NOTICE_NO,
                NaraBidNoticeParticipationRegionParseErrorCode.MISSING_BID_NOTICE_ORDER,
                NaraBidNoticeParticipationRegionParseErrorCode.MISSING_REGION_NAME,
                NaraBidNoticeParticipationRegionParseErrorCode.INVALID_LIMIT_SEQUENCE_NO,
                NaraBidNoticeParticipationRegionParseErrorCode.INVALID_REGISTRATION_DATE,
            )
        assertThat(result.itemCount).isEqualTo(7)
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
            ${itemJson(limitSequenceNo = "2", regionName = "광주광역시")}
          ]
        }
        """.trimIndent()

    private fun itemJson(
        bidNtceNo: String = "R25BK00989566",
        bidNtceOrd: String = "000",
        limitSequenceNo: String = "1",
        regionName: String = "전라남도 고흥군",
        registrationDate: String = "2026-08-12 14:00:54",
    ): String =
        """
        {
          "bidNtceNo": "$bidNtceNo",
          "bidNtceOrd": "$bidNtceOrd",
          "lmtSno": "$limitSequenceNo",
          "prtcptPsblRgnNm": "$regionName",
          "rgstDt": "$registrationDate"
        }
        """.trimIndent()
}
