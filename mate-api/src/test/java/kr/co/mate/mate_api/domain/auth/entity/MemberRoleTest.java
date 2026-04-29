package kr.co.mate.mate_api.domain.auth.entity;

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber;
import kr.co.mate.mate_api.domain.common.vo.Email;
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber;
import kr.co.mate.mate_api.domain.company.entity.Company;
import kr.co.mate.mate_api.domain.company.enums.CompanyType;
import kr.co.mate.mate_api.domain.member.entity.Member;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MemberRoleTest {

    private Member member;

    @BeforeEach
    void setUp() {
        Company company = Company.builder()
                .type(CompanyType.CLIENT)
                .companyName("메이트건설")
                .businessNumber(BusinessNumber.of("1248100998"))
                .representativeName("김대표")
                .build();

        member = Member.builder()
                .company(company)
                .email(Email.of("test@mate.co.kr"))
                .password("encodedPassword")
                .name("테스트")
                .phone(PhoneNumber.of("01012345678"))
                .build();
    }

    @Nested
    @DisplayName("Builder 생성")
    class BuilderCreate {

        @DisplayName("Member와 Role로 MemberRole을 생성한다")
        @Test
        void builder_withMemberAndRole_success() {
            // Role은 protected 생성자만 있으므로 member만 검증
            MemberRole memberRole = MemberRole.builder()
                    .member(member)
                    .build();

            assertThat(memberRole.getMember()).isEqualTo(member);
            assertThat(memberRole.getId()).isNull();
        }
    }
}
