package kr.co.mate.mate_api.adapter.out.persistence.companysearch

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanySearchPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanySearchQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE company_membership_requests, company_positions, companies RESTART IDENTITY CASCADE")
    }

    @Test
    fun `name search orders exact prefix contains then VERIFIED and stable id`() {
        val contains = insertCompany("에이메이트상사", "1000000001", CompanyVerificationStatus.LEGACY)
        val prefixUnverified = insertCompany("메이트 물산", "1000000002", CompanyVerificationStatus.UNVERIFIED)
        val prefixVerified = insertCompany("메이트 건설", "1000000003", CompanyVerificationStatus.VERIFIED)
        val exactLegacy = insertCompany("메이트", "1000000004", CompanyVerificationStatus.LEGACY)
        val exactVerified = insertCompany("메이트", "1000000005", CompanyVerificationStatus.VERIFIED)
        val deleted = insertCompany("메이트 삭제", "1000000006", CompanyVerificationStatus.VERIFIED, deleted = true)

        val result = port.findPage(CompanySearchPageQuery("메이트", CompanySearchType.COMPANY_NAME, 0, 10))

        assertThat(result.content.map { it.companyId })
            .containsExactly(exactVerified, exactLegacy, prefixVerified, prefixUnverified, contains)
            .doesNotContain(deleted)
        assertThat(result.totalElements).isEqualTo(5)
        assertThat(result.content.map { it.verificationStatus })
            .contains(CompanyVerificationStatus.LEGACY, CompanyVerificationStatus.UNVERIFIED, CompanyVerificationStatus.VERIFIED)
    }

    @Test
    fun `business number is exact and page count uses the same relation`() {
        val expected = insertCompany("정확 회사", "2000000001", CompanyVerificationStatus.UNVERIFIED)
        insertCompany("다른 회사", "2000000002", CompanyVerificationStatus.VERIFIED)

        val result = port.findPage(CompanySearchPageQuery("2000000001", CompanySearchType.BUSINESS_NUMBER, 0, 1))

        assertThat(result.content.single().companyId).isEqualTo(expected)
        assertThat(result.totalElements).isEqualTo(1)
        assertThat(port.findPage(CompanySearchPageQuery("2000000001", CompanySearchType.BUSINESS_NUMBER, 1, 1)).content)
            .isEmpty()
    }

    @Test
    fun `active company lookup returns public fields and excludes deleted company`() {
        val active = insertCompany("활성 회사", "2000000003", CompanyVerificationStatus.VERIFIED)
        val deleted = insertCompany("삭제 회사", "2000000004", CompanyVerificationStatus.LEGACY, deleted = true)

        val result = requireNotNull(port.findActiveById(active))

        assertThat(result.companyName).isEqualTo("활성 회사")
        assertThat(result.businessNumber).isEqualTo("2000000003")
        assertThat(result.baseAddress).isEqualTo("서울특별시")
        assertThat(result.verificationStatus).isEqualTo(CompanyVerificationStatus.VERIFIED)
        assertThat(port.findActiveById(deleted)).isNull()
    }

    private fun insertCompany(
        name: String,
        businessNumber: String,
        status: CompanyVerificationStatus,
        deleted: Boolean = false,
    ): Long {
        val verifiedAt = NOW.takeIf { status == CompanyVerificationStatus.VERIFIED }
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, base_address,
                     verification_status, opening_date, verified_at, verification_evidence_purged_at, deleted_at,
                     created_at, updated_at)
                VALUES ('CONSTRUCTION', ?, ?, '대표자', '서울특별시', ?,
                        CASE WHEN ? = 'VERIFIED' THEN DATE '2020-01-01' ELSE NULL END,
                        ?, ?, CASE WHEN ? THEN ? ELSE NULL END, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
                status.name,
                status.name,
                verifiedAt,
                verifiedAt,
                deleted,
                NOW,
                NOW.minusDays(1),
                NOW,
            ),
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
