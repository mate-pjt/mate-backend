package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeListSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeListSourcePayloadIngestResponse
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.JsonTest
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.time.OffsetDateTime
import java.time.ZoneOffset

@JsonTest
class BidNoticeListSourcePayloadIngestJsonTest {
    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @DisplayName("완전한 INCREMENTAL 요청 JSON은 모든 필드를 가진 DTO로 변환된다")
    @Test
    fun deserialize_completeIncrementalRequest_preservesAllFields() {
        val request = deserialize(validRequestJson())

        assertThat(request.source).isEqualTo("NARA")
        assertThat(request.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
        assertThat(request.collectionMode).isEqualTo(SourceCollectionMode.INCREMENTAL)
        assertThat(request.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(request.requestParams["pageNo"].asInt()).isEqualTo(1)
        assertThat(request.requestParams["filters"]["region"].stringValue()).isEqualTo("서울")
        assertThat(request.payloadJson["response"]["body"]["items"]["item"]).hasSize(2)
        assertThat(request.payloadJson["response"]["body"]["items"]["item"][1]["bidNtceNo"].stringValue())
            .isEqualTo("202606180002")
        assertThat(request.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-18T03:00:00+09:00"))
    }

    @DisplayName("BACKFILL 요청 JSON은 BACKFILL enum으로 변환된다")
    @Test
    fun deserialize_backfillRequest_mapsCollectionMode() {
        val requestJson = validRequestNode().put("collectionMode", "BACKFILL")

        val request = deserialize(jsonMapper.writeValueAsString(requestJson))

        assertThat(request.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
    }

    @DisplayName("지원하지 않거나 대소문자가 잘못된 enum 값은 역직렬화에 실패한다")
    @ParameterizedTest(name = "{0}={1}")
    @CsvSource(
        "operation, UNKNOWN_OPERATION",
        "operation, get_bid_pblanc_list_info_cnstwk",
        "collectionMode, FULL_SYNC",
        "collectionMode, incremental",
    )
    fun deserialize_invalidEnumValue_throwsJacksonException(
        field: String,
        value: String,
    ) {
        val requestJson = validRequestNode().put(field, value)

        assertThatThrownBy {
            deserialize(jsonMapper.writeValueAsString(requestJson))
        }.isInstanceOf(JacksonException::class.java)
    }

    @DisplayName("필수 필드가 누락되면 역직렬화에 실패한다")
    @ParameterizedTest(name = "missing {0}")
    @ValueSource(
        strings = [
            "source",
            "operation",
            "collectionMode",
            "requestKey",
            "requestParams",
            "payloadJson",
            "fetchedAt",
        ],
    )
    fun deserialize_missingRequiredField_throwsJacksonException(field: String) {
        val requestJson = validRequestNode().remove(field)

        assertThatThrownBy {
            deserialize(jsonMapper.writeValueAsString(requestJson))
        }.isInstanceOf(JacksonException::class.java)
    }

    @DisplayName("JsonNode 필드의 JSON null은 NullNode로 변환된다")
    @ParameterizedTest(name = "null {0}")
    @ValueSource(strings = ["requestParams", "payloadJson"])
    fun deserialize_nullJsonNodeField_mapsToNullNode(field: String) {
        val requestJson = validRequestNode().putNull(field)

        val request = deserialize(jsonMapper.writeValueAsString(requestJson))
        val node = if (field == "requestParams") request.requestParams else request.payloadJson

        assertThat(node.isNull).isTrue()
    }

    @DisplayName("필수 필드가 null이면 역직렬화에 실패한다")
    @ParameterizedTest(name = "null {0}")
    @ValueSource(
        strings = [
            "source",
            "operation",
            "collectionMode",
            "requestKey",
            "fetchedAt",
        ],
    )
    fun deserialize_nullRequiredField_throwsJacksonException(field: String) {
        val requestJson = validRequestNode().putNull(field)

        assertThatThrownBy {
            deserialize(jsonMapper.writeValueAsString(requestJson))
        }.isInstanceOf(JacksonException::class.java)
    }

    @DisplayName("UTC fetchedAt은 UTC offset을 보존한다")
    @Test
    fun deserialize_utcFetchedAt_preservesUtcOffset() {
        val requestJson = validRequestNode().put("fetchedAt", "2026-06-17T18:00:00Z")

        val request = deserialize(jsonMapper.writeValueAsString(requestJson))

        assertThat(request.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-17T18:00:00Z"))
        assertThat(request.fetchedAt.offset).isEqualTo(ZoneOffset.UTC)
    }

    @DisplayName("offset이 없거나 날짜가 잘못된 fetchedAt은 역직렬화에 실패한다")
    @ParameterizedTest(name = "fetchedAt={0}")
    @ValueSource(
        strings = [
            "2026-06-18T03:00:00",
            "2026-02-30T03:00:00+09:00",
        ],
    )
    fun deserialize_invalidFetchedAt_throwsJacksonException(fetchedAt: String) {
        val requestJson = validRequestNode().put("fetchedAt", fetchedAt)

        assertThatThrownBy {
            deserialize(jsonMapper.writeValueAsString(requestJson))
        }.isInstanceOf(JacksonException::class.java)
    }

    @DisplayName("response JSON은 모든 계약 필드와 duplicate boolean을 포함한다")
    @ParameterizedTest(name = "duplicate={0}")
    @ValueSource(booleans = [false, true])
    fun serialize_responseDto_writesContractFields(duplicate: Boolean) {
        val response =
            BidNoticeListSourcePayloadIngestResponse(
                id = 101L,
                requestKey = REQUEST_KEY,
                status = NaraSourcePayloadJobStatus.RECEIVED,
                duplicate = duplicate,
            )

        val json = jsonMapper.readTree(jsonMapper.writeValueAsString(response))

        assertThat(json["id"].isIntegralNumber).isTrue()
        assertThat(json["id"].asLong()).isEqualTo(101L)
        assertThat(json["requestKey"].stringValue()).isEqualTo(REQUEST_KEY)
        assertThat(json["status"].stringValue()).isEqualTo("RECEIVED")
        assertThat(json["duplicate"].isBoolean).isTrue()
        assertThat(json["duplicate"].asBoolean()).isEqualTo(duplicate)
    }

    @DisplayName("공통 Job 상태 enum을 사용해도 기존 HTTP 상태 문자열을 그대로 직렬화한다")
    @ParameterizedTest(name = "status={0}")
    @EnumSource(NaraSourcePayloadJobStatus::class)
    fun serialize_commonJobStatus_preservesExistingStatusString(status: NaraSourcePayloadJobStatus) {
        val response = BidNoticeListSourcePayloadIngestResponse(101L, REQUEST_KEY, status, false)

        val json = jsonMapper.readTree(jsonMapper.writeValueAsString(response))

        assertThat(json["status"].stringValue()).isEqualTo(status.name)
    }

    private fun deserialize(json: String): BidNoticeListSourcePayloadIngestRequest =
        jsonMapper.readValue(json, BidNoticeListSourcePayloadIngestRequest::class.java)

    private fun validRequestNode(): ObjectNode = jsonMapper.readTree(validRequestJson()) as ObjectNode

    private fun validRequestJson(): String =
        """
        {
          "source": "NARA",
          "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
          "collectionMode": "INCREMENTAL",
          "requestKey": "$REQUEST_KEY",
          "requestParams": {
            "pageNo": 1,
            "filters": {
              "region": "서울"
            }
          },
          "payloadJson": {
            "response": {
              "body": {
                "items": {
                  "item": [
                    {"bidNtceNo": "202606180001"},
                    {"bidNtceNo": "202606180002"}
                  ]
                }
              }
            }
          },
          "fetchedAt": "2026-06-18T03:00:00+09:00"
        }
        """.trimIndent()

    companion object {
        private const val REQUEST_KEY = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:page=1"
    }
}
