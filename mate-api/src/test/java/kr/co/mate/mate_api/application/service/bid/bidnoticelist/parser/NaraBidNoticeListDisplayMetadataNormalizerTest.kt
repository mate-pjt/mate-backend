package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class NaraBidNoticeListDisplayMetadataNormalizerTest {
    private val normalizer = NaraBidNoticeListDisplayMetadataNormalizer()
    private val jsonMapper = JsonMapper.builder().build()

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
                message = "지원하지 않는 계약방법입니다. value=알 수 없는 방식",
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
