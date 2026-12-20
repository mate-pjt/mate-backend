package kr.co.mate.mate_api.application.service.bid.baseamount.parser

import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class NaraBidNoticeBaseAmountPayloadParserTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val parser =
        NaraBidNoticeBaseAmountPayloadParser(
            Clock.fixed(Instant.parse("2026-07-25T01:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    @DisplayName("단건 응답에서 같은 공고번호의 다른 차수는 제외하고 다른 공고번호는 실패로 격리한다")
    fun parse_bidNoticeScope_classifiesUnexpectedItems() {
        val result =
            parser.parse(
                payloadJson =
                    successPayload(
                        """
                        [
                          ${baseAmountItem("R26BK000001", "000")},
                          ${baseAmountItem("R26BK000001", "001")},
                          ${baseAmountItem("R26BK999999", "000")}
                        ]
                        """.trimIndent(),
                    ),
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                businessType = BidType.CONSTRUCTION,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = FETCHED_AT,
                definitions = definitions(),
            )

        assertThat(result.items).hasSize(1)
        assertThat(result.items.single().bidNtceOrd).isEqualTo("000")
        assertThat(result.excludedItemCount).isOne()
        assertThat(result.failures).hasSize(1)
        assertThat(result.failures.single().errorCode).isEqualTo("UNEXPECTED_BID_NOTICE_NO")
    }

    @Test
    @DisplayName("A 전용 응답은 분류번호 없이 0원과 제외 component의 빈 금액을 계약대로 파싱한다")
    fun parse_aValue_preservesZeroAndNullableExcludedAmount() {
        val result =
            parser.parse(
                payloadJson =
                    successPayload(
                        """
                        {
                          "bidNtceNo":"R26BK000001",
                          "bidNtceOrd":"000",
                          "bidPrceCalclAOpenDt":"2026-07-25 09:30:00",
                          "npnInsrprm":"0",
                          "qltyMngcstAObjYn":"N",
                          "qltyMngcst":""
                        }
                        """.trimIndent(),
                    ),
                sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                businessType = BidType.CONSTRUCTION,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = FETCHED_AT,
                definitions = definitions(),
            )

        assertThat(result.failures).isEmpty()
        assertThat(result.excludedItemCount).isZero()
        val snapshot = requireNotNull(result.items.single().aValueSnapshot)
        assertThat(snapshot.sourceAt).isEqualTo(FETCHED_AT)
        assertThat(snapshot.openedAt).isEqualTo(OffsetDateTime.parse("2026-07-25T09:30:00Z"))
        assertThat(snapshot.isComplete).isTrue()
        assertThat(snapshot.components).anySatisfy { component ->
            assertThat(component.definitionId).isEqualTo(1L)
            assertThat(component.amount).isZero()
            assertThat(component.included).isTrue()
        }
        assertThat(snapshot.components).anySatisfy { component ->
            assertThat(component.definitionId).isEqualTo(2L)
            assertThat(component.amount).isNull()
            assertThat(component.included).isFalse()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["00", "03"])
    @DisplayName("정상 코드의 0건 응답은 유효한 pagination과 빈 item으로 파싱한다")
    fun parse_zeroSuccess_preservesEnvelope(code: String) {
        val result =
            parse(
                jsonMapper.readTree(
                    """
                    {"response":{"header":{"resultCode":"$code"},
                    "body":{"pageNo":1,"numOfRows":100,"totalCount":0,"items":{"item":[]}}}}
                    """.trimIndent(),
                ),
            )
        assertThat(result.batchFailure).isNull()
        assertThat(result.items).isEmpty()
        assertThat(result.envelope?.paginationValid).isTrue()
        assertThat(result.envelope?.explicitNoData).isEqualTo(code == "03")
    }

    @ParameterizedTest
    @ValueSource(strings = ["{}", "{\"pageNo\":1,\"numOfRows\":100,\"totalCount\":false}"])
    @DisplayName("pagination 누락 또는 잘못된 타입은 불완전으로 표시한다")
    fun parse_invalidPagination_marksIncomplete(pagination: String) {
        val body = jsonMapper.readTree(pagination).toString().removeSuffix("}")
        val payload = """{"response":{"header":{"resultCode":"00"},"body":${body}${if (body == "{") "" else ","}"items":{"item":[]}}}}"""
        val result = parse(jsonMapper.readTree(payload))
        assertThat(result.batchFailure).isNull()
        assertThat(result.envelope?.paginationValid).isFalse()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}",
            """{"response":null}""",
            """{"response":{"header":{"resultCode":"00"},"body":null}}""",
            """{"response":{"header":{"resultCode":"00"},"body":{"items":"invalid"}}}""",
            """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":37}}}}""",
        ],
    )
    @DisplayName("누락되거나 잘못된 응답 구조는 정상 0건으로 숨기지 않고 batch 실패로 분류한다")
    fun parse_invalidEnvelope_returnsBatchFailure(payload: String) {
        val result = parse(jsonMapper.readTree(payload))

        assertThat(result.batchFailure?.errorCode).isEqualTo("INVALID_ENVELOPE")
        assertThat(result.itemCount).isZero()
    }

    @Test
    @DisplayName("나라장터 오류 resultCode는 item을 처리하지 않고 batch 실패로 분류한다")
    fun parse_errorResultCode_returnsBatchFailure() {
        val result =
            parse(
                jsonMapper.readTree(
                    """{"response":{"header":{"resultCode":"99"},"body":{"items":{"item":[]}}}}""",
                ),
            )

        assertThat(result.batchFailure?.errorCode).isEqualTo("NARA_RESULT_ERROR")
        assertThat(result.items).isEmpty()
        assertThat(result.failures).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "1", "-1", "01"])
    @DisplayName("BASE_AMOUNT의 입찰분류번호는 정확히 0만 허용한다")
    fun parse_unsupportedClassificationNo_returnsItemFailure(classificationNo: String) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":\"$classificationNo\"")

        val result = parse(successPayload(item))

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("UNSUPPORTED_BID_CLASSIFICATION_NO")
        assertThat(result.failures.single().errorField).isEqualTo("bidClsfcNo")
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역의 양의 분류번호는 선행 0 없는 CLASSIFICATION identity로 정규화한다")
    fun parse_classifiedBusinessType_canonicalizesPositiveClassificationNo(businessType: BidType) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":\"000123\"")

        val result =
            parser.parse(
                payloadJson = successPayload(item),
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                businessType = businessType,
                requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                requestedBidNtceNo = null,
                requestedBidNtceOrd = null,
                fetchedAt = FETCHED_AT,
                definitions = definitions(),
            )

        assertThat(result.failures).isEmpty()
        assertThat(
            result.items
                .single()
                .identity.scope.name,
        ).isEqualTo("CLASSIFICATION")
        assertThat(
            result.items
                .single()
                .identity.bidClassificationNo,
        ).isEqualTo("123")
        assertThat(result.items.single().aValueSnapshot).isNull()
        assertThat(result.candidates).isEmpty()
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역의 모든 자리가 0인 분류번호는 CLASSIFICATION 0으로 보존한다")
    fun parse_classifiedBusinessType_zeroClassification(businessType: BidType) {
        for (raw in listOf("0", "000")) {
            val item =
                baseAmountItem("R26BK000001", "000")
                    .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":\"$raw\"")
            val result =
                parser.parse(
                    payloadJson = successPayload(item),
                    sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                    businessType = businessType,
                    requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                    requestedBidNtceNo = null,
                    requestedBidNtceOrd = null,
                    fetchedAt = FETCHED_AT,
                    definitions = definitions(),
                )
            assertThat(result.failures).isEmpty()
            assertThat(
                result.items
                    .single()
                    .identity.scope.name,
            ).isEqualTo("CLASSIFICATION")
            assertThat(
                result.items
                    .single()
                    .identity.bidClassificationNo,
            ).isEqualTo("0")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["\"\"", "\"-1\"", "\"1.5\"", "true", "\"not-a-number\"", "\"100000000000000000000\""])
    @DisplayName("물품 분류번호가 0 이상의 정수가 아니면 해당 item을 실패로 격리한다")
    fun parse_goodsInvalidClassificationNo_returnsItemFailure(rawClassificationNo: String) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":$rawClassificationNo")

        val result =
            parser.parse(
                payloadJson = successPayload(item),
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                businessType = BidType.GOODS,
                requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                requestedBidNtceNo = null,
                requestedBidNtceOrd = null,
                fetchedAt = FETCHED_AT,
                definitions = definitions(),
            )

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_BID_CLASSIFICATION_NO")
        assertThat(result.failures.single().errorField).isEqualTo("bidClsfcNo")
    }

    @ParameterizedTest
    @ValueSource(strings = ["１２３", "١٢٣"])
    @DisplayName("Unicode 숫자 분류번호는 item 실패로 격리하고 다음 정상 item은 계속 처리한다")
    fun parse_unicodeClassificationNo_isolatesFailureAndContinues(rawClassificationNo: String) {
        val invalid =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":\"$rawClassificationNo\"")
        val valid =
            baseAmountItem("R26BK000002", "000")
                .replace("\"bidClsfcNo\":\"0\"", "\"bidClsfcNo\":\"000123\"")

        val result =
            parser.parse(
                payloadJson = successPayload("[$invalid,$valid]"),
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                businessType = BidType.GOODS,
                requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                requestedBidNtceNo = null,
                requestedBidNtceOrd = null,
                fetchedAt = FETCHED_AT,
                definitions = definitions(),
            )

        assertThat(result.items.single().itemIndex).isEqualTo(1)
        assertThat(
            result.items
                .single()
                .identity.bidClassificationNo,
        ).isEqualTo("123")
        assertThat(result.failures.single().itemIndex).isZero()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_BID_CLASSIFICATION_NO")
        assertThat(result.batchFailure).isNull()
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품과 용역 A_VALUE 원문은 item 실패로 격리한다")
    fun parse_nonConstructionAValue_returnsItemFailure(businessType: BidType) {
        val result =
            parser.parse(
                payloadJson = successPayload(baseAmountItem("R26BK000001", "000")),
                sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                businessType = businessType,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = FETCHED_AT,
                definitions = definitions(),
            )

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("UNSUPPORTED_A_VALUE_BUSINESS_TYPE")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "-1",
            "-1.5",
            "9223372036854775808",
            "1.23456",
            "1E3",
            "1.",
            "not-a-number",
        ],
    )
    @DisplayName("기초금액이 음수, Long 초과, 소수 다섯째 자리 이상, 지수 표기 또는 비숫자면 해당 item만 실패한다")
    fun parse_invalidBaseAmount_returnsItemFailure(baseAmount: String) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"$baseAmount\"")

        val result = parse(successPayload(item))

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_AMOUNT")
        assertThat(result.failures.single().errorField).isEqualTo("bssamt")
    }

    @ParameterizedTest
    @CsvSource(
        value = [
            "1578.86|1578.86",
            "991.85|991.85",
            "2202.4|2202.4",
            "12.345|12.345",
            "1,578.86|1578.86",
            "0.0001|0.0001",
            "1000.00|1000",
        ],
        delimiter = '|',
    )
    @DisplayName("단가계약의 소수 기초금액은 소수 넷째 자리까지 끝자리 0을 뺀 값으로 저장 대상이 된다")
    fun parse_decimalBaseAmount_keepsDecimalValue(
        baseAmount: String,
        expected: String,
    ) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"$baseAmount\"")

        val result = parse(successPayload(item))

        assertThat(result.failures).isEmpty()
        val snapshot = requireNotNull(result.items.single().baseAmountSnapshot)
        assertThat(snapshot.baseAmount.toString()).isEqualTo(expected)
    }

    @ParameterizedTest
    @CsvSource(
        value = [
            "0.0001|0.0001",
            "1578.86|1578.86",
            "1000.00|1000",
            "1000000|1000000",
        ],
        delimiter = '|',
    )
    @DisplayName("따옴표 없는 JSON 숫자 기초금액도 지수 표기로 바뀌지 않고 같은 값으로 저장 대상이 된다")
    fun parse_unquotedNumberBaseAmount_keepsDecimalValue(
        baseAmount: String,
        expected: String,
    ) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":$baseAmount")

        val result = parse(successPayload(item))

        assertThat(result.failures).isEmpty()
        val snapshot = requireNotNull(result.items.single().baseAmountSnapshot)
        assertThat(snapshot.baseAmount.toPlainString()).isEqualTo(expected)
    }

    @Test
    @DisplayName("BigDecimal로 읽은 원문의 따옴표 없는 소수 기초금액은 double 정밀도를 넘어도 그대로 저장 대상이 된다")
    fun parse_unquotedHighPrecisionBaseAmount_keepsExactValue() {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":9007199254740992.5")
        val decimalMapper = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
        val payload =
            decimalMapper.readTree(
                """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":$item}}}}""",
            )

        val result = parse(payload)

        assertThat(result.failures).isEmpty()
        val snapshot = requireNotNull(result.items.single().baseAmountSnapshot)
        assertThat(snapshot.baseAmount.toPlainString()).isEqualTo("9007199254740992.5")
    }

    @Test
    @DisplayName("BigDecimal로 읽은 원문의 지수가 매우 큰 따옴표 없는 기초금액은 자릿수를 펼치지 않고 해당 item만 실패한다")
    fun parse_unquotedHugeExponentBaseAmount_returnsItemFailure() {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":1E1000000")
        val decimalMapper = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
        val payload =
            decimalMapper.readTree(
                """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":$item}}}}""",
            )

        val result = parse(payload)

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_AMOUNT")
    }

    @ParameterizedTest
    @ValueSource(strings = ["-1.5", "1.23456", "9223372036854775808"])
    @DisplayName("따옴표 없는 JSON 숫자 기초금액도 음수, 소수 다섯째 자리 이상, Long 초과면 해당 item만 실패한다")
    fun parse_invalidUnquotedNumberBaseAmount_returnsItemFailure(baseAmount: String) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":$baseAmount")

        val result = parse(successPayload(item))

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_AMOUNT")
        assertThat(result.failures.single().errorField).isEqualTo("bssamt")
    }

    @Test
    @DisplayName("기초금액 외 금액 칸(평가기준금액)은 소수가 오면 계속 실패한다")
    fun parse_decimalEvaluationBaseAmount_returnsItemFailure() {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"1000000\",\"evlBssAmt\":\"1.5\"")

        val result = parse(successPayload(item))

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_AMOUNT")
        assertThat(result.failures.single().errorField).isEqualTo("evlBssAmt")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " "])
    @DisplayName("기초금액이 빈 값이면 아직 공개되지 않은 것으로 보고 실패 대신 제외로 센다")
    fun parse_blankBaseAmount_excludesItemWithoutFailure(baseAmount: String) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\"", "\"bssamt\":\"$baseAmount\"")

        val result = parse(successPayload(item))

        assertThat(result.items).isEmpty()
        assertThat(result.failures).isEmpty()
        assertThat(result.excludedItemCount).isEqualTo(1)
    }

    @Test
    @DisplayName("기초금액 필드 자체가 없으면 응답 형식 변화로 보고 item을 실패로 남긴다")
    fun parse_missingBaseAmountField_returnsItemFailure() {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bssamt\":\"1000000\",", "")

        val result = parse(successPayload(item))

        assertThat(result.items).isEmpty()
        assertThat(result.failures.single().errorCode).isEqualTo("INVALID_AMOUNT")
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "UNKNOWN", "1"])
    @DisplayName("기초금액의 A 적용 여부가 누락되거나 Y/N이 아니면 적용 여부 미확인 snapshot으로 보존한다")
    fun parse_unknownAApplicability_preservesUnknownSnapshot(applicability: String) {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace("\"bidPrceCalclAYn\":\"N\"", "\"bidPrceCalclAYn\":\"$applicability\"")

        val result = parse(successPayload(item))

        assertThat(result.failures).isEmpty()
        val snapshot = requireNotNull(result.items.single().aValueSnapshot)
        assertThat(snapshot.isApplicable).isNull()
        assertThat(snapshot.isComplete).isFalse()
        assertThat(snapshot.components).isEmpty()
    }

    @Test
    @DisplayName("기초금액의 A 적용 여부 필드가 없으면 적용 여부 미확인 snapshot으로 보존한다")
    fun parse_missingAApplicability_preservesUnknownSnapshot() {
        val item =
            baseAmountItem("R26BK000001", "000")
                .replace(",\n  \"bidPrceCalclAYn\":\"N\"", "")

        val result = parse(successPayload(item))

        assertThat(result.failures).isEmpty()
        assertThat(
            result.items
                .single()
                .aValueSnapshot
                ?.isApplicable,
        ).isNull()
    }

    @Test
    @DisplayName("같은 미승인 필드가 여러 item에 반복돼도 검토 후보는 필드당 한 건만 만든다")
    fun parse_repeatedUnknownField_createsSingleCandidateWithoutAutoComponent() {
        val result =
            parse(
                successPayload(
                    """
                    [
                      ${baseAmountItem("R26BK000001", "000").dropLast(1)},"futureCost":"100"},
                      ${baseAmountItem("R26BK000002", "000").dropLast(1)},"futureCost":"200"}
                    ]
                    """.trimIndent(),
                ),
            )

        assertThat(result.items).hasSize(2)
        assertThat(result.candidates).hasSize(1)
        assertThat(result.candidates.single().sourceAmountField).isEqualTo("futureCost")
        assertThat(result.items).allSatisfy {
            assertThat(it.aValueSnapshot?.components).isEmpty()
        }
    }

    @Test
    @DisplayName("승인 정의는 적용 시작 시각을 포함하고 종료 시각부터 제외한다")
    fun parse_definitionEffectivePeriod_appliesInclusiveStartExclusiveEnd() {
        val boundary = OffsetDateTime.parse("2026-07-25T10:00:00Z")
        val definitions =
            listOf(
                definition(10L, "atStart", effectiveFrom = boundary),
                definition(11L, "beforeEnd", effectiveTo = boundary.plusNanos(1)),
                definition(12L, "atEnd", effectiveTo = boundary),
                definition(13L, "afterStart", effectiveFrom = boundary.plusNanos(1)),
            )
        val result =
            parser.parse(
                payloadJson =
                    successPayload(
                        """
                        {
                          "bidNtceNo":"R26BK000001",
                          "bidNtceOrd":"000",
                          "atStart":"10",
                          "beforeEnd":"11",
                          "atEnd":"12",
                          "afterStart":"13"
                        }
                        """.trimIndent(),
                    ),
                sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                businessType = BidType.CONSTRUCTION,
                requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                requestedBidNtceNo = "R26BK000001",
                requestedBidNtceOrd = "000",
                fetchedAt = boundary,
                definitions = definitions,
            )

        val snapshot = requireNotNull(result.items.single().aValueSnapshot)
        assertThat(snapshot.expectedDefinitionIds).containsExactlyInAnyOrder(10L, 11L)
        assertThat(snapshot.components.map { it.definitionId }).containsExactlyInAnyOrder(10L, 11L)
    }

    private fun parse(payloadJson: JsonNode): NaraBidNoticeBaseAmountParseResult =
        parser.parse(
            payloadJson = payloadJson,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
            requestedBidNtceNo = null,
            requestedBidNtceOrd = null,
            fetchedAt = FETCHED_AT,
            definitions = definitions(),
        )

    private fun definition(
        id: Long,
        field: String,
        effectiveFrom: OffsetDateTime? = null,
        effectiveTo: OffsetDateTime? = null,
    ): BidNoticeAValueComponentDefinitionResult =
        BidNoticeAValueComponentDefinitionResult(
            id = id,
            sourceAmountField = field,
            inclusionMode = "ALWAYS_WHEN_A_APPLIES",
            sourceFlagField = null,
            effectiveFrom = effectiveFrom,
            effectiveTo = effectiveTo,
        )

    private fun definitions(): List<BidNoticeAValueComponentDefinitionResult> =
        listOf(
            BidNoticeAValueComponentDefinitionResult(
                id = 1L,
                sourceAmountField = "npnInsrprm",
                inclusionMode = "ALWAYS_WHEN_A_APPLIES",
                sourceFlagField = null,
                effectiveFrom = null,
                effectiveTo = null,
            ),
            BidNoticeAValueComponentDefinitionResult(
                id = 2L,
                sourceAmountField = "qltyMngcst",
                inclusionMode = "SOURCE_FLAG",
                sourceFlagField = "qltyMngcstAObjYn",
                effectiveFrom = null,
                effectiveTo = null,
            ),
        )

    private fun successPayload(itemJson: String): JsonNode =
        jsonMapper.readTree(
            """
            {
              "response": {
                "header": {"resultCode": "00"},
                "body": {"items": {"item": $itemJson}}
              }
            }
            """.trimIndent(),
        )

    private fun baseAmountItem(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): String =
        """
        {
          "bidNtceNo":"$bidNtceNo",
          "bidNtceOrd":"$bidNtceOrd",
          "bidClsfcNo":"0",
          "inptDt":"2026-07-25 09:00:00",
          "bssamt":"1000000",
          "bidPrceCalclAYn":"N"
        }
        """.trimIndent()

    private companion object {
        private val FETCHED_AT = OffsetDateTime.parse("2026-07-25T10:00:00Z")
    }
}
