package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPermissionReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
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
class CompanyMembershipPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyMembershipPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute(
            "TRUNCATE TABLE company_membership_permissions, company_memberships, company_positions, accounts, companies " +
                "RESTART IDENTITY CASCADE",
        )
    }

    @Test
    fun `membership reads position and permission snapshot without legacy role truth`() {
        val fixture = fixture("admin@example.com", "1000000001")

        val inserted =
            port.insert(
                CompanyMembershipInsertCommand(
                    fixture.accountId,
                    fixture.companyId,
                    fixture.customPositionId,
                    admin(),
                    NOW,
                    NOW,
                ),
            )

        assertThat(inserted.positionId).isEqualTo(fixture.customPositionId)
        assertThat(inserted.positionName).isEqualTo("사원")
        assertThat(inserted.positionType).isEqualTo(CompanyPositionType.CUSTOM)
        assertThat(inserted.permissions).isEqualTo(admin())
        assertThat(inserted.version).isEqualTo(1L)
        assertThat(port.findActiveByAccountId(fixture.accountId)).isEqualTo(inserted)
    }

    @Test
    fun `insert는 active account constraint만 typed conflict이고 다른 DB detail은 안전한 500으로 숨긴다`() {
        val fixture = fixture("insert-safety@example.com", "1000000006")
        port.insert(command(fixture, viewer()))

        assertThrows<ActiveCompanyMembershipConflictException> {
            port.insert(command(fixture, viewer()))
        }

        val rawAccountId = Long.MAX_VALUE
        val error =
            assertThrows<MateException> {
                port.insert(
                    CompanyMembershipInsertCommand(
                        rawAccountId,
                        fixture.companyId,
                        fixture.customPositionId,
                        viewer(),
                        NOW,
                        NOW,
                    ),
                )
            }
        assertSafeDatabaseFailure(error, "fk_company_memberships_account", rawAccountId.toString())
    }

    @Test
    fun `permission과 state replace의 batch DB detail은 안전한 500으로 숨기고 transaction을 rollback한다`() {
        val fixture = fixture("replace-safety@example.com", "1000000007")
        val inserted = port.insert(command(fixture, viewer()))
        val nextPositionId = insertPosition(fixture.companyId, CompanyPositionType.CUSTOM, "과장")
        val rawConstraint = "ck_test_permission_secret_value"
        val rawPermission = "COMPANY_MEMBER_REMOVE"
        jdbc.execute(
            "ALTER TABLE company_membership_permissions ADD CONSTRAINT $rawConstraint " +
                "CHECK (permission_code <> '$rawPermission') NOT VALID",
        )
        try {
            val permissionError =
                assertThrows<MateException> {
                    port.replacePermissions(
                        CompanyMembershipPermissionReplaceCommand(inserted.id, 1L, admin(), NOW.plusHours(1)),
                    )
                }
            assertSafeDatabaseFailure(permissionError, rawConstraint, rawPermission)
            assertThat(port.findById(inserted.id)?.version).isEqualTo(1L)
            assertThat(port.findById(inserted.id)?.permissions).isEqualTo(viewer())

            val stateError =
                assertThrows<MateException> {
                    port.replaceState(
                        CompanyMembershipStateReplaceCommand(
                            inserted.id,
                            1L,
                            nextPositionId,
                            admin(),
                            NOW.plusHours(1),
                        ),
                    )
                }
            assertSafeDatabaseFailure(stateError, rawConstraint, rawPermission)
            val preserved = requireNotNull(port.findById(inserted.id))
            assertThat(preserved.version).isEqualTo(1L)
            assertThat(preserved.positionId).isEqualTo(fixture.customPositionId)
            assertThat(preserved.permissions).isEqualTo(viewer())
        } finally {
            jdbc.execute("ALTER TABLE company_membership_permissions DROP CONSTRAINT IF EXISTS $rawConstraint")
        }
    }

    @Test
    fun `permission replacement increments version and stale request preserves snapshot`() {
        val fixture = fixture("version@example.com", "1000000002")
        val inserted = port.insert(command(fixture, admin()))

        assertThat(port.replacePermissions(CompanyMembershipPermissionReplaceCommand(inserted.id, 1L, viewer(), NOW.plusHours(1))))
            .isTrue()
        val updated = requireNotNull(port.findById(inserted.id))
        assertThat(updated.version).isEqualTo(2L)
        assertThat(updated.permissions).isEqualTo(viewer())
        assertThat(
            port.replacePermissions(CompanyMembershipPermissionReplaceCommand(inserted.id, 1L, agent(), NOW.plusHours(2))),
        ).isFalse()
        assertThat(requireNotNull(port.findById(inserted.id)).permissions).isEqualTo(viewer())
    }

    @Test
    fun `admin count is computed from complete permission rows and lifecycle version is guarded`() {
        val fixture = fixture("count@example.com", "1000000003")
        val adminMembership = port.insert(command(fixture, admin()))
        val secondAccount = insertAccount("viewer@example.com")
        port.insert(
            CompanyMembershipInsertCommand(secondAccount, fixture.companyId, fixture.customPositionId, viewer(), NOW, NOW),
        )

        assertThat(port.countActiveAdmins(fixture.companyId)).isEqualTo(1)
        assertThat(
            port.end(
                CompanyMembershipEndCommand(
                    adminMembership.id,
                    adminMembership.version,
                    CompanyMembershipStatus.LEFT,
                    NOW.plusDays(1),
                    adminMembership.accountId,
                    NOW.plusDays(1),
                ),
            ),
        ).isTrue()
        assertThat(port.countActiveAdmins(fixture.companyId)).isZero()
        assertThat(requireNotNull(port.findById(adminMembership.id)).version).isEqualTo(2L)
    }

    @Test
    fun `position change is company-scoped and stale version preserves current position`() {
        val fixture = fixture("position@example.com", "1000000004")
        val inserted = port.insert(command(fixture, viewer()))
        val nextPositionId = insertPosition(fixture.companyId, CompanyPositionType.CUSTOM, "대리")

        assertThat(
            port.changePosition(
                CompanyMembershipPositionChangeCommand(inserted.id, 1L, nextPositionId, NOW.plusHours(1)),
            ),
        ).isTrue()
        val updated = requireNotNull(port.findById(inserted.id))
        assertThat(updated.positionId).isEqualTo(nextPositionId)
        assertThat(updated.positionName).isEqualTo("대리")
        assertThat(updated.version).isEqualTo(2L)

        assertThat(
            port.changePosition(
                CompanyMembershipPositionChangeCommand(inserted.id, 1L, fixture.customPositionId, NOW.plusHours(2)),
            ),
        ).isFalse()
        assertThat(requireNotNull(port.findById(inserted.id)).positionId).isEqualTo(nextPositionId)
    }

    @Test
    fun `state replacement changes position and permissions together and stale request changes neither`() {
        val fixture = fixture("state@example.com", "1000000005")
        val inserted = port.insert(command(fixture, admin()))
        val nextPositionId = insertPosition(fixture.companyId, CompanyPositionType.CUSTOM, "과장")

        assertThat(
            port.replaceState(
                CompanyMembershipStateReplaceCommand(
                    inserted.id,
                    1L,
                    nextPositionId,
                    agent(),
                    NOW.plusHours(1),
                ),
            ),
        ).isTrue()
        val updated = requireNotNull(port.findById(inserted.id))
        assertThat(updated.positionId).isEqualTo(nextPositionId)
        assertThat(updated.permissions).isEqualTo(agent())
        assertThat(updated.version).isEqualTo(2L)

        assertThat(
            port.replaceState(
                CompanyMembershipStateReplaceCommand(
                    inserted.id,
                    1L,
                    fixture.customPositionId,
                    viewer(),
                    NOW.plusHours(2),
                ),
            ),
        ).isFalse()
        val preserved = requireNotNull(port.findById(inserted.id))
        assertThat(preserved.positionId).isEqualTo(nextPositionId)
        assertThat(preserved.permissions).isEqualTo(agent())
    }

    @Test
    fun `in-place snapshot admins are excluded until applied regardless of draft decision`() {
        val fixture = fixture("initiator@example.com", "1000000008")
        val initiator = port.insert(command(fixture, admin()))
        val oldAccount = insertAccount("old-admin@example.com")
        val old = port.insert(CompanyMembershipInsertCommand(oldAccount, fixture.companyId, fixture.customPositionId, admin(), NOW, NOW))
        val outsider = insertAccount("joined-admin@example.com")
        port.insert(CompanyMembershipInsertCommand(outsider, fixture.companyId, fixture.customPositionId, admin(), NOW, NOW))
        val caseId = insertReviewCase(fixture, initiator.id, fixture.companyId, "IN_PLACE_MEMBER_REVIEW")
        insertPendingSnapshot(caseId, fixture.companyId, fixture.companyId, old.id, oldAccount, fixture.customPositionId)
        assertThat(port.countActiveAdmins(fixture.companyId)).isEqualTo(2)
        jdbc.update(
            "UPDATE company_merge_member_decisions SET decision='APPROVED', target_representative=FALSE, " +
                "target_position_id=?, permission_preset='ADMIN', decided_by_account_id=?, decided_at=? WHERE case_id=?",
            fixture.customPositionId,
            fixture.accountId,
            NOW,
            caseId,
        )
        assertThat(port.countActiveAdmins(fixture.companyId)).isEqualTo(2)
        jdbc.update("UPDATE company_merge_member_decisions SET decision='REJECTED' WHERE case_id=?", caseId)
        assertThat(port.countActiveAdmins(fixture.companyId)).isEqualTo(2)
        jdbc.update(
            "UPDATE company_merge_member_decisions SET decision='APPROVED', applied_membership_id=? WHERE case_id=?",
            old.id,
            caseId,
        )
        jdbc.update(
            "UPDATE company_merge_cases SET status='FINALIZED', finalized_by_account_id=?, finalized_member_count=1, finalized_at=? WHERE id=?",
            fixture.accountId,
            NOW,
            caseId,
        )
        assertThat(port.countActiveAdmins(fixture.companyId)).isEqualTo(3)
    }

    @Test
    fun `cross-company snapshot does not exclude the source admin`() {
        val fixture = fixture("cross-initiator@example.com", "1000000008")
        val initiator = port.insert(command(fixture, admin()))
        val sourceCompany =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,verification_status) " +
                        "VALUES ('CONSTRUCTION','source','1000000008','UNVERIFIED') RETURNING id",
                    Long::class.java,
                ),
            )
        val position = insertPosition(sourceCompany, CompanyPositionType.CUSTOM, "사원")
        val account = insertAccount("source-admin@example.com")
        val source = port.insert(CompanyMembershipInsertCommand(account, sourceCompany, position, admin(), NOW, NOW))
        val caseId = insertReviewCase(fixture, initiator.id, sourceCompany, "CROSS_COMPANY")
        insertPendingSnapshot(caseId, fixture.companyId, sourceCompany, source.id, account, position)
        assertThat(port.countActiveAdmins(sourceCompany)).isEqualTo(1)
        assertThat(port.countActiveAdmins(fixture.companyId)).isEqualTo(1)
    }

    private fun insertReviewCase(
        fixture: Fixture,
        initiatorId: Long,
        sourceCompanyId: Long,
        type: String,
    ): Long {
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES ('1000000008','VERIFIED',?,?,?)",
            fixture.companyId,
            NOW,
            NOW,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id," +
                    "initiated_by_account_id,initiator_membership_id,decision_due_at,manual_settings_decision,created_at,updated_at) " +
                    "VALUES ('1000000008',?,'REVIEW_PENDING',?,?,?,?,?,?,?,?) RETURNING id",
                Long::class.java,
                type,
                fixture.companyId,
                sourceCompanyId,
                fixture.accountId,
                initiatorId,
                NOW.plusDays(7).takeIf { type == "CROSS_COMPANY" },
                if (type == "CROSS_COMPANY") "PENDING" else "NOT_APPLICABLE",
                NOW,
                NOW,
            ),
        )
    }

    private fun insertPendingSnapshot(
        caseId: Long,
        target: Long,
        source: Long,
        membership: Long,
        account: Long,
        position: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_merge_member_decisions(case_id,verified_company_id,source_company_id,source_membership_id," +
                "source_account_id,source_position_id,source_position_type,source_position_name,decision,created_at,updated_at) " +
                "VALUES (?,?,?,?,?,?,'CUSTOM','사원','PENDING',?,?)",
            caseId,
            target,
            source,
            membership,
            account,
            position,
            NOW,
            NOW,
        )
    }

    private fun fixture(
        email: String,
        businessNumber: String,
    ): Fixture {
        val accountId = insertAccount(email)
        val companyId =
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '테스트 회사', ?, '대표자', 'LEGACY')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ) ?: error("company")
        insertPosition(companyId, CompanyPositionType.REPRESENTATIVE, "대표자")
        val customPositionId = insertPosition(companyId, CompanyPositionType.CUSTOM, "사원")
        return Fixture(accountId, companyId, customPositionId)
    }

    private fun insertAccount(email: String): Long =
        jdbc.queryForObject(
            "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
            Long::class.java,
            email,
        ) ?: error("account")

    private fun insertPosition(
        companyId: Long,
        type: CompanyPositionType,
        name: String,
    ): Long =
        jdbc.queryForObject(
            "INSERT INTO company_positions (company_id, type, name) VALUES (?, ?, ?) RETURNING id",
            Long::class.java,
            companyId,
            type.name,
            name,
        ) ?: error("position")

    private fun command(
        fixture: Fixture,
        permissions: kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet,
    ) = CompanyMembershipInsertCommand(
        fixture.accountId,
        fixture.companyId,
        fixture.customPositionId,
        permissions,
        NOW,
        NOW,
    )

    private fun viewer() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)

    private fun agent() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT)

    private fun admin() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)

    private fun assertSafeDatabaseFailure(
        error: MateException,
        vararg rawDetails: String,
    ) {
        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(error.cause).isNull()
        rawDetails.forEach { assertThat(error.message).doesNotContain(it) }
        assertThat(error.message).doesNotContain("PSQLException")
    }

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val customPositionId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T00:00:00Z")
    }
}
