package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.domain.company.entity.Company
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.member.entity.Member
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class MemberRoleTest {
    private lateinit var member: Member

    @BeforeEach
    fun setUp() {
        val company =
            Company(
                type = CompanyType.CLIENT,
                companyName = "메이트건설",
                businessNumber = BusinessNumber.of("1248100998"),
                representativeName = "김대표",
            )

        member =
            Member(
                company = company,
                email = Email.of("test@mate.co.kr"),
                password = "encodedPassword",
                name = "테스트",
                phone = PhoneNumber.of("01012345678"),
            )
    }

    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("Member와 Role로 MemberRole을 생성한다")
        @Test
        fun withMemberAndRole_success() {
            val role = Role(name = "ROLE_USER")
            val memberRole =
                MemberRole(
                    member = member,
                    role = role,
                )

            assertThat(memberRole.member).isEqualTo(member)
            assertThat(memberRole.role).isEqualTo(role)
            assertThat(memberRole.id).isNull()
        }
    }
}
