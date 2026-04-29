package kr.co.mate.mate_api.domain.member.entity;

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber;
import kr.co.mate.mate_api.domain.common.vo.Email;
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber;
import kr.co.mate.mate_api.domain.company.entity.Company;
import kr.co.mate.mate_api.domain.company.enums.CompanyType;
import kr.co.mate.mate_api.domain.member.enums.MemberStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MemberTest {

    private Company company;

    @BeforeEach
    void setUp() {
        company = Company.builder()
                .type(CompanyType.CLIENT)
                .companyName("메이트건설")
                .businessNumber(BusinessNumber.of("1248100998"))
                .representativeName("김대표")
                .build();
    }

    @Nested
    @DisplayName("Builder 생성")
    class BuilderCreate {

        @DisplayName("필수 필드만으로 Member를 생성한다")
        @Test
        void builder_requiredFieldsOnly_success() {
            Member member = Member.builder()
                    .company(company)
                    .email(Email.of("user@mate.co.kr"))
                    .password("encodedPassword123")
                    .name("홍길동")
                    .phone(PhoneNumber.of("010-1234-5678"))
                    .build();

            assertThat(member.getCompany()).isEqualTo(company);
            assertThat(member.getEmail().getValue()).isEqualTo("user@mate.co.kr");
            assertThat(member.getPassword()).isEqualTo("encodedPassword123");
            assertThat(member.getName()).isEqualTo("홍길동");
            assertThat(member.getPhone().getValue()).isEqualTo("01012345678");
        }

        @DisplayName("모든 필드를 포함하여 Member를 생성한다")
        @Test
        void builder_allFields_success() {
            Member member = Member.builder()
                    .company(company)
                    .email(Email.of("admin@mate.co.kr"))
                    .password("encodedPassword456")
                    .name("이관리")
                    .phone(PhoneNumber.of("010-9876-5432"))
                    .officePhone(PhoneNumber.of("02-1234-5678"))
                    .jobTitle("팀장")
                    .department("부서전략영업본부")
                    .profileImageUrl("https://example.com/profile.jpg")
                    .build();

            assertThat(member.getOfficePhone().getValue()).isEqualTo("0212345678");
            assertThat(member.getJobTitle()).isEqualTo("팀장");
            assertThat(member.getDepartment()).isEqualTo("부서전략영업본부");
            assertThat(member.getProfileImageUrl()).isEqualTo("https://example.com/profile.jpg");
        }
    }

    @Nested
    @DisplayName("초기 상태값 검증")
    class DefaultValues {

        @DisplayName("생성 시 emailVerified는 false이다")
        @Test
        void builder_emailVerified_defaultFalse() {
            Member member = createDefaultMember();

            assertThat(member.isEmailVerified()).isFalse();
        }

        @DisplayName("생성 시 twoFactorEnabled는 false이다")
        @Test
        void builder_twoFactorEnabled_defaultFalse() {
            Member member = createDefaultMember();

            assertThat(member.isTwoFactorEnabled()).isFalse();
        }

        @DisplayName("생성 시 status는 ACTIVE이다")
        @Test
        void builder_status_defaultActive() {
            Member member = createDefaultMember();

            assertThat(member.getStatus()).isEqualTo(MemberStatus.ACTIVE);
        }
    }

    @Nested
    @DisplayName("Email VO 소문자 정규화 연동")
    class EmailNormalization {

        @DisplayName("대문자 이메일로 Member를 생성해도 소문자로 저장된다")
        @Test
        void builder_upperCaseEmail_normalizedToLowerCase() {
            Member member = Member.builder()
                    .company(company)
                    .email(Email.of("Admin@Mate.CO.KR"))
                    .password("pw")
                    .name("테스트")
                    .phone(PhoneNumber.of("01011112222"))
                    .build();

            assertThat(member.getEmail().getValue()).isEqualTo("admin@mate.co.kr");
        }
    }

    private Member createDefaultMember() {
        return Member.builder()
                .company(company)
                .email(Email.of("test@mate.co.kr"))
                .password("encodedPassword")
                .name("테스트")
                .phone(PhoneNumber.of("01012345678"))
                .build();
    }
}
