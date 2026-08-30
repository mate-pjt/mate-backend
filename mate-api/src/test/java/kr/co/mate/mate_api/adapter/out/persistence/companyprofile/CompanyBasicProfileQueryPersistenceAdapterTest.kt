package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyBasicProfileQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var adapter: CompanyBasicProfileQueryPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `current SELECTED 대표 상태가 legacy primary와 여러 history보다 우선한다`() {
        val companyId = insertCompany("9111111111")
        val legacyPrimaryId = insertCompanyIndustry(companyId, "4989", primary = true)
        val currentPrimaryId = insertCompanyIndustry(companyId, "4991", primary = false)
        insertCompanyIndustry(companyId, "4991", primary = false, deleted = true)
        insertRepresentativeHistory(companyId, legacyPrimaryId, currentPrimaryId)
        insertRepresentativeState(companyId, currentPrimaryId, "SELECTED")

        val profile = requireNotNull(adapter.findActive(companyId))

        assertThat(profile.companyName).isEqualTo("메이트건설")
        assertThat(profile.businessNumber).isEqualTo("9111111111")
        assertThat(profile.verificationStatus).isEqualTo(CompanyVerificationStatus.LEGACY)
        assertThat(profile.zipCode).isEqualTo("04524")
        assertThat(profile.telephoneNumber).isEqualTo("02-1234-5678")
        assertThat(profile.establishedYear).isEqualTo(2020)
        assertThat(profile.primaryIndustry?.code).isEqualTo("4991")
        assertThat(profile.primaryIndustry?.name).isEqualTo("금속창호ㆍ지붕건축물조립공사업")
        assertThat(profile.primaryIndustries.map { it.code }).containsExactly("4989", "4991")
        assertThat(profile.primaryIndustries.map { it.name })
            .containsExactly("지반조성ㆍ포장공사업", "금속창호ㆍ지붕건축물조립공사업")
        assertThat(profile.updatedAt).isEqualTo(NOW)
    }

    @Test
    fun `UNVERIFIED nullable 기본 정보와 UNDETERMINED 대표 상태를 null로 보존한다`() {
        val companyId = insertUnverifiedCompany("9222222222")
        insertRepresentativeState(companyId, null, "UNDETERMINED")

        val profile = requireNotNull(adapter.findActive(companyId))

        assertThat(profile.representativeName).isNull()
        assertThat(profile.zipCode).isNull()
        assertThat(profile.baseAddress).isNull()
        assertThat(profile.detailAddress).isNull()
        assertThat(profile.telephoneNumber).isNull()
        assertThat(profile.establishedYear).isNull()
        assertThat(profile.primaryIndustry).isNull()
        assertThat(profile.primaryIndustries).isEmpty()
    }

    @Test
    fun `삭제된 회사는 조회하지 않는다`() {
        val companyId = insertCompany("9333333333", deleted = true)

        assertThat(adapter.findActive(companyId)).isNull()
    }

    private fun insertCompany(
        businessNumber: String,
        deleted: Boolean = false,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type,company_name,business_number,representative_name,zip_code,base_address,detail_address,
                     established_year,phone,verification_status,created_at,updated_at,deleted_at)
                VALUES ('CONSTRUCTION','메이트건설',?,'김대표','04524','서울시 중구',NULL,
                        2020,'02-1234-5678','LEGACY',?,?,?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
                if (deleted) NOW else null,
            ),
        )

    private fun insertUnverifiedCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type,company_name,business_number,representative_name,verification_status,created_at,updated_at)
                VALUES ('CONSTRUCTION','미확인 건설',?,NULL,'UNVERIFIED',?,?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
            ),
        )

    private fun insertCompanyIndustry(
        companyId: Long,
        industryCode: String,
        primary: Boolean,
        deleted: Boolean = false,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_industries (company_id,industry_id,is_primary,created_at,updated_at,deleted_at)
                SELECT ?, id, ?, ?, ?, ? FROM industries WHERE code = ?
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                companyId,
                primary,
                NOW,
                NOW,
                if (deleted) NOW else null,
                industryCode,
            ),
        )

    private fun insertRepresentativeState(
        companyId: Long,
        selectedCompanyIndustryId: Long?,
        status: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_industry_representative_states
                (company_id,representative_status,selected_company_industry_id,version,value_source,
                 confirmed_at,created_at,updated_at)
            VALUES (?,?,?,2,'USER_CONFIRMED',?,?,?)
            """.trimIndent(),
            companyId,
            status,
            selectedCompanyIndustryId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertRepresentativeHistory(
        companyId: Long,
        legacyPrimaryId: Long,
        currentPrimaryId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO company_industry_representative_history
                (company_id,action,before_status,after_status,before_selected_company_industry_id,
                 after_selected_company_industry_id,resulting_version,value_source,valid_from,valid_to,created_at)
            VALUES (?,'LEGACY_BASELINE',NULL,'SELECTED',NULL,?,1,'USER_CONFIRMED',?,?,?)
            """.trimIndent(),
            companyId,
            legacyPrimaryId,
            NOW.minusDays(2),
            NOW.minusDays(1),
            NOW.minusDays(2),
        )
        val accountId = insertAccount()
        jdbc.update(
            """
            INSERT INTO company_industry_representative_history
                (company_id,action,before_status,after_status,before_selected_company_industry_id,
                 after_selected_company_industry_id,resulting_version,value_source,confirmed_by_account_id,
                 valid_from,created_at)
            VALUES (?,'UPDATE','SELECTED','SELECTED',?,?,2,'USER_CONFIRMED',?,?,?)
            """.trimIndent(),
            companyId,
            legacyPrimaryId,
            currentPrimaryId,
            accountId,
            NOW.minusDays(1),
            NOW.minusDays(1),
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO accounts (email,status)
                VALUES (?, 'ACTIVE')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "mat159-${System.nanoTime()}@example.com",
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-28T10:00:00+09:00")
    }
}
