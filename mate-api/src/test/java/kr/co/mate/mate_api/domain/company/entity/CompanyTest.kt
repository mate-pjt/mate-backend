package kr.co.mate.mate_api.domain.company.entity

import kr.co.mate.mate_api.domain.common.vo.Address
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.company.enums.EmployeeScale
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class CompanyTest {
    companion object {
        private val ZONE_SEOUL = ZoneId.of("Asia/Seoul")
        private val VALID_BN = BusinessNumber.of("1248100998")
        private val VALID_ADDRESS =
            Address(
                zipCode = "06134",
                baseAddress = "서울특별시 강남구 테헤란로",
                detailAddress = "메이트빌딩 3층",
            )

        private val FIXED_CLOCK =
            Clock.fixed(
                LocalDate.of(2026, 4, 28).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
                ZONE_SEOUL,
            )
    }

    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("필수 필드만으로 Company를 생성한다")
        @Test
        fun requiredFieldsOnly_success() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "메이트건설",
                    businessNumber = VALID_BN,
                    representativeName = "김대표",
                )

            assertThat(company.type).isEqualTo(CompanyType.CLIENT)
            assertThat(company.companyName).isEqualTo("메이트건설")
            assertThat(company.businessNumber.value).isEqualTo("1248100998")
            assertThat(company.representativeName).isEqualTo("김대표")
            assertThat(company.id).isNull()
        }

        @DisplayName("모든 필드를 포함하여 Company를 생성한다")
        @Test
        fun allFields_success() {
            val company =
                Company(
                    type = CompanyType.ANALYST,
                    companyName = "분석업체",
                    businessNumber = VALID_BN,
                    representativeName = "이사장",
                    logoUrl = "https://example.com/logo.png",
                    address = VALID_ADDRESS,
                    employeeScale = EmployeeScale.TEN_TO_FIFTY,
                    establishedYear = 2015,
                    website = "https://example.com",
                )

            assertThat(company.type).isEqualTo(CompanyType.ANALYST)
            assertThat(company.address?.zipCode).isEqualTo("06134")
            assertThat(company.address?.baseAddress).isEqualTo("서울특별시 강남구 테헤란로")
            assertThat(company.address?.detailAddress).isEqualTo("메이트빌딩 3층")
            assertThat(company.employeeScale).isEqualTo(EmployeeScale.TEN_TO_FIFTY)
            assertThat(company.establishedYear).isEqualTo(2015)
            assertThat(company.website).isEqualTo("https://example.com")
        }

        @DisplayName("선택 필드를 생략하면 nullable 필드는 null이다")
        @Test
        fun optionalFieldsOmitted_setsNullableFieldsToNull() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "메이트건설",
                    businessNumber = VALID_BN,
                    representativeName = "김대표",
                )

            assertThat(company.logoUrl).isNull()
            assertThat(company.address).isNull()
            assertThat(company.employeeScale).isNull()
            assertThat(company.establishedYear).isNull()
            assertThat(company.website).isNull()
        }
    }

    @Nested
    @DisplayName("비즈니스 메서드 — calculateBusinessYears(Clock)")
    inner class BusinessMethod {
        @DisplayName("2020년 설립 회사의 업력은 6년이다 (2026년 기준)")
        @Test
        fun calculateBusinessYears_established2020_returns6() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "테스트건설",
                    businessNumber = VALID_BN,
                    representativeName = "박대표",
                    establishedYear = 2020,
                )

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isEqualTo(6)
        }

        @DisplayName("2026년 설립 회사의 업력은 0년이다 (2026년 기준)")
        @Test
        fun calculateBusinessYears_establishedThisYear_returns0() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "신설건설",
                    businessNumber = VALID_BN,
                    representativeName = "최대표",
                    establishedYear = 2026,
                )

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isEqualTo(0)
        }

        @DisplayName("설립 연도가 없으면 null을 반환한다")
        @Test
        fun calculateBusinessYears_withoutEstablishedYear_returnsNull() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "테스트건설",
                    businessNumber = VALID_BN,
                    representativeName = "박대표",
                )

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isNull()
        }

        @DisplayName("다른 연도의 Clock을 사용하면 그 기준으로 업력을 계산한다")
        @Test
        fun calculateBusinessYears_differentClock_usesClockYear() {
            val clock2030 =
                Clock.fixed(
                    LocalDate.of(2030, 1, 1).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
                    ZONE_SEOUL,
                )

            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "테스트건설",
                    businessNumber = VALID_BN,
                    representativeName = "박대표",
                    establishedYear = 2020,
                )

            assertThat(company.calculateBusinessYears(clock2030)).isEqualTo(10)
        }

        @DisplayName("설립 연도가 기준 연도보다 미래이면 업력을 0년으로 보정한다")
        @Test
        fun calculateBusinessYears_futureEstablishedYear_returns0() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "예정건설",
                    businessNumber = VALID_BN,
                    representativeName = "박대표",
                    establishedYear = 2028,
                )

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isEqualTo(0)
        }
    }
}
