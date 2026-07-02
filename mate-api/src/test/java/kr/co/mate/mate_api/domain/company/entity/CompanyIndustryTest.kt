package kr.co.mate.mate_api.domain.company.entity

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.industry.entity.Industry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class CompanyIndustryTest {
    private lateinit var company: Company

    @BeforeEach
    fun setUp() {
        company =
            Company(
                type = CompanyType.CLIENT,
                companyName = "메이트건설",
                businessNumber = BusinessNumber.of("1248100998"),
                representativeName = "김대표",
            )
    }

    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("Company와 Industry로 CompanyIndustry를 생성한다")
        @Test
        fun withCompanyAndIndustry_success() {
            val industry = Industry(code = "0037", name = "IT")
            val ci =
                CompanyIndustry(
                    company = company,
                    industry = industry,
                )

            assertThat(ci.company).isEqualTo(company)
            assertThat(ci.industry).isEqualTo(industry)
        }
    }
}
