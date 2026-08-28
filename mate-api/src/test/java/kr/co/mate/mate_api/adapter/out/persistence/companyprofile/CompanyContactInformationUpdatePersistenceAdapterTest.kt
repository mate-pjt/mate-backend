package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyContactInformationPersistenceCommand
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
class CompanyContactInformationUpdatePersistenceAdapterTest {
    @Autowired
    private lateinit var adapter: CompanyContactInformationUpdatePersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `phone과 updatedAt만 바꾸고 공식 정보와 대표 업종은 보존한다`() {
        val companyId = insertCompany("9444444444")
        val primaryIndustryId = insertPrimaryIndustry(companyId)
        val beforeProfile = immutableProfile(companyId)
        val beforeRepresentative = representativeState(companyId)

        val stored =
            requireNotNull(
                adapter.update(UpdateCompanyContactInformationPersistenceCommand(companyId, "02-9999-8888", FIRST_CHANGE)),
            )

        assertThat(stored.telephoneNumber).isEqualTo("02-9999-8888")
        assertThat(stored.updatedAt).isEqualTo(FIRST_CHANGE)
        assertThat(stored.toString()).contains("[REDACTED]").doesNotContain("02-9999-8888")
        assertThat(phone(companyId)).isEqualTo("02-9999-8888")
        assertThat(updatedAt(companyId)).isEqualTo(FIRST_CHANGE)
        assertThat(immutableProfile(companyId)).isEqualTo(beforeProfile)
        assertThat(representativeState(companyId)).isEqualTo(beforeRepresentative)
        assertThat(beforeRepresentative["selected_company_industry_id"]).isEqualTo(primaryIndustryId)
    }

    @Test
    fun `null로 비우고 다음 성공 요청이 마지막 저장값이 된다`() {
        val companyId = insertCompany("9555555555")

        adapter.update(UpdateCompanyContactInformationPersistenceCommand(companyId, null, FIRST_CHANGE))
        val last =
            requireNotNull(
                adapter.update(UpdateCompanyContactInformationPersistenceCommand(companyId, "031-777-8888", SECOND_CHANGE)),
            )

        assertThat(last.telephoneNumber).isEqualTo("031-777-8888")
        assertThat(last.updatedAt).isEqualTo(SECOND_CHANGE)
        assertThat(phone(companyId)).isEqualTo("031-777-8888")
        assertThat(updatedAt(companyId)).isEqualTo(SECOND_CHANGE)
    }

    @Test
    fun `삭제된 회사는 변경하지 않고 null을 반환한다`() {
        val companyId = insertCompany("9666666666", deleted = true)
        val beforePhone = phone(companyId)
        val beforeUpdatedAt = updatedAt(companyId)

        val stored = adapter.update(UpdateCompanyContactInformationPersistenceCommand(companyId, "02-0000-0000", FIRST_CHANGE))

        assertThat(stored).isNull()
        assertThat(phone(companyId)).isEqualTo(beforePhone)
        assertThat(updatedAt(companyId)).isEqualTo(beforeUpdatedAt)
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
                VALUES ('CONSTRUCTION','메이트건설',?,'김대표','04524','서울시 중구','101호',
                        2020,'02-1234-5678','LEGACY',?,?,?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                CREATED_AT,
                CREATED_AT,
                if (deleted) CREATED_AT.plusDays(1) else null,
            ),
        )

    private fun insertPrimaryIndustry(companyId: Long): Long {
        val companyIndustryId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_industries (company_id,industry_id,is_primary,created_at,updated_at)
                    SELECT ?,id,TRUE,?,? FROM industries WHERE code='4989'
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    CREATED_AT,
                    CREATED_AT,
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_industry_representative_states
                (company_id,representative_status,selected_company_industry_id,version,value_source,
                 confirmed_at,created_at,updated_at)
            VALUES (?,'SELECTED',?,1,'USER_CONFIRMED',?,?,?)
            """.trimIndent(),
            companyId,
            companyIndustryId,
            CREATED_AT,
            CREATED_AT,
            CREATED_AT,
        )
        return companyIndustryId
    }

    private fun immutableProfile(companyId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            """
            SELECT company_name,business_number,representative_name,verification_status,
                   zip_code,base_address,detail_address,established_year
            FROM companies WHERE id=?
            """.trimIndent(),
            companyId,
        )

    private fun representativeState(companyId: Long): Map<String, Any?> =
        jdbc.queryForMap(
            """
            SELECT representative_status,selected_company_industry_id,version,value_source,confirmed_at,created_at,updated_at
            FROM company_industry_representative_states WHERE company_id=?
            """.trimIndent(),
            companyId,
        )

    private fun phone(companyId: Long): String? =
        jdbc.queryForObject("SELECT phone FROM companies WHERE id=?", String::class.java, companyId)

    private fun updatedAt(companyId: Long): OffsetDateTime =
        requireNotNull(jdbc.queryForObject("SELECT updated_at FROM companies WHERE id=?", OffsetDateTime::class.java, companyId))

    private companion object {
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-27T00:00:00Z")
        val FIRST_CHANGE: OffsetDateTime = OffsetDateTime.parse("2026-08-28T01:00:00Z")
        val SECOND_CHANGE: OffsetDateTime = OffsetDateTime.parse("2026-08-28T02:00:00Z")
    }
}
