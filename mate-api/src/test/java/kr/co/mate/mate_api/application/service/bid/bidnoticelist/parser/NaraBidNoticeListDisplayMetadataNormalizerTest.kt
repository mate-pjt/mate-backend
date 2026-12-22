package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EmptySource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class NaraBidNoticeListDisplayMetadataNormalizerTest {
    private val normalizer = NaraBidNoticeListDisplayMetadataNormalizer()
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    fun normalize_siteExplanation_acceptsOfficialValuesAndKeepsUnknown() {
        for (type in listOf(BidType.CONSTRUCTION, BidType.SERVICE)) {
            for (time in listOf("2026-08-13 09:30", "2026-08-13 09:30:00")) {
                for ((raw, expected) in listOf("Y" to true, "N" to false)) {
                    val item = contractItem("일반경쟁").put("dcmtgOprtnDt", time).put("ntceDscrptYn", raw)
                    val result = normalizer.normalize(item, type) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success
                    assertThat(result.siteExplanationAt).isEqualTo(OffsetDateTime.parse("2026-08-13T09:30:00+09:00"))
                    assertThat(result.siteExplanationSourceYn).isEqualTo(expected)
                    assertThat(result.siteExplanationObserved).isTrue()
                }
            }
        }
        val absent =
            normalizer.normalize(
                contractItem("일반경쟁"),
                BidType.CONSTRUCTION,
            ) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success
        assertThat(absent.siteExplanationAt).isNull()
        assertThat(absent.siteExplanationSourceYn).isNull()
        assertThat(absent.siteExplanationObserved).isTrue()
        val goods = normalizer.normalize(contractItem("일반경쟁"), BidType.GOODS) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success
        assertThat(goods.siteExplanationAt).isNull()
        assertThat(goods.siteExplanationSourceYn).isNull()
        assertThat(goods.siteExplanationObserved).isFalse()
    }

    @Test
    fun normalize_siteExplanation_rejectsMalformedDateAndUnknownFlag() {
        listOf(
            contractItem("일반경쟁").put("dcmtgOprtnDt", "2026-02-30 09:30:00"),
            contractItem("일반경쟁").put("dcmtgOprtnDt", "2026-08-13 09:30:61"),
            contractItem("일반경쟁").put("ntceDscrptYn", "X"),
        ).forEach { item ->
            assertThat(
                normalizer.normalize(item, BidType.SERVICE),
            ).isInstanceOf(NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure::class.java)
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7])
    @DisplayName("명시적 1~7등급 제한경쟁은 기본값과 등급으로 나누고 공백 포함 원문을 보존한다")
    fun normalize_supportedGrade_preservesDetails(grade: Int) {
        val raw = "  제한경쟁(${grade}등급)  "
        val result = normalizer.normalize(contractItem(raw)) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success

        assertThat(result.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(result.contractMethodGrade).isEqualTo(grade)
        assertThat(result.contractMethodRaw).isEqualTo(raw)
    }

    @ParameterizedTest
    @EnumSource(ContractMethod::class)
    @DisplayName("기존 계약방법은 enum을 유지하고 등급 없이 원문을 보존한다")
    fun normalize_existingMethod_preservesEnum(method: ContractMethod) {
        val raw = " ${method.description} "
        val result = normalizer.normalize(contractItem(raw)) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success

        assertThat(result.contractMethod).isEqualTo(method)
        assertThat(result.contractMethodGrade).isNull()
        assertThat(result.contractMethodRaw).isEqualTo(raw)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "협상계약(1등급)", "협상에 의한 계약", "협상계약추가",
            "제한경쟁(0등급)", "제한경쟁(8등급)", "제한경쟁(01등급)", "제한경쟁(-1등급)",
            "제한경쟁((1등급))", "제한경쟁 (1등급)", "제한경쟁(1 등급)", "제한경쟁(1등급)추가",
            "일반경쟁(1등급)", "제한경쟁(１등급)", "미지원 방식", "제한\t경쟁(1등급)",
        ],
    )
    @DisplayName("정확한 등급 표기 이외의 문자열은 원문을 오류에 노출하지 않고 거절한다")
    fun normalize_unsupportedGrade_rejects(raw: String) {
        val result = normalizer.normalize(contractItem(raw)) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure

        assertThat(result.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_CONTRACT_METHOD)
        assertThat(result.field).isEqualTo("cntrctCnclsMthdNm")
        assertThat(result.message).doesNotContain(raw)
    }

    @Test
    @DisplayName("계약방법의 기존 길이와 문자열 타입 검사를 유지한다")
    fun normalize_invalidLengthOrType_rejects() {
        val items = listOf(contractItem("가".repeat(31)), contractItem("").put("cntrctCnclsMthdNm", 1))
        items.forEach { item ->
            val result = normalizer.normalize(item) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure
            assertThat(result.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_CONTRACT_METHOD)
        }
    }

    private fun contractItem(raw: String) =
        jsonMapper
            .createObjectNode()
            .put("bidNtceNm", "등급 검증 공고")
            .put("bidNtceDt", "2026-08-13 09:30:00")
            .put("cntrctCnclsMthdNm", raw)

    @Test
    @DisplayName("나라장터 표시 필드를 엄격한 저장 값으로 변환한다")
    fun normalize_validFields_returnsDisplayMetadata() {
        val result =
            normalizer.normalize(
                jsonMapper.readTree(
                    """
                    {
                      "bidNtceNm":" 테스트 공고 ",
                      "bidNtceDt":"2026-08-13 09:30:00",
                      "bidQlfctRgstDt":"2026-08-20 18:00",
                      "cntrctCnclsMthdNm":"제한경쟁",
                      "sucsfbidMthdNm":" 적격심사 "
                      ,"sucsfbidLwltRate":"87.745"
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result).isInstanceOf(NaraBidNoticeListDisplayMetadataNormalizer.Result.Success::class.java)
        result as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success
        assertThat(result.noticeName).isEqualTo("테스트 공고")
        assertThat(result.noticePublishedAt).isEqualTo(OffsetDateTime.parse("2026-08-13T09:30:00+09:00"))
        assertThat(result.qualificationRegistrationDeadlineAt).isEqualTo(OffsetDateTime.parse("2026-08-20T18:00:00+09:00"))
        assertThat(result.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(result.successfulBidMethod).isEqualTo("적격심사")
        assertThat(result.lowerBoundRate).isEqualByComparingTo("87.745")
    }

    @Test
    @DisplayName("선택 표시 필드의 null과 blank는 null로 정규화한다")
    fun normalize_optionalFieldsAbsent_returnsNulls() {
        val result =
            normalizer.normalize(
                jsonMapper.readTree(
                    """
                    {
                      "bidNtceNm":"테스트 공고",
                      "bidNtceDt":"2026-08-13 09:30:00",
                      "bidQlfctRgstDt":null,
                      "cntrctCnclsMthdNm":"일반경쟁",
                      "sucsfbidMthdNm":"   "
                    }
                    """.trimIndent(),
                ),
            ) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success

        assertThat(result.qualificationRegistrationDeadlineAt).isNull()
        assertThat(result.successfulBidMethod).isNull()
        assertThat(result.lowerBoundRate).isNull()
    }

    @Test
    @DisplayName("지원하지 않는 계약방법은 해당 item 실패로 분류한다")
    fun normalize_unknownContractMethod_returnsFailure() {
        val result =
            normalizer.normalize(
                jsonMapper.readTree(
                    """
                    {
                      "bidNtceNm":"테스트 공고",
                      "bidNtceDt":"2026-08-13 09:30:00",
                      "cntrctCnclsMthdNm":"알 수 없는 방식"
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result).isEqualTo(
            NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure(
                errorCode = NaraBidNoticeListParseErrorCode.INVALID_CONTRACT_METHOD,
                field = "cntrctCnclsMthdNm",
                message = "지원하지 않는 계약방법입니다. field=cntrctCnclsMthdNm",
            ),
        )
    }

    @Test
    @DisplayName("공고일시의 타입과 형식이 다르면 조용히 null로 바꾸지 않는다")
    fun normalize_invalidNoticePublishedAt_returnsFailure() {
        val result =
            normalizer.normalize(
                jsonMapper.readTree(
                    """
                    {
                      "bidNtceNm":"테스트 공고",
                      "bidNtceDt":"2026/08/13 09:30",
                      "cntrctCnclsMthdNm":"일반경쟁"
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result).isInstanceOf(NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure::class.java)
        result as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure
        assertThat(result.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_PUBLISHED_AT)
        assertThat(result.field).isEqualTo("bidNtceDt")
    }

    @Test
    @DisplayName("필수 표시 문자열의 타입이 다르면 해당 item 실패로 분류한다")
    fun normalize_nonStringNoticeName_returnsFailure() {
        val result =
            normalizer.normalize(
                jsonMapper.readTree(
                    """
                    {
                      "bidNtceNm":123,
                      "bidNtceDt":"2026-08-13 09:30:00",
                      "cntrctCnclsMthdNm":"일반경쟁"
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result).isInstanceOf(NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure::class.java)
        result as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure
        assertThat(result.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_NAME)
        assertThat(result.field).isEqualTo("bidNtceNm")
    }

    @Test
    @DisplayName("공고명 중간의 탭은 공백으로 바꾸고 그 밖의 제어문자와 공고일시의 탭은 계속 거부한다")
    fun normalize_noticeNameWithInnerTab_replacesWithSpace() {
        val tab = normalizer.normalize(contractItem("일반경쟁").put("bidNtceNm", " 산학협력단\t응용과학용 소프트웨어 구매"))
        val control = normalizer.normalize(contractItem("일반경쟁").put("bidNtceNm", "산학협력단\u0001구매"))
        val tabInDate = normalizer.normalize(contractItem("일반경쟁").put("bidNtceDt", "2026-08-13\t09:30:00"))

        assertThat((tab as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success).noticeName)
            .isEqualTo("산학협력단 응용과학용 소프트웨어 구매")
        assertThat((control as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure).errorCode)
            .isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_NAME)
        assertThat((tabInDate as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure).errorCode)
            .isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_PUBLISHED_AT)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "99.999", "100", "100.0", "100.000", "100.0000", "87.745000"])
    @DisplayName("하한율 경계값과 후행 0은 숫자와 문자열 입력 모두 값 손실 없이 허용한다")
    fun normalize_validLowerBoundRate_preservesValue(raw: String) {
        val items =
            listOf(
                contractItem("일반경쟁").put("sucsfbidLwltRate", raw),
                contractItem("일반경쟁").put("sucsfbidLwltRate", raw.toBigDecimal()),
            )
        items.forEach { item ->
            val result = normalizer.normalize(item) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success
            assertThat(result.lowerBoundRate).isEqualByComparingTo(raw)
        }
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = ["   "])
    @DisplayName("하한율 null과 빈 문자열은 값 없음으로 유지한다")
    fun normalize_absentLowerBoundRate_returnsNull(raw: String?) {
        val result =
            normalizer.normalize(contractItem("일반경쟁").put("sucsfbidLwltRate", raw))
                as NaraBidNoticeListDisplayMetadataNormalizer.Result.Success
        assertThat(result.lowerBoundRate).isNull()
    }

    @ParameterizedTest
    @ValueSource(strings = ["-0.001", "100.001", "99.9999", "0.0001"])
    @DisplayName("저장 폭 확대 뒤에도 음수와 100 초과 및 유효 소수 네 자리는 거절한다")
    fun normalize_outOfRangeOrScaleLowerBoundRate_rejects(raw: String) {
        val items =
            listOf(
                contractItem("일반경쟁").put("sucsfbidLwltRate", raw),
                contractItem("일반경쟁").put("sucsfbidLwltRate", raw.toBigDecimal()),
            )
        items.forEach { item ->
            val result = normalizer.normalize(item) as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure
            assertThat(result.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_LOWER_BOUND_RATE)
            assertThat(result.field).isEqualTo("sucsfbidLwltRate")
        }
    }

    @Test
    @DisplayName("낙찰하한율이 숫자가 아니거나 허용 범위를 벗어나면 해당 item 오류로 분류한다")
    fun normalize_invalidLowerBoundRate_returnsFailure() {
        val result =
            normalizer.normalize(
                jsonMapper.readTree(
                    """
                    {
                      "bidNtceNm":"테스트 공고",
                      "bidNtceDt":"2026-08-13 09:30:00",
                      "cntrctCnclsMthdNm":"일반경쟁",
                      "sucsfbidLwltRate":"100.001"
                    }
                    """.trimIndent(),
                ),
            )

        assertThat(result).isInstanceOf(NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure::class.java)
        result as NaraBidNoticeListDisplayMetadataNormalizer.Result.Failure
        assertThat(result.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_LOWER_BOUND_RATE)
        assertThat(result.field).isEqualTo("sucsfbidLwltRate")
    }
}
