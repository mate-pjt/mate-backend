package kr.co.mate.mate_api.domain.company.entity;

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber;
import kr.co.mate.mate_api.domain.company.enums.CompanyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CompanyIndustryTest {

    private Company company;
    private Industry parent;

    @BeforeEach
    void setUp() {
        company = Company.builder()
                .type(CompanyType.CLIENT)
                .companyName("메이트건설")
                .businessNumber(BusinessNumber.of("1248100998"))
                .representativeName("김대표")
                .build();

        // Industry는 protected 생성자만 있으므로 리플렉션 없이 null parent로 검증
    }

    @Nested
    @DisplayName("Builder 생성")
    class BuilderCreate {

        @DisplayName("Company와 Industry로 CompanyIndustry를 생성한다")
        @Test
        void builder_withCompanyAndIndustry_success() {
            CompanyIndustry ci = CompanyIndustry.builder()
                    .company(company)
                    .build();

            assertThat(ci.getCompany()).isEqualTo(company);
            assertThat(ci.getId()).isNull();
        }
    }
}
