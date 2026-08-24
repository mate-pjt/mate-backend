package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyPositionPersistenceAdapterTest {
    @Autowired
    private lateinit var positions: CompanyPositionPort

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts, company_memberships, company_positions, companies RESTART IDENTITY CASCADE")
    }

    @Test
    fun `position query is company-scoped and ignores soft-deleted custom position`() {
        val companyId =
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '테스트', '1000000010', '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
            ) ?: error("company")
        val representativeId = insertPosition(companyId, "REPRESENTATIVE", "대표자", false)
        val deletedId = insertPosition(companyId, "CUSTOM", "사원", true)
        val otherCompanyId = insertCompany("2000000010")
        val otherPositionId = insertPosition(otherCompanyId, "CUSTOM", "외부 직급", false)

        assertThat(positions.findRepresentative(companyId)?.id).isEqualTo(representativeId)
        assertThat(positions.findActiveById(companyId, deletedId)).isNull()
        assertThat(positions.findActiveById(companyId, otherPositionId)).isNull()
        assertThat(positions.findRepresentative(companyId)?.type).isEqualTo(CompanyPositionType.REPRESENTATIVE)
    }

    @Test
    fun `active 목록은 대표자 custom name id 순서이고 deleted company는 존재하지 않는다`() {
        val companyId = insertCompany("3000000010")
        val representativeId = insertPosition(companyId, "REPRESENTATIVE", "대표자", false)
        val zId = insertPosition(companyId, "CUSTOM", "Zulu", false)
        val a2Id = insertPosition(companyId, "CUSTOM", "Alpha", false)
        val a1Id = insertPosition(companyId, "CUSTOM", "Beta", false)
        insertPosition(companyId, "CUSTOM", "숨김", true)

        assertThat(positions.existsActiveCompany(companyId)).isTrue()
        assertThat(positions.findAllActive(companyId).map { it.id })
            .containsExactly(representativeId, a2Id, a1Id, zId)

        jdbc.update("UPDATE companies SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", companyId)
        assertThat(positions.existsActiveCompany(companyId)).isFalse()
    }

    @Test
    fun `create rename은 활성 이름 constraint만 typed conflict로 변환한다`() {
        val companyId = insertCompany("4000000010")
        insertPosition(companyId, "REPRESENTATIVE", "대표자", false)
        val first = positions.insertCustom(companyId, "사원", NOW)

        assertThrows<ActiveCompanyPositionNameConflictException> {
            positions.insertCustom(companyId, "사원", NOW)
        }
        val unsafeName = "비밀\n직급"
        assertSafeDatabaseFailure(unsafeName) { positions.insertCustom(companyId, unsafeName, NOW) }

        val second = positions.insertCustom(companyId, "대리", NOW)
        assertThrows<ActiveCompanyPositionNameConflictException> {
            positions.renameCustom(companyId, second.id, second.version, first.name, NOW.plusMinutes(1))
        }
        assertThat(positions.findActiveById(companyId, second.id)?.name).isEqualTo("대리")
        assertSafeDatabaseFailure(unsafeName) {
            positions.renameCustom(companyId, second.id, second.version, unsafeName, NOW.plusMinutes(1))
        }
        assertThat(positions.findActiveById(companyId, second.id)?.name).isEqualTo("대리")
    }

    @Test
    fun `active membership만 delete reference이고 soft delete 뒤 같은 이름을 새 ID로 재생성한다`() {
        val companyId = insertCompany("5000000010")
        insertPosition(companyId, "REPRESENTATIVE", "대표자", false)
        val position = positions.insertCustom(companyId, "사원", NOW)
        val activeAccount = insertAccount("active-position@example.com")
        val endedAccount = insertAccount("ended-position@example.com")
        val active = insertMembership(activeAccount, companyId, position.id)
        val ended = insertMembership(endedAccount, companyId, position.id)
        endMembership(ended, endedAccount)

        assertThat(positions.countActiveMembershipReferences(companyId, position.id)).isEqualTo(1)
        endMembership(active, activeAccount)
        assertThat(positions.countActiveMembershipReferences(companyId, position.id)).isZero()

        assertThat(positions.softDeleteCustom(companyId, position.id, position.version, NOW.plusHours(1))).isTrue()
        assertThat(positions.findActiveById(companyId, position.id)).isNull()
        val recreated = positions.insertCustom(companyId, "사원", NOW.plusHours(2))
        assertThat(recreated.id).isNotEqualTo(position.id)
    }

    @Test
    fun `rename과 delete는 company scope version type을 조건으로 원자 변경한다`() {
        val companyId = insertCompany("6000000010")
        val representativeId = insertPosition(companyId, "REPRESENTATIVE", "대표자", false)
        val custom = positions.insertCustom(companyId, "사원", NOW)
        val otherCompanyId = insertCompany("7000000010")

        assertThat(positions.renameCustom(otherCompanyId, custom.id, 1L, "대리", NOW)).isFalse()
        assertThat(positions.renameCustom(companyId, custom.id, 2L, "대리", NOW)).isFalse()
        assertThat(positions.renameCustom(companyId, representativeId, 1L, "대표", NOW)).isFalse()
        assertThat(positions.renameCustom(companyId, custom.id, 1L, "대리", NOW)).isTrue()
        assertThat(positions.softDeleteCustom(companyId, custom.id, 1L, NOW)).isFalse()
        assertThat(positions.softDeleteCustom(companyId, custom.id, 2L, NOW.plusHours(1))).isTrue()
    }

    private fun insertCompany(businessNumber: String): Long =
        jdbc.queryForObject(
            """
            INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
            VALUES ('CONSTRUCTION', '다른 회사', ?, '대표자', 'LEGACY') RETURNING id
            """.trimIndent(),
            Long::class.java,
            businessNumber,
        ) ?: error("company")

    private fun insertAccount(email: String): Long =
        jdbc.queryForObject(
            "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
            Long::class.java,
            email,
        ) ?: error("account")

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        positionId: Long,
    ): Long =
        memberships
            .insert(
                CompanyMembershipInsertCommand(
                    accountId,
                    companyId,
                    positionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    NOW,
                    NOW,
                ),
            ).id

    private fun endMembership(
        membershipId: Long,
        accountId: Long,
    ) {
        jdbc.update(
            """
            UPDATE company_memberships
            SET status = 'LEFT', ended_at = CURRENT_TIMESTAMP,
                ended_by_account_id = ?, updated_at = CURRENT_TIMESTAMP
            WHERE id = ?
            """.trimIndent(),
            accountId,
            membershipId,
        )
    }

    private fun insertPosition(
        companyId: Long,
        type: String,
        name: String,
        deleted: Boolean,
    ): Long =
        jdbc.queryForObject(
            """
            INSERT INTO company_positions (company_id, type, name, updated_at, deleted_at)
            VALUES (?, ?, ?, CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE CURRENT_TIMESTAMP END,
                CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            companyId,
            type,
            name,
            deleted,
            deleted,
        ) ?: error("position")

    private fun assertSafeDatabaseFailure(
        unsafeValue: String,
        operation: () -> Any,
    ) {
        val error = assertThrows<MateException> { operation() }
        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(error.cause).isNull()
        assertThat(error.message)
            .doesNotContain("chk_company_positions_name")
            .doesNotContain(unsafeValue)
            .doesNotContain("PSQLException")
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-25T00:00:00Z")
    }
}
