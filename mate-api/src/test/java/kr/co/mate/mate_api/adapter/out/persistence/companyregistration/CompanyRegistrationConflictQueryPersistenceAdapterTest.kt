package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CurrentCompanyRegistrationContextQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindCompanyRegistrationConflictQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.VerifiedCompanyRegistrationQueryPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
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
class CompanyRegistrationConflictQueryPersistenceAdapterTest {
    @Autowired private lateinit var port: CompanyRegistrationConflictQueryPort

    @Autowired private lateinit var verifiedCompanyPort: VerifiedCompanyRegistrationQueryPort

    @Autowired private lateinit var currentCompanyPort: CurrentCompanyRegistrationContextQueryPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `미인증 회사가 없으면 null이고 있으면 actor의 현재 소속과 문서관리 권한을 함께 반환한다`() {
        val businessNumber = BusinessNumber("1234567891")
        val ownerAccountId = insertAccount("conflict-owner@example.com")
        val outsiderAccountId = insertAccount("conflict-outsider@example.com")
        assertThat(port.find(FindCompanyRegistrationConflictQuery(ownerAccountId, businessNumber))).isNull()

        val companyId = insertCompany(businessNumber.value)
        val positionId = insertPosition(companyId)
        val membershipId = insertMembership(ownerAccountId, companyId, positionId)
        jdbc.update(
            "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) VALUES (?,?,?)",
            membershipId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
            NOW,
        )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,unverified_company_id,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?,?)",
            businessNumber.value,
            companyId,
            NOW,
            NOW,
        )

        val owner = requireNotNull(port.find(FindCompanyRegistrationConflictQuery(ownerAccountId, businessNumber)))
        assertThat(owner.existingCompanyId).isEqualTo(companyId)
        assertThat(owner.existingCompanyName).isEqualTo("미인증 회사")
        assertThat(owner.activeMembershipCompanyId).isEqualTo(companyId)
        assertThat(owner.canManageVerification).isTrue()

        val currentCompany = requireNotNull(currentCompanyPort.find(ownerAccountId))
        assertThat(currentCompany.companyId).isEqualTo(companyId)
        assertThat(currentCompany.companyName).isEqualTo("미인증 회사")
        assertThat(currentCompany.businessNumber).isEqualTo(businessNumber)
        assertThat(currentCompany.verificationStatus.name).isEqualTo("UNVERIFIED")
        assertThat(currentCompany.canManageVerification).isTrue()

        val outsider = requireNotNull(port.find(FindCompanyRegistrationConflictQuery(outsiderAccountId, businessNumber)))
        assertThat(outsider.activeMembershipCompanyId).isNull()
        assertThat(outsider.canManageVerification).isFalse()
        assertThat(currentCompanyPort.find(outsiderAccountId)).isNull()

        jdbc.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=? AND permission_code=?",
            membershipId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
        )
        assertThat(requireNotNull(currentCompanyPort.find(ownerAccountId)).canManageVerification).isFalse()
    }

    @Test
    fun `같은 사업자번호의 활성 인증 회사가 있을 때만 인증 회사 존재로 판단한다`() {
        val verifiedBusinessNumber = BusinessNumber("4600000002")
        val verifiedCompanyId = insertVerifiedCompany(verifiedBusinessNumber.value)
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,?,?)",
            verifiedBusinessNumber.value,
            verifiedCompanyId,
            NOW,
            NOW,
        )

        assertThat(verifiedCompanyPort.exists(verifiedBusinessNumber)).isTrue()
        assertThat(verifiedCompanyPort.exists(BusinessNumber("4600000003"))).isFalse()
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,verification_status,created_at,updated_at) " +
                    "VALUES ('CLIENT','미인증 회사',?,'UNVERIFIED',?,?) RETURNING id",
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
            ),
        )

    private fun insertVerifiedCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(" +
                    "type,company_name,business_number,representative_name,opening_date,verification_status," +
                    "verified_at,verification_evidence_purged_at,created_at,updated_at" +
                    ") VALUES ('CLIENT','인증 회사',?,'대표자','2020-01-01','VERIFIED',?,?,?,?) RETURNING id",
                Long::class.java,
                businessNumber,
                NOW,
                NOW,
                NOW,
                NOW,
            ),
        )

    private fun insertPosition(companyId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name,version,created_at,updated_at) " +
                    "VALUES (?,'CUSTOM','사원',1,?,?) RETURNING id",
                Long::class.java,
                companyId,
                NOW,
                NOW,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        positionId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_memberships(account_id,company_id,position_id,status,version,joined_at,created_at,updated_at) " +
                    "VALUES (?,?,?,'ACTIVE',1,?,?,?) RETURNING id",
                Long::class.java,
                accountId,
                companyId,
                positionId,
                NOW,
                NOW,
                NOW,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
