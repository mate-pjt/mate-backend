package kr.co.mate.mate_api.domain.company.entity;

import kr.co.mate.mate_api.domain.common.vo.Address;
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber;
import kr.co.mate.mate_api.domain.company.enums.CompanyType;
import kr.co.mate.mate_api.domain.company.enums.EmployeeScale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class CompanyTest {

    private static final ZoneId ZONE_SEOUL = ZoneId.of("Asia/Seoul");
    private static final BusinessNumber VALID_BN = BusinessNumber.of("1248100998");
    private static final Address VALID_ADDRESS = Address.builder()
            .zipCode("06134")
            .baseAddress("서울특별시 강남구 테헤란로")
            .detailAddress("메이트빌딩 3층")
            .build();

    /**
     * 2026-04-28 고정 시계 — 테스트에서 시간을 제어하기 위해 사용
     */
    private static final Clock FIXED_CLOCK = Clock.fixed(
            LocalDate.of(2026, 4, 28).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
            ZONE_SEOUL
    );

    @Nested
    @DisplayName("Builder 생성")
    class BuilderCreate {

        @DisplayName("필수 필드만으로 Company를 생성한다")
        @Test
        void builder_requiredFieldsOnly_success() {
            Company company = Company.builder()
                    .type(CompanyType.CLIENT)
                    .companyName("메이트건설")
                    .businessNumber(VALID_BN)
                    .representativeName("김대표")
                    .build();

            assertThat(company.getType()).isEqualTo(CompanyType.CLIENT);
            assertThat(company.getCompanyName()).isEqualTo("메이트건설");
            assertThat(company.getBusinessNumber().getValue()).isEqualTo("1248100998");
            assertThat(company.getRepresentativeName()).isEqualTo("김대표");
            assertThat(company.getId()).isNull();
        }

        @DisplayName("모든 필드를 포함하여 Company를 생성한다")
        @Test
        void builder_allFields_success() {
            Company company = Company.builder()
                    .type(CompanyType.ANALYST)
                    .companyName("분석업체")
                    .businessNumber(VALID_BN)
                    .representativeName("이사장")
                    .logoUrl("https://example.com/logo.png")
                    .address(VALID_ADDRESS)
                    .employeeScale(EmployeeScale.TEN_TO_FIFTY)
                    .establishedYear(2015)
                    .website("https://example.com")
                    .build();

            assertThat(company.getType()).isEqualTo(CompanyType.ANALYST);
            assertThat(company.getAddress().getZipCode()).isEqualTo("06134");
            assertThat(company.getAddress().getBaseAddress()).isEqualTo("서울특별시 강남구 테헤란로");
            assertThat(company.getAddress().getDetailAddress()).isEqualTo("메이트빌딩 3층");
            assertThat(company.getEmployeeScale()).isEqualTo(EmployeeScale.TEN_TO_FIFTY);
            assertThat(company.getEstablishedYear()).isEqualTo(2015);
            assertThat(company.getWebsite()).isEqualTo("https://example.com");
        }
    }

    @Nested
    @DisplayName("비즈니스 메서드 — calculateBusinessYears(Clock)")
    class BusinessMethod {

        @DisplayName("2020년 설립 회사의 업력은 6년이다 (2026년 기준)")
        @Test
        void calculateBusinessYears_established2020_returns6() {
            Company company = Company.builder()
                    .type(CompanyType.CLIENT)
                    .companyName("테스트건설")
                    .businessNumber(VALID_BN)
                    .representativeName("박대표")
                    .establishedYear(2020)
                    .build();

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isEqualTo(6);
        }

        @DisplayName("2026년 설립 회사의 업력은 0년이다 (2026년 기준)")
        @Test
        void calculateBusinessYears_establishedThisYear_returns0() {
            Company company = Company.builder()
                    .type(CompanyType.CLIENT)
                    .companyName("신설건설")
                    .businessNumber(VALID_BN)
                    .representativeName("최대표")
                    .establishedYear(2026)
                    .build();

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isEqualTo(0);
        }

        @DisplayName("설립 연도가 없으면 null을 반환한다")
        @Test
        void calculateBusinessYears_withoutEstablishedYear_returnsNull() {
            Company company = Company.builder()
                    .type(CompanyType.CLIENT)
                    .companyName("테스트건설")
                    .businessNumber(VALID_BN)
                    .representativeName("박대표")
                    .build();

            assertThat(company.calculateBusinessYears(FIXED_CLOCK)).isNull();
        }

        @DisplayName("다른 연도의 Clock을 사용하면 그 기준으로 업력을 계산한다")
        @Test
        void calculateBusinessYears_differentClock_usesClockYear() {
            Clock clock2030 = Clock.fixed(
                    LocalDate.of(2030, 1, 1).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
                    ZONE_SEOUL
            );

            Company company = Company.builder()
                    .type(CompanyType.CLIENT)
                    .companyName("테스트건설")
                    .businessNumber(VALID_BN)
                    .representativeName("박대표")
                    .establishedYear(2020)
                    .build();

            assertThat(company.calculateBusinessYears(clock2030)).isEqualTo(10);
        }
    }
}
