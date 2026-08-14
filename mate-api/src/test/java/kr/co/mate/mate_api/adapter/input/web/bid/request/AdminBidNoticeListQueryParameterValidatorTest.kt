package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class AdminBidNoticeListQueryParameterValidatorTest {
    private val validator = AdminBidNoticeListQueryParameterValidator()

    @Test
    @DisplayName("관리자 공고 목록의 전체 필터 파라미터를 허용한다")
    fun validate_supportedParameters_doesNotThrow() {
        assertThatCode {
            validator.validate(
                setOf(
                    "keyword",
                    "bidType",
                    "status",
                    "scheduleStatus",
                    "dateType",
                    "from",
                    "to",
                    "industryKeyword",
                    "participationRegionKeyword",
                    "eligibilityFlag",
                    "contractMethod",
                    "amountType",
                    "minAmount",
                    "maxAmount",
                    "amountPresence",
                    "lowerBoundRateMin",
                    "lowerBoundRateMax",
                    "baseAmountStatus",
                    "aValueStatus",
                    "participationRegionStatus",
                    "regionMappingStatus",
                    "dataQuality",
                    "quickFilter",
                    "sort",
                    "page",
                    "size",
                ),
            )
        }.doesNotThrowAnyException()
    }

    @Test
    @DisplayName("지원하지 않는 관리자 공고 목록 파라미터는 C001로 거부한다")
    fun validate_unsupportedParameter_throwsInvalidInput() {
        assertThatThrownBy { validator.validate(setOf("silentTypo")) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }
}
