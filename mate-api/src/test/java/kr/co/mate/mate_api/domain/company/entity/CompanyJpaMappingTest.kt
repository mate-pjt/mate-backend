package kr.co.mate.mate_api.domain.company.entity

import jakarta.persistence.EntityManager
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.common.vo.Address
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.company.enums.EmployeeScale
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
class CompanyJpaMappingTest {
    @Autowired
    private lateinit var entityManager: EntityManager

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Nested
    @DisplayName("Company JPA 매핑")
    inner class JpaMapping {
        @DisplayName("저장 후 재조회하면 enum, embedded address, optional 값이 hydrate된다")
        @Test
        fun findById_persistedCompany_hydratesMappedFields() {
            val company =
                Company(
                    type = CompanyType.ANALYST,
                    companyName = "메이트분석",
                    businessNumber = BusinessNumber.of("1248100998"),
                    representativeName = "김대표",
                    logoUrl = "https://example.com/logo.png",
                    address =
                        Address(
                            zipCode = "06134",
                            baseAddress = "서울특별시 강남구 테헤란로",
                            detailAddress = "메이트빌딩 3층",
                        ),
                    employeeScale = EmployeeScale.OVER_HUNDRED,
                    establishedYear = 2010,
                    website = "https://mate.example.com",
                )
            entityManager.persist(company)
            entityManager.flush()
            val companyId = company.id!!
            entityManager.clear()

            val found = entityManager.find(Company::class.java, companyId)

            assertThat(found.type).isEqualTo(CompanyType.ANALYST)
            assertThat(found.companyName).isEqualTo("메이트분석")
            assertThat(found.businessNumber.value).isEqualTo("1248100998")
            assertThat(found.representativeName).isEqualTo("김대표")
            assertThat(found.logoUrl).isEqualTo("https://example.com/logo.png")
            assertThat(found.address?.zipCode).isEqualTo("06134")
            assertThat(found.address?.baseAddress).isEqualTo("서울특별시 강남구 테헤란로")
            assertThat(found.address?.detailAddress).isEqualTo("메이트빌딩 3층")
            assertThat(found.employeeScale).isEqualTo(EmployeeScale.OVER_HUNDRED)
            assertThat(found.establishedYear).isEqualTo(2010)
            assertThat(found.website).isEqualTo("https://mate.example.com")
        }

        @DisplayName("선택 필드 null 값도 저장 후 재조회하면 null로 유지된다")
        @Test
        fun findById_nullableFieldsOmitted_hydratesNulls() {
            val company =
                Company(
                    type = CompanyType.CLIENT,
                    companyName = "메이트건설",
                    businessNumber = BusinessNumber.of("2208162517"),
                    representativeName = "박대표",
                )
            entityManager.persist(company)
            entityManager.flush()
            val companyId = company.id!!
            entityManager.clear()

            val found = entityManager.find(Company::class.java, companyId)

            assertThat(found.logoUrl).isNull()
            assertThat(found.address).isNull()
            assertThat(found.employeeScale).isNull()
            assertThat(found.establishedYear).isNull()
            assertThat(found.website).isNull()
        }
    }

    @Nested
    @DisplayName("DDL 정합성")
    inner class DdlConsistency {
        @DisplayName("companies 주요 컬럼의 NOT NULL과 길이 제약이 존재한다")
        @Test
        fun migration_requiredColumns_haveNullabilityAndLengthConstraints() {
            val columns =
                jdbcTemplate
                    .queryForList(
                        """
                        SELECT column_name, is_nullable, character_maximum_length
                        FROM information_schema.columns
                        WHERE table_name = 'companies'
                          AND column_name IN (
                              'type',
                              'company_name',
                              'business_number',
                              'representative_name',
                              'logo_url',
                              'zip_code',
                              'base_address',
                              'detail_address',
                              'employee_scale',
                              'website'
                          )
                        """.trimIndent(),
                    ).associateBy { it["column_name"] as String }

            assertThat(columns["type"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["type"]?.get("character_maximum_length")).isEqualTo(20)
            assertThat(columns["company_name"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["company_name"]?.get("character_maximum_length")).isEqualTo(50)
            assertThat(columns["business_number"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["business_number"]?.get("character_maximum_length")).isEqualTo(10)
            assertThat(columns["representative_name"]?.get("is_nullable")).isEqualTo("NO")
            assertThat(columns["representative_name"]?.get("character_maximum_length")).isEqualTo(20)
            assertThat(columns["logo_url"]?.get("is_nullable")).isEqualTo("YES")
            assertThat(columns["logo_url"]?.get("character_maximum_length")).isEqualTo(255)
            assertThat(columns["zip_code"]?.get("character_maximum_length")).isEqualTo(10)
            assertThat(columns["base_address"]?.get("character_maximum_length")).isEqualTo(255)
            assertThat(columns["detail_address"]?.get("character_maximum_length")).isEqualTo(255)
            assertThat(columns["employee_scale"]?.get("character_maximum_length")).isEqualTo(30)
            assertThat(columns["website"]?.get("character_maximum_length")).isEqualTo(255)
        }
    }
}
