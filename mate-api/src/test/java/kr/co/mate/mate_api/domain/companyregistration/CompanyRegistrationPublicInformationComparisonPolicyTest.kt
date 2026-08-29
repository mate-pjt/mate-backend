package kr.co.mate.mate_api.domain.companyregistration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CompanyRegistrationPublicInformationComparisonPolicyTest {
    private val policy = CompanyRegistrationPublicInformationComparisonPolicy()

    @Test
    fun `NFC trim 연속 공백만 정규화해 같은 공개정보로 비교한다`() {
        val comparison =
            requireNotNull(
                policy.compare(
                    certificateCompanyName = " 가온건설 ",
                    certificateBusinessAddress = "서울특별시\t중구  세종대로 110",
                    publicCompanyName = "가온건설",
                    publicBusinessAddress = " 서울특별시 중구 세종대로 110 ",
                ),
            )

        assertThat(comparison.companyNameDiffers).isFalse()
        assertThat(comparison.businessAddressDiffers).isFalse()
    }

    @Test
    fun `대소문자나 기호 차이는 추가 보정하지 않고 실제 차이로 반환한다`() {
        val comparison =
            requireNotNull(
                policy.compare(
                    certificateCompanyName = "MATE 건설",
                    certificateBusinessAddress = "서울특별시 중구",
                    publicCompanyName = "mate 건설",
                    publicBusinessAddress = "서울특별시 중구.",
                ),
            )

        assertThat(comparison.companyNameDiffers).isTrue()
        assertThat(comparison.businessAddressDiffers).isTrue()
    }

    @Test
    fun `비교 가능한 나라장터 값이 모두 없으면 비교 결과 자체가 없다`() {
        assertThat(policy.compare("회사", "주소", null, null)).isNull()
    }
}
