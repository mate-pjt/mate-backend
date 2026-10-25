package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.application.service.bid.attachment.NaraBidNoticeAttachmentUrlPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.BUSINESS_TYPE_MISMATCH
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_ATTACHMENT_PAIR
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_ATTACHMENT_URL
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_CHANGE_REASON
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_DATE_TIME
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_ENVELOPE
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_NOTICE_KIND
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_NUMBER
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_OFFICIAL_DISPLAY_METADATA
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_REANNOUNCEMENT_FLAG
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.INVALID_SOURCE_VERSION
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.ITEM_NOT_OBJECT
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.MISSING_BID_NOTICE_NO
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.MISSING_BID_NOTICE_ORDER
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParseErrorCode.NARA_RESULT_ERROR
import kr.co.mate.mate_api.application.service.bid.toUpsertCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class NaraBidNoticeListPayloadParserTest {
    private val parser =
        NaraBidNoticeListPayloadParser(
            NaraBidNoticeAttachmentUrlPolicy(),
            NaraBidNoticeListMetadataNormalizer(NaraBidNoticeDetailUrlPolicy()),
            NaraBidNoticeListDisplayMetadataNormalizer(),
            NaraBidNoticeOfficialMetadataNormalizer(),
        )
    private val jsonMapper = JsonMapper.builder().build()

    private fun parseConstruction(payload: JsonNode): NaraBidNoticeListParseResult = parser.parse(payload, BidType.CONSTRUCTION)

    @Test
    @DisplayName("계약방법 등급과 trim 전 원문은 parser에서 저장 요청까지 그대로 전달된다")
    fun parse_gradedContractMethod_passesDetailsToCommand() {
        val raw = "  제한경쟁(5등급)  "
        val item = validItem("GRADE-001", "00").replace("\"제한경쟁\"", "\"$raw\"")
        val result = parseConstruction(successPayload(""""items":[$item]"""))

        assertThat(result.itemFailures).isEmpty()
        val parsed = result.parsedItems.single()
        assertThat(parsed.contractMethodGrade).isEqualTo(5)
        assertThat(parsed.contractMethodRaw).isEqualTo(raw)
        assertThat(parsed.rawItemJson.path("cntrctCnclsMthdNm").stringValue()).isEqualTo(raw)
        val command = parsed.toUpsertCommand()
        assertThat(command.contractMethod).isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod.LIMITED)
        assertThat(command.contractMethodGrade).isEqualTo(5)
        assertThat(command.contractMethodRaw).isEqualTo(raw)
    }

    @Test
    @DisplayName("response가 없으면 INVALID_ENVELOPE batch failure를 반환한다")
    fun parse_missingResponse_returnsInvalidEnvelopeBatchFailure() {
        val result = parseConstruction(json("""{"notResponse":{}}"""))

        assertThat(result.hasBatchFailure).isTrue()
        assertThat(result.batchFailure?.errorCode).isEqualTo(INVALID_ENVELOPE)
        assertThat(result.batchFailure?.errorField).isEqualTo("response")
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
    }

    @Test
    @DisplayName("body.items 구조가 scalar이면 INVALID_ENVELOPE batch failure를 반환한다")
    fun parse_scalarItems_returnsInvalidEnvelopeBatchFailure() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":"bad"
                    """,
                ),
            )

        assertThat(result.hasBatchFailure).isTrue()
        assertThat(result.batchFailure?.errorCode).isEqualTo(INVALID_ENVELOPE)
        assertThat(result.batchFailure?.errorField).isEqualTo("response.body.items")
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
    }

    @Test
    @DisplayName("resultCode 03은 성공 응답으로 보고 빈 item 결과를 반환한다")
    fun parse_resultCode03_returnsSuccessfulEmptyResult() {
        val result = parseConstruction(payload(resultCode = "03", bodyJson = ""))

        assertThat(result.hasBatchFailure).isFalse()
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
    }

    @Test
    @DisplayName("resultCode 실패는 NARA_RESULT_ERROR batch failure를 반환한다")
    fun parse_failureResultCode_returnsNaraResultErrorBatchFailure() {
        val result =
            parseConstruction(
                payload(
                    resultCode = "99",
                    resultMsg = "ERROR",
                    bodyJson = """"items":{"item":${validItem("2026000001", "00")}}""",
                ),
            )

        assertThat(result.hasBatchFailure).isTrue()
        assertThat(result.batchFailure?.errorCode).isEqualTo(NARA_RESULT_ERROR)
        assertThat(result.batchFailure?.errorField).isEqualTo("response.header.resultCode")
        assertThat(result.batchFailure?.errorMessage).contains("resultCode=99", "resultMsg=ERROR")
        assertThat(result.parsedItems).isEmpty()
        assertThat(result.itemFailures).isEmpty()
    }

    @Test
    @DisplayName("items.item 배열은 item 순서와 sourceItemKey를 보존한다")
    fun parse_itemsItemArray_preservesIndexAndSourceItemKey() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        ${validItem("2026000001", "00")},
                        ${validItem("2026000002", "01")}
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.hasBatchFailure).isFalse()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems).extracting<Int> { it.itemIndex }.containsExactly(0, 1)
        assertThat(result.parsedItems)
            .extracting<String> { it.sourceItemKey }
            .containsExactly("2026000001:00", "2026000002:01")
        assertThat(result.parsedItems)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("2026000001", "2026000002")
    }

    @Test
    @DisplayName("items.item 객체는 단건 item으로 파싱한다")
    fun parse_itemsItemObject_returnsSingleParsedItem() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":${validItem("2026000001", "00")}
                    }
                    """,
                ),
            )

        assertThat(result.hasBatchFailure).isFalse()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems[0].itemIndex).isEqualTo(0)
        assertThat(result.parsedItems[0].sourceItemKey).isEqualTo("2026000001:00")
    }

    @Test
    @DisplayName("body.items 배열은 기존 client 응답 형태로 파싱한다")
    fun parse_bodyItemsArray_returnsParsedItems() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":[
                      ${validItem("2026000001", "00")},
                      ${validItem("2026000002", "01")}
                    ]
                    """,
                ),
            )

        assertThat(result.hasBatchFailure).isFalse()
        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems)
            .extracting<String> { it.sourceItemKey }
            .containsExactly("2026000001:00", "2026000002:01")
    }

    @ParameterizedTest
    @MethodSource("officialBusinessTypes")
    @DisplayName("공사·물품·용역 공식 업무구분은 기대 유형과 일치하면 parsed item에 보존한다")
    fun parse_matchingOfficialBusinessType_preservesExpectedBidType(expectedBusinessType: BidType) {
        val result =
            parser.parse(
                successPayload(
                    """
                    "items":{"item":${validItem("2026000001", "00", businessTypeJson = "\"${expectedBusinessType.description}\"")}}
                    """,
                ),
                expectedBusinessType,
            )

        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems.single().bidType).isEqualTo(expectedBusinessType)
    }

    @ParameterizedTest
    @MethodSource("absentBusinessTypeFields")
    @DisplayName("업무구분이 누락·null·공백이면 source operation의 기대 유형을 사용한다")
    fun parse_absentBusinessType_usesExpectedBidType(businessTypeJson: String?) {
        val result =
            parser.parse(
                successPayload(
                    """
                    "items":{"item":${validItem("2026000001", "00", businessTypeJson = businessTypeJson)}}
                    """,
                ),
                BidType.SERVICE,
            )

        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems.single().bidType).isEqualTo(BidType.SERVICE)
    }

    @Test
    @DisplayName("업무구분 불일치는 item만 격리하고 같은 페이지의 정상·공백 item은 계속 파싱한다")
    fun parse_mixedBusinessTypes_isolatesMismatchesAndContinues() {
        val result =
            parser.parse(
                successPayload(
                    """
                    "items":{"item":[
                      ${validItem("2026000001", "00", businessTypeJson = "\"물품\"")},
                      ${validItem("2026000002", "00", businessTypeJson = "\"공사\"")},
                      ${validItem("2026000003", "00", businessTypeJson = "\"기타\"")},
                      ${validItem("2026000004", "00", businessTypeJson = "\"   \"")}
                    ]}
                    """,
                ),
                BidType.GOODS,
            )

        assertThat(result.parsedItems)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("2026000001", "2026000004")
        assertThat(result.itemFailures).hasSize(2)
        assertThat(result.itemFailures).allSatisfy { failure ->
            assertThat(failure.errorCode).isEqualTo(BUSINESS_TYPE_MISMATCH)
            assertThat(failure.errorField).isEqualTo("bsnsDivNm")
        }
        assertThat(result.itemFailures)
            .extracting<String> { it.sourceItemKey }
            .containsExactly("2026000002:00", "2026000003:00")
    }

    @Test
    @DisplayName("bidNtceNo 누락 item은 MISSING_BID_NOTICE_NO 실패로 격리한다")
    fun parse_missingBidNoticeNo_isolatesItemFailureAndContinues() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        {"bidNtceOrd":"00","bidBeginDt":"2026-06-24 09:00:00"},
                        ${validItem("2026000002", "01")}
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.hasBatchFailure).isFalse()
        assertThat(result.itemFailures).hasSize(1)
        assertThat(result.itemFailures[0].itemIndex).isEqualTo(0)
        assertThat(result.itemFailures[0].errorCode).isEqualTo(MISSING_BID_NOTICE_NO)
        assertThat(result.itemFailures[0].errorField).isEqualTo("bidNtceNo")
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems[0].itemIndex).isEqualTo(1)
        assertThat(result.parsedItems[0].sourceItemKey).isEqualTo("2026000002:01")
    }

    @Test
    @DisplayName("bidNtceOrd 누락 item은 MISSING_BID_NOTICE_ORDER 실패로 격리한다")
    fun parse_missingBidNoticeOrder_returnsMissingOrderFailure() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        {"bidNtceNo":"2026000001","bidNtceOrd":" ","bidBeginDt":"2026-06-24 09:00:00"}
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.itemFailures).hasSize(1)
        assertThat(result.itemFailures[0].errorCode).isEqualTo(MISSING_BID_NOTICE_ORDER)
        assertThat(result.itemFailures[0].errorField).isEqualTo("bidNtceOrd")
        assertThat(result.itemFailures[0].sourceItemKey).isNull()
        assertThat(result.parsedItems).isEmpty()
    }

    @Test
    @DisplayName("날짜 형식 오류는 INVALID_DATE_TIME 실패로 격리한다")
    fun parse_invalidDateTime_isolatesItemFailureAndContinues() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        ${validItem("2026000001", "00", """"bidBeginDt":"bad-date"""")},
                        ${validItem("2026000002", "01")}
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.itemFailures).hasSize(1)
        assertThat(result.itemFailures[0].errorCode).isEqualTo(INVALID_DATE_TIME)
        assertThat(result.itemFailures[0].errorField).isEqualTo("bidBeginDt")
        assertThat(result.itemFailures[0].sourceItemKey).isEqualTo("2026000001:00")
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems[0].sourceItemKey).isEqualTo("2026000002:01")
    }

    @Test
    @DisplayName("잘못된 chgDt는 유효한 rgstDt가 있어도 원본 버전 실패로 격리하고 원문을 보존한다")
    fun parse_invalidChangedAt_doesNotFallbackAndPreservesRawItem() {
        val rawItem =
            """
            {
              "bidNtceNo":"2026000001",
              "bidNtceOrd":"00",
              "bidNtceNm":"테스트 공고",
              "bidNtceDt":"2026-06-24 08:00:00",
              "cntrctCnclsMthdNm":"제한경쟁",
              "ntceKindNm":"등록공고",
              "chgDt":"invalid",
              "rgstDt":"2026-06-24 08:00:00"
            }
            """.trimIndent()

        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":[$rawItem]}
                    """,
                ),
            )

        assertThat(result.parsedItems).isEmpty()
        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_SOURCE_VERSION)
        assertThat(failure.errorField).isEqualTo("chgDt")
        assertThat(failure.sourceItemKey).isEqualTo("2026000001:00")
        assertThat(failure.rawItemJson).isEqualTo(json(rawItem))
    }

    @Test
    @DisplayName("원본 버전 시각이 없는 item만 실패로 격리하고 같은 응답의 정상 item은 계속 파싱한다")
    fun parse_missingSourceVersion_isolatesFailureAndContinues() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        {
                          "bidNtceNo":"2026000001",
                          "bidNtceOrd":"00",
                          "bidNtceNm":"테스트 공고",
                          "bidNtceDt":"2026-06-24 08:00:00",
                          "cntrctCnclsMthdNm":"제한경쟁",
                          "ntceKindNm":"등록공고"
                        },
                        ${validItem("2026000002", "01")}
                      ]
                    }
                    """,
                ),
            )

        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_SOURCE_VERSION)
        assertThat(failure.errorField).isEqualTo("rgstDt")
        assertThat(failure.sourceItemKey).isEqualTo("2026000001:00")
        assertThat(result.parsedItems)
            .extracting<String> { it.sourceItemKey }
            .containsExactly("2026000002:01")
    }

    @Test
    @DisplayName("변경공고의 상태·변경 시각·원문 사유를 parsed item에 보존한다")
    fun parse_modifiedNotice_preservesChangeMetadata() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":[
                      ${
                        validItem(
                            "2026000001",
                            "00",
                            noticeKindName = "변경공고",
                            extraFields = """"chgDt":"2026-08-11 14:30:00","chgNtceRsn":"원문 정정 사유"""",
                        )
                    }
                    ]}
                    """,
                ),
            )

        assertThat(result.itemFailures).isEmpty()
        val item = result.parsedItems.single()
        assertThat(item.status).isEqualTo(BidNoticeStatus.MODIFIED)
        assertThat(item.noticeChangedAt).isEqualTo(OffsetDateTime.parse("2026-08-11T14:30:00+09:00"))
        assertThat(item.changeReason).isEqualTo("원문 정정 사유")
    }

    @Test
    @DisplayName("공식 재공고 여부와 정규화한 이전 공고번호를 parsed item에 보존한다")
    fun parse_officialReannouncement_preservesHistoryMetadata() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":[
                      ${validItem("2026000002", "00", extraFields = """"reNtceYn":"Y","befBidBbancNo":" 2026000001 """")}
                    ]}
                    """,
                ),
            )

        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems.single().isReannouncement).isTrue()
        assertThat(result.parsedItems.single().previousBidNoticeNo).isEqualTo("2026000001")
    }

    @Test
    @DisplayName("잘못된 재공고 여부와 이전 공고번호는 각각 item 실패로 격리한다")
    fun parse_invalidReannouncementMetadata_isolatesItemFailures() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":[
                      ${validItem("2026000001", "00", extraFields = """"reNtceYn":"YES"""")},
                      ${validItem("2026000002", "00", extraFields = """"befBidBbancNo":"2026 000001"""")},
                      ${validItem("2026000004", "00", extraFields = """"reNtceYn":true""")},
                      ${validItem("2026000003", "00")}
                    ]}
                    """,
                ),
            )

        assertThat(result.itemFailures.map { it.errorCode })
            .containsExactly(INVALID_REANNOUNCEMENT_FLAG, INVALID_PREVIOUS_BID_NOTICE_NO, INVALID_REANNOUNCEMENT_FLAG)
        assertThat(result.parsedItems.single().bidNtceNo).isEqualTo("2026000003")
    }

    @Test
    @DisplayName("잘못된 공고 종류 item을 격리하고 원문을 보존하며 정상 item은 계속 파싱한다")
    fun parse_invalidNoticeKind_isolatesFailureAndPreservesRawItem() {
        val invalidItem = validItem("2026000001", "00", noticeKindName = "임의공고")
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":[$invalidItem,${validItem("2026000002", "01")} ]}
                    """,
                ),
            )

        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_NOTICE_KIND)
        assertThat(failure.errorField).isEqualTo("ntceKindNm")
        assertThat(failure.sourceItemKey).isEqualTo("2026000001:00")
        assertThat(failure.rawItemJson).isEqualTo(json(invalidItem))
        assertThat(result.parsedItems.single().sourceItemKey).isEqualTo("2026000002:01")
    }

    @Test
    @DisplayName("4000자를 초과한 정정 사유 item을 격리하고 정상 item은 계속 파싱한다")
    fun parse_changeReasonOverLimit_isolatesFailureAndContinues() {
        val reason = "가".repeat(4_001)
        val invalidItem =
            validItem(
                "2026000001",
                "00",
                noticeKindName = "취소공고",
                extraFields = """"chgNtceRsn":"$reason"""",
            )
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":[$invalidItem,${validItem("2026000002", "01")} ]}
                    """,
                ),
            )

        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_CHANGE_REASON)
        assertThat(failure.errorField).isEqualTo("chgNtceRsn")
        assertThat(failure.rawItemJson).isEqualTo(json(invalidItem))
        assertThat(result.parsedItems.single().sourceItemKey).isEqualTo("2026000002:01")
    }

    @Test
    @DisplayName("숫자 형식 오류는 INVALID_NUMBER 실패로 격리한다")
    fun parse_invalidNumber_isolatesItemFailureAndContinues() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                        "item":[
                        ${invalidNumberItem()},
                        ${validItem("2026000002", "01")}
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.itemFailures).hasSize(1)
        assertThat(result.itemFailures[0].errorCode).isEqualTo(INVALID_NUMBER)
        assertThat(result.itemFailures[0].errorField).isEqualTo("presmptPrce")
        assertThat(result.itemFailures[0].sourceItemKey).isEqualTo("2026000001:00")
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems[0].sourceItemKey).isEqualTo("2026000002:01")
    }

    @Test
    @DisplayName("공식 표시 메타데이터를 parsed item에 연결하고 공사 예산 원천을 구분한다")
    fun parse_officialDisplayMetadata_mapsNormalizedValues() {
        val item =
            validItem(
                "2026000001",
                "00",
                extraFields =
                    """
                    "bdgtAmt":"3000",
                    "VAT":"200",
                    "intrbidYn":"N",
                    "rgnDutyJntcontrctYn":"N",
                    "cmmnSpldmdAgrmntClseDt":"2026-08-15 18:30"
                    """.trimIndent(),
            )

        val result = parseConstruction(successPayload(""""items":{"item":$item}"""))

        assertThat(result.itemFailures).isEmpty()
        val parsed = result.parsedItems.single()
        assertThat(parsed.amountMetadata.budgetAmount?.longValue()).isEqualTo(3_000L)
        assertThat(parsed.amountMetadata.estimatedPrice?.longValue()).isEqualTo(2_000L)
        assertThat(parsed.amountMetadata.vatAmount?.longValue()).isEqualTo(200L)
        assertThat(parsed.procedureMetadata.internationalBid).isFalse()
        assertThat(parsed.jointSupplyMetadata.regionalMandatoryRule?.name).isEqualTo("REFER_TO_NOTICE")
        assertThat(parsed.jointSupplyMetadata.agreementDeadlineAt?.second).isZero()
    }

    @Test
    @DisplayName("공식 표시 메타데이터 오류 item만 격리하고 raw 원문과 정상 item을 보존한다")
    fun parse_invalidOfficialDisplayMetadata_isolatesFailureAndContinues() {
        val invalid = validItem("2026000001", "00", extraFields = """"intrbidYn":"y"""")
        val normal = validItem("2026000002", "01")
        val result = parseConstruction(successPayload(""""items":{"item":[$invalid,$normal]}"""))

        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_OFFICIAL_DISPLAY_METADATA)
        assertThat(failure.errorField).isEqualTo("intrbidYn")
        assertThat(failure.sourceItemKey).isEqualTo("2026000001:00")
        assertThat(failure.rawItemJson.path("intrbidYn").stringValue()).isEqualTo("y")
        assertThat(result.parsedItems.single().sourceItemKey).isEqualTo("2026000002:01")
    }

    @Test
    @DisplayName("item이 객체가 아니면 ITEM_NOT_OBJECT 실패로 raw JSON을 보존한다")
    fun parse_nonObjectItem_returnsItemFailureWithRawJson() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        "bad-item",
                        ${validItem("2026000002", "01")}
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.itemFailures).hasSize(1)
        assertThat(result.itemFailures[0].itemIndex).isEqualTo(0)
        assertThat(result.itemFailures[0].errorCode).isEqualTo(ITEM_NOT_OBJECT)
        assertThat(result.itemFailures[0].rawItemJson.stringValue()).isEqualTo("bad-item")
        assertThat(result.parsedItems).hasSize(1)
        assertThat(result.parsedItems[0].itemIndex).isEqualTo(1)
    }

    @Test
    @DisplayName("1·5·10번 slot의 첨부파일을 순서와 원천 fileSeq를 바꾸지 않고 파싱한다")
    fun parse_sparseAttachmentSlots_preservesSlotOrderAndUrl() {
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{"item":${
                        validItem(
                            "2026000001",
                            "00",
                            extraFields =
                                """
                                "ntceSpecFileNm1":" 첫.pdf ",
                                "ntceSpecDocUrl1":" ${validAttachmentUrl(1)} ",
                                "ntceSpecFileNm5":"중간.hwpx",
                                "ntceSpecDocUrl5":"${validAttachmentUrl(77)}",
                                "ntceSpecFileNm10":"마지막.xlsx",
                                "ntceSpecDocUrl10":"${validAttachmentUrl(999)}"
                                """.trimIndent(),
                        )
                    }}
                    """,
                ),
            )

        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems.single().attachments)
            .extracting<Int> { it.fileOrder }
            .containsExactly(1, 5, 10)
        assertThat(result.parsedItems.single().attachments)
            .extracting<String> { it.fileName }
            .containsExactly("첫.pdf", "중간.hwpx", "마지막.xlsx")
        assertThat(
            result.parsedItems
                .single()
                .attachments[1]
                .fileUrl,
        ).contains("fileSeq=77")
    }

    @Test
    @DisplayName("10개 slot이 모두 존재해도 1부터 10까지 안정 정렬하고 명세 밖 11번은 저장하지 않는다")
    fun parse_maximumAttachmentSlots_keepsOnlyOfficialTenSlots() {
        val officialFields =
            (10 downTo 1).joinToString(",") { fileOrder ->
                "\"ntceSpecFileNm$fileOrder\":\"파일$fileOrder.pdf\"," +
                    "\"ntceSpecDocUrl$fileOrder\":\"${validAttachmentUrl(fileOrder)}\""
            }
        val fields =
            "$officialFields," +
                "\"ntceSpecFileNm11\":\"명세밖.pdf\"," +
                "\"ntceSpecDocUrl11\":\"${validAttachmentUrl(11)}\""
        val item = validItem("2026000001", "00", extraFields = fields)

        val result = parseConstruction(successPayload(""""items":{"item":$item}"""))

        assertThat(result.itemFailures).isEmpty()
        assertThat(result.parsedItems.single().attachments).hasSize(10)
        assertThat(result.parsedItems.single().attachments)
            .extracting<Int> { it.fileOrder }
            .containsExactlyElementsOf((1..10).toList())
        assertThat(result.parsedItems.single().attachments)
            .extracting<String> { it.fileName }
            .doesNotContain("명세밖.pdf")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidAttachmentPairs")
    @DisplayName("첨부파일명과 URL 중 한쪽만 존재하면 해당 item만 격리한다")
    fun parse_invalidAttachmentPair_isolatesItem(
        invalidFields: String,
        expectedField: String,
    ) {
        val invalid = validItem("2026000001", "00", extraFields = invalidFields)
        val normal = validItem("2026000002", "00")
        val result = parseConstruction(successPayload(""""items":{"item":[$invalid,$normal]}"""))

        assertThat(result.parsedItems).extracting<String> { it.bidNtceNo }.containsExactly("2026000002")
        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_ATTACHMENT_PAIR)
        assertThat(failure.errorField).isEqualTo(expectedField)
        assertThat(failure.sourceItemKey).isEqualTo("2026000001:00")
        assertThat(failure.rawItemJson.path("bidNtceNo").stringValue()).isEqualTo("2026000001")
    }

    @Test
    @DisplayName("첨부파일 URL 계약 위반은 INVALID_ATTACHMENT_URL로 item을 격리한다")
    fun parse_invalidAttachmentUrl_isolatesItemWithExactField() {
        val invalid =
            validItem(
                "2026000001",
                "00",
                extraFields =
                    """
                    "ntceSpecFileNm3":"공고.pdf",
                    "ntceSpecDocUrl3":"https://evil.example/download?bidPbancNo=2026000001&bidPbancOrd=00&fileSeq=3"
                    """.trimIndent(),
            )

        val result = parseConstruction(successPayload(""""items":{"item":$invalid}"""))

        val failure = result.itemFailures.single()
        assertThat(failure.errorCode).isEqualTo(INVALID_ATTACHMENT_URL)
        assertThat(failure.errorField).isEqualTo("ntceSpecDocUrl3")
        assertThat(failure.errorMessage).contains("host")
        assertThat(result.parsedItems).isEmpty()
    }

    @Test
    @DisplayName("첨부파일명 400자는 허용하고 401자는 item failure로 격리한다")
    fun parse_attachmentFileNameLengthBoundary_enforcesMaximum() {
        val valid =
            validItem(
                "2026000001",
                "00",
                extraFields =
                    """
                    "ntceSpecFileNm1":"${"가".repeat(400)}",
                    "ntceSpecDocUrl1":"${validAttachmentUrl(1)}"
                    """.trimIndent(),
            )
        val invalid =
            validItem(
                "2026000002",
                "00",
                extraFields =
                    """
                    "ntceSpecFileNm1":"${"가".repeat(401)}",
                    "ntceSpecDocUrl1":"${validAttachmentUrl(1, "2026000002")}"
                    """.trimIndent(),
            )

        val result = parseConstruction(successPayload(""""items":{"item":[$valid,$invalid]}"""))

        assertThat(
            result.parsedItems
                .single()
                .attachments
                .single()
                .fileName,
        ).hasSize(400)
        assertThat(result.itemFailures.single().errorCode).isEqualTo(INVALID_ATTACHMENT_PAIR)
        assertThat(result.itemFailures.single().errorField).isEqualTo("ntceSpecFileNm1")
    }

    @Test
    @DisplayName("실패 결과의 rawItemJson은 원본 item JSON 내용을 보존한다")
    fun parse_itemFailure_preservesRawItemJsonContent() {
        val invalidItem =
            json(
                """
                {
                  "bidNtceNo":"2026000001",
                  "bidNtceOrd":"00",
                  "bidNtceNm":"테스트 공고",
                  "bidNtceDt":"2026-06-24 08:00:00",
                  "cntrctCnclsMthdNm":"제한경쟁",
                  "bidBeginDt":"bad-date",
                  "unknownField":"keep-me",
                  "nested":{"value":"unchanged"}
                }
                """,
            )
        val result =
            parseConstruction(
                successPayload(
                    """
                    "items":{
                      "item":[
                        $invalidItem
                      ]
                    }
                    """,
                ),
            )

        assertThat(result.itemFailures).hasSize(1)
        assertThat(result.itemFailures[0].rawItemJson).isEqualTo(invalidItem)
        assertThat(
            result.itemFailures[0]
                .rawItemJson
                .path("unknownField")
                .stringValue(),
        ).isEqualTo("keep-me")
        assertThat(
            result.itemFailures[0]
                .rawItemJson
                .path("nested")
                .path("value")
                .stringValue(),
        ).isEqualTo("unchanged")
    }

    private fun successPayload(bodyJson: String): JsonNode = payload(bodyJson = bodyJson)

    private fun payload(
        resultCode: String = "00",
        resultMsg: String = "OK",
        bodyJson: String,
    ): JsonNode =
        json(
            """
            {
              "response":{
                "header":{
                  "resultCode":"$resultCode",
                  "resultMsg":"$resultMsg"
                },
                "body":{
                  $bodyJson
                }
              }
            }
            """,
        )

    private fun validItem(
        bidNtceNo: String,
        bidNtceOrd: String,
        overrideField: String? = null,
        businessTypeJson: String? = null,
        extraFields: String? = null,
        noticeKindName: String = "등록공고",
    ): String {
        val dateField = overrideField ?: """"bidBeginDt":"2026-06-24 09:00:00""""
        val businessTypeField = businessTypeJson?.let { ",\"bsnsDivNm\":$it" }.orEmpty()
        val additionalFields = extraFields?.let { ",$it" }.orEmpty()
        return """
            {
              "bidNtceNo":"$bidNtceNo",
              "bidNtceOrd":"$bidNtceOrd",
              "bidNtceNm":"테스트 공고",
              "bidNtceDt":"2026-06-24 08:00:00",
              "bidQlfctRgstDt":"2026-06-24 18:00:00",
              "cntrctCnclsMthdNm":"제한경쟁",
              "sucsfbidMthdNm":"적격심사",
              "ntceKindNm":"$noticeKindName",
              "rgstDt":"2026-06-24 08:00:00",
              $dateField,
              "bidClseDt":"2026-06-25 10:00:00",
              "opengDt":"2026-06-26 11:00:00",
              "asignBdgtAmt":"1000",
              "presmptPrce":"2000"$businessTypeField$additionalFields
            }
            """.trimIndent()
    }

    private fun invalidNumberItem(): String =
        """
        {
          "bidNtceNo":"2026000001",
          "bidNtceOrd":"00",
          "bidNtceNm":"테스트 공고",
          "bidNtceDt":"2026-06-24 08:00:00",
          "cntrctCnclsMthdNm":"제한경쟁",
          "bidBeginDt":"2026-06-24 09:00:00",
          "bidClseDt":"2026-06-25 10:00:00",
          "opengDt":"2026-06-26 11:00:00",
          "asignBdgtAmt":"1000",
          "presmptPrce":"12A"
        }
        """.trimIndent()

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    private fun validAttachmentUrl(
        fileSeq: Int,
        bidNtceNo: String = "2026000001",
    ): String =
        "https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do" +
            "?bidPbancNo=$bidNtceNo&bidPbancOrd=00&fileSeq=$fileSeq&fileType="

    companion object {
        @JvmStatic
        fun officialBusinessTypes(): List<BidType> = BidType.entries

        @JvmStatic
        fun absentBusinessTypeFields(): List<Arguments> =
            listOf(
                Arguments.of(null as String?),
                Arguments.of("null"),
                Arguments.of("\"\""),
                Arguments.of("\"   \""),
            )

        @JvmStatic
        fun invalidAttachmentPairs(): List<Arguments> =
            listOf(
                Arguments.of(
                    """"ntceSpecFileNm2":"공고.pdf"""",
                    "ntceSpecFileNm2,ntceSpecDocUrl2",
                ),
                Arguments.of(
                    """"ntceSpecDocUrl2":"https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do?bidPbancNo=2026000001&bidPbancOrd=00&fileSeq=2"""",
                    "ntceSpecFileNm2,ntceSpecDocUrl2",
                ),
                Arguments.of(
                    """"ntceSpecFileNm2":"   ","ntceSpecDocUrl2":"https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do?bidPbancNo=2026000001&bidPbancOrd=00&fileSeq=2"""",
                    "ntceSpecFileNm2,ntceSpecDocUrl2",
                ),
            )
    }
}
