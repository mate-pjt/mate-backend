package kr.co.mate.mate_api.domain.member.entity

import jakarta.persistence.EntityManager
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.domain.company.entity.Company
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["spring.jpa.hibernate.ddl-auto=none"])
class MemberJpaMappingTest {
    @Autowired
    private lateinit var entityManager: EntityManager

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Nested
    @DisplayName("boolean 컬럼 매핑")
    inner class BooleanColumnMapping {
        @DisplayName("true 값으로 저장한 Member는 email_verified와 two_factor_enabled 컬럼에 true가 저장된다")
        @Test
        fun persist_trueBooleanValues_storesTrueInSnakeCaseColumns() {
            val member =
                persistMember(
                    email = "verified@mate.co.kr",
                    businessNumber = "1248100998",
                    isEmailVerified = true,
                    isTwoFactorEnabled = true,
                )

            val row =
                jdbcTemplate.queryForMap(
                    """
                    SELECT email_verified, two_factor_enabled, company_id
                    FROM members
                    WHERE id = ?
                    """.trimIndent(),
                    member.id,
                )

            assertThat(row["email_verified"]).isEqualTo(true)
            assertThat(row["two_factor_enabled"]).isEqualTo(true)
            assertThat(row["company_id"]).isEqualTo(member.company.id)
        }

        @DisplayName("기본값으로 저장한 Member는 email_verified와 two_factor_enabled 컬럼에 false가 저장된다")
        @Test
        fun persist_defaultBooleanValues_storesFalseInSnakeCaseColumns() {
            val member =
                persistMember(
                    email = "default@mate.co.kr",
                    businessNumber = "2208162517",
                )

            val row =
                jdbcTemplate.queryForMap(
                    """
                    SELECT email_verified, two_factor_enabled
                    FROM members
                    WHERE id = ?
                    """.trimIndent(),
                    member.id,
                )

            assertThat(row["email_verified"]).isEqualTo(false)
            assertThat(row["two_factor_enabled"]).isEqualTo(false)
        }

        @DisplayName("true 값으로 저장한 Member를 JPA로 재조회하면 boolean 필드가 true로 hydrate된다")
        @Test
        fun findById_trueBooleanValues_hydratesTrueValues() {
            val member =
                persistMember(
                    email = "hydrate-true@mate.co.kr",
                    businessNumber = "1248100998",
                    isEmailVerified = true,
                    isTwoFactorEnabled = true,
                )
            val memberId = member.id!!
            entityManager.clear()

            val found = entityManager.find(Member::class.java, memberId)

            assertThat(found.isEmailVerified).isTrue()
            assertThat(found.isTwoFactorEnabled).isTrue()
        }

        @DisplayName("기본값으로 저장한 Member를 JPA로 재조회하면 boolean 필드가 false로 hydrate된다")
        @Test
        fun findById_defaultBooleanValues_hydratesFalseValues() {
            val member =
                persistMember(
                    email = "hydrate-default@mate.co.kr",
                    businessNumber = "2208162517",
                )
            val memberId = member.id!!
            entityManager.clear()

            val found = entityManager.find(Member::class.java, memberId)

            assertThat(found.isEmailVerified).isFalse()
            assertThat(found.isTwoFactorEnabled).isFalse()
        }
    }

    @Nested
    @DisplayName("DDL 정합성")
    inner class DdlConsistency {
        @DisplayName("members 테이블에는 email_verified와 two_factor_enabled NOT NULL 컬럼이 존재한다")
        @Test
        fun migration_booleanColumns_existAsNotNullColumns() {
            val columns =
                jdbcTemplate
                    .queryForList(
                        """
                        SELECT column_name, is_nullable
                        FROM information_schema.columns
                        WHERE table_name = 'members'
                          AND column_name IN ('email_verified', 'two_factor_enabled')
                        """.trimIndent(),
                    ).associate { it["column_name"] to it["is_nullable"] }

            assertThat(columns)
                .containsEntry("email_verified", "NO")
                .containsEntry("two_factor_enabled", "NO")
        }

        @DisplayName("members 테이블에는 잘못된 boolean 파생 컬럼명이 존재하지 않는다")
        @Test
        fun migration_wrongBooleanColumnNames_doNotExist() {
            val wrongColumnNames =
                jdbcTemplate.queryForList(
                    """
                    SELECT column_name
                    FROM information_schema.columns
                    WHERE table_name = 'members'
                      AND column_name IN ('is_email_verified', 'is_two_factor_enabled')
                    """.trimIndent(),
                    String::class.java,
                )

            assertThat(wrongColumnNames).isEmpty()
        }

        @DisplayName("email_verified와 two_factor_enabled 컬럼의 DB 기본값은 false이다")
        @Test
        fun migration_booleanColumns_haveFalseDefaults() {
            val columnDefaults =
                jdbcTemplate
                    .queryForList(
                        """
                        SELECT column_name, column_default
                        FROM information_schema.columns
                        WHERE table_name = 'members'
                          AND column_name IN ('email_verified', 'two_factor_enabled')
                        """.trimIndent(),
                    ).associate { it["column_name"] to it["column_default"] }

            assertThat(columnDefaults["email_verified"].toString()).contains("false")
            assertThat(columnDefaults["two_factor_enabled"].toString()).contains("false")
        }
    }

    private fun persistMember(
        email: String,
        businessNumber: String,
        isEmailVerified: Boolean = false,
        isTwoFactorEnabled: Boolean = false,
    ): Member {
        val company =
            Company(
                type = CompanyType.CLIENT,
                companyName = "메이트건설",
                businessNumber = BusinessNumber.of(businessNumber),
                representativeName = "김대표",
            )
        entityManager.persist(company)

        val member =
            Member(
                company = company,
                email = Email.of(email),
                password = "encodedPassword",
                name = "홍길동",
                phone = PhoneNumber.of("010-1234-5678"),
                isEmailVerified = isEmailVerified,
                isTwoFactorEnabled = isTwoFactorEnabled,
            )
        entityManager.persist(member)
        entityManager.flush()

        return member
    }
}
