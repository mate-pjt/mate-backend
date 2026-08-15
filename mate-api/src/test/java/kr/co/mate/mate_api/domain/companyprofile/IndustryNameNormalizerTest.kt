package kr.co.mate.mate_api.domain.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IndustryNameNormalizerTest {
    @Test
    fun `허용한 separator whitespace ASCII uppercase만 정규화한다`() {
        val variants =
            listOf(
                "지반조성ㆍ포장공사업",
                "지반조성·포장공사업",
                "지반조성・포장공사업",
                "지반조성.포장공사업",
                " 지반조성\tㆍ\n포장공사업\r",
            )

        assertThat(variants.map(IndustryNameNormalizer::normalize).distinct())
            .containsExactly("지반조성포장공사업")
        assertThat(IndustryNameNormalizer.normalize("Gas-ABC(1)"))
            .isEqualTo("gas-abc(1)")
    }

    @Test
    fun `접미사와 의미는 추측하지 않는다`() {
        assertThat(IndustryNameNormalizer.normalize("토공사업"))
            .isNotEqualTo(IndustryNameNormalizer.normalize("토공사"))
        assertThat(IndustryNameNormalizer.normalize("금속/창호공사업"))
            .isEqualTo("금속/창호공사업")
    }
}
