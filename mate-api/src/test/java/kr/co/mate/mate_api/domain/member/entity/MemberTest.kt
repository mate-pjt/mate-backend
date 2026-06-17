package kr.co.mate.mate_api.domain.member.entity

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.domain.company.entity.Company
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.member.enums.MemberStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class MemberTest {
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
        @DisplayName("필수 필드만으로 Member를 생성한다")
        @Test
        fun requiredFieldsOnly_success() {
            val member =
                Member(
                    company = company,
                    email = Email.of("user@mate.co.kr"),
                    password = "encodedPassword123",
                    name = "홍길동",
                    phone = PhoneNumber.of("010-1234-5678"),
                )

            assertThat(member.company).isEqualTo(company)
            assertThat(member.email.value).isEqualTo("user@mate.co.kr")
            assertThat(member.password).isEqualTo("encodedPassword123")
            assertThat(member.name).isEqualTo("홍길동")
            assertThat(member.phone.value).isEqualTo("01012345678")
        }

        @DisplayName("모든 필드를 포함하여 Member를 생성한다")
        @Test
        fun allFields_success() {
            val member =
                Member(
                    company = company,
                    email = Email.of("admin@mate.co.kr"),
                    password = "encodedPassword456",
                    name = "이관리",
                    phone = PhoneNumber.of("010-9876-5432"),
                    officePhone = PhoneNumber.of("02-1234-5678"),
                    jobTitle = "팀장",
                    department = "부서전략영업본부",
                    profileImageUrl = "https://example.com/profile.jpg",
                )

            assertThat(member.officePhone?.value).isEqualTo("0212345678")
            assertThat(member.jobTitle).isEqualTo("팀장")
            assertThat(member.department).isEqualTo("부서전략영업본부")
            assertThat(member.profileImageUrl).isEqualTo("https://example.com/profile.jpg")
        }
    }

    @Nested
    @DisplayName("초기 상태값 검증")
    inner class DefaultValues {
        @DisplayName("생성 시 isEmailVerified는 false이다")
        @Test
        fun isEmailVerified_defaultFalse() {
            val member = createDefaultMember()
            assertThat(member.isEmailVerified).isFalse()
        }

        @DisplayName("생성 시 isTwoFactorEnabled는 false이다")
        @Test
        fun isTwoFactorEnabled_defaultFalse() {
            val member = createDefaultMember()
            assertThat(member.isTwoFactorEnabled).isFalse()
        }

        @DisplayName("생성 시 status는 ACTIVE이다")
        @Test
        fun status_defaultActive() {
            val member = createDefaultMember()
            assertThat(member.status).isEqualTo(MemberStatus.ACTIVE)
        }
    }

    @Nested
    @DisplayName("명시 상태값 검증")
    inner class ExplicitValues {
        @DisplayName("생성 시 isEmailVerified를 true로 지정하면 true로 저장된다")
        @Test
        fun isEmailVerified_explicitTrue_preserved() {
            val member = createDefaultMember(isEmailVerified = true)

            assertThat(member.isEmailVerified).isTrue()
        }

        @DisplayName("생성 시 isTwoFactorEnabled를 true로 지정하면 true로 저장된다")
        @Test
        fun isTwoFactorEnabled_explicitTrue_preserved() {
            val member = createDefaultMember(isTwoFactorEnabled = true)

            assertThat(member.isTwoFactorEnabled).isTrue()
        }

        @DisplayName("생성 시 이메일 인증과 2FA를 모두 true로 지정하면 둘 다 true로 저장된다")
        @Test
        fun booleanFlags_explicitTrueTogether_preserved() {
            val member =
                createDefaultMember(
                    isEmailVerified = true,
                    isTwoFactorEnabled = true,
                )

            assertThat(member.isEmailVerified).isTrue()
            assertThat(member.isTwoFactorEnabled).isTrue()
        }

        @DisplayName("생성 시 status를 명시하면 해당 상태로 저장된다")
        @Test
        fun status_explicitValue_preserved() {
            val member = createDefaultMember(status = MemberStatus.SUSPENDED)

            assertThat(member.status).isEqualTo(MemberStatus.SUSPENDED)
        }
    }

    @Nested
    @DisplayName("Email VO 소문자 정규화 연동")
    inner class EmailNormalization {
        @DisplayName("대문자 이메일로 Member를 생성해도 소문자로 저장된다")
        @Test
        fun upperCaseEmail_normalizedToLowerCase() {
            val member =
                Member(
                    company = company,
                    email = Email.of("Admin@Mate.CO.KR"),
                    password = "pw",
                    name = "테스트",
                    phone = PhoneNumber.of("01011112222"),
                )

            assertThat(member.email.value).isEqualTo("admin@mate.co.kr")
        }
    }

    private fun createDefaultMember(
        isEmailVerified: Boolean = false,
        isTwoFactorEnabled: Boolean = false,
        status: MemberStatus = MemberStatus.ACTIVE,
    ): Member =
        Member(
            company = company,
            email = Email.of("test@mate.co.kr"),
            password = "encodedPassword",
            name = "테스트",
            phone = PhoneNumber.of("01012345678"),
            isEmailVerified = isEmailVerified,
            isTwoFactorEnabled = isTwoFactorEnabled,
            status = status,
        )
}
