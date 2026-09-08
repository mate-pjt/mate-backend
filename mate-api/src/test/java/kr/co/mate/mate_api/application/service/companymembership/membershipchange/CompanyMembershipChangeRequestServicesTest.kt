package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeCreateOutcome
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestsUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipChangeRequestServicesTest {
    @Autowired private lateinit var create: CreateCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var cancel: CancelCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var detail: GetCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var pages: GetCompanyMembershipChangeRequestsUseCase

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE TABLE accounts, companies RESTART IDENTITY CASCADE")
    }

    @Test
    fun `new request reuse by another admin and explicit cancel preserve pending membership and one notification`() {
        val f = fixture()
        val first = create.create(f.command())
        val id = requireNotNull(first.request).changeRequestId
        assertThat(first.outcome).isEqualTo(CompanyMembershipChangeCreateOutcome.CREATED)
        val another = member(f.company, "another@example.com", admin)
        val reused = create.create(f.command().copy(actorAccountId = another.first))
        assertThat(reused.outcome).isEqualTo(CompanyMembershipChangeCreateOutcome.REUSED)
        assertThat(reused.request?.changeRequestId).isEqualTo(id)
        assertThat(reused.request?.issuerAccountId).isEqualTo(f.actor)
        assertThat(count("account_notifications")).isEqualTo(1)
        assertThat(count("company_membership_change_request_commands")).isEqualTo(2)
        assertThat(
            jdbc.queryForObject("SELECT version FROM company_memberships WHERE id=?", Long::class.java, f.targetMembership),
        ).isEqualTo(1)
        val different = f.command().copy(positionId = position(f.company, "다른 제안"))
        assertThat(
            assertThrows<MateException> {
                create.create(different)
            }.errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.PENDING_CHANGE_REQUEST_CONFLICT)
        val cancelCommand = CancelCompanyMembershipChangeRequestCommand(another.first, id, 1, UUID.randomUUID())
        assertThat(cancel.cancel(cancelCommand).status).isEqualTo(CompanyMembershipChangeRequestStatus.CANCELED)
        assertThat(cancel.cancel(cancelCommand).status).isEqualTo(CompanyMembershipChangeRequestStatus.CANCELED)
        assertThat(create.create(different).request?.changeRequestId).isNotEqualTo(id)
    }

    @Test
    fun `create key replay after target changes returns original invalidated resource without recreating`() {
        val f = fixture()
        val command = f.command()
        val id = requireNotNull(create.create(command).request).changeRequestId
        jdbc.update("UPDATE company_memberships SET version=version+1 WHERE id=?", f.targetMembership)
        val replay = create.create(command)
        assertThat(replay.request?.changeRequestId).isEqualTo(id)
        assertThat(replay.request?.status).isEqualTo(CompanyMembershipChangeRequestStatus.INVALIDATED)
        assertThat(count("company_membership_change_requests")).isEqualTo(1)
        assertThat(count("account_notifications")).isEqualTo(1)
        assertThat(assertThrows<MateException> { create.create(command.copy(positionId = f.originalPosition)) }.errorCode)
            .isEqualTo(CompanyMembershipChangeRequestErrorCode.REQUEST_KEY_CONFLICT)
        val fresh = create.create(f.command().copy(expectedMembershipVersion = 2))
        assertThat(fresh.request?.changeRequestId).isNotEqualTo(id)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, id),
        ).isEqualTo("INVALIDATED")
    }

    @Test
    fun `latest no-op writes nothing while stale and self requests do not bypass guards`() {
        val f = fixture()
        val noOp = f.command().copy(positionId = f.originalPosition)
        assertThat(create.create(noOp).outcome).isEqualTo(CompanyMembershipChangeCreateOutcome.NO_CHANGE)
        assertThat(count("company_membership_change_requests")).isZero()
        assertThat(count("company_membership_change_request_commands")).isZero()
        assertThat(count("account_notifications")).isZero()
        assertThat(
            assertThrows<MateException> {
                create.create(noOp.copy(expectedMembershipVersion = 2))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.STALE_MEMBERSHIP_VERSION)
        assertThat(
            assertThrows<MateException> {
                create.create(noOp.copy(actorAccountId = f.target))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN)
    }

    @Test
    fun `notification failure rolls back request snapshots and command receipt`() {
        val f = fixture()
        jdbc.execute(
            "ALTER TABLE account_notifications ADD CONSTRAINT test_reject_change_notification CHECK (type <> 'COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED')",
        )
        try {
            assertThrows<DataIntegrityViolationException> { create.create(f.command()) }
            assertThat(count("account_notifications")).isZero()
            assertThat(count("company_membership_change_requests")).isZero()
            assertThat(count("company_membership_change_request_permissions")).isZero()
            assertThat(count("company_membership_change_request_commands")).isZero()
        } finally {
            jdbc.execute("ALTER TABLE account_notifications DROP CONSTRAINT test_reject_change_notification")
        }
    }

    @Test
    fun `invalidating cancellation commits request and key and repeats the same conflict`() {
        val f = fixture()
        val id = requireNotNull(create.create(f.command()).request).changeRequestId
        jdbc.update(
            "UPDATE company_positions SET deleted_at=CURRENT_TIMESTAMP, updated_at=CURRENT_TIMESTAMP WHERE id=?",
            f.proposedPosition,
        )
        val command = CancelCompanyMembershipChangeRequestCommand(f.actor, id, 1, UUID.randomUUID())
        repeat(2) {
            assertThat(
                assertThrows<MateException> {
                    cancel.cancel(command)
                }.errorCode,
            ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        }
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, id),
        ).isEqualTo("INVALIDATED")
        assertThat(
            jdbc.queryForObject("SELECT processed_by_account_id FROM company_membership_change_requests WHERE id=?", Long::class.java, id),
        ).isEqualTo(f.actor)
        assertThat(count("company_membership_change_request_commands")).isEqualTo(2)
        val result = detail.get(GetCompanyMembershipChangeRequestQuery(f.target, id))
        assertThat(result.status).isEqualTo(CompanyMembershipChangeRequestStatus.INVALIDATED)
        assertThat(result.invalidationReason?.name).isEqualTo("PROPOSED_POSITION_UNAVAILABLE")
    }

    @Test
    fun `company list applies target rank and effective status before pagination and count`() {
        val f = fixture(targetPermissions = agent)
        val manager = member(f.company, "manager@example.com", agent)
        val visible = requireNotNull(create.create(f.command().copy(actorAccountId = manager.first)).request).changeRequestId
        val hiddenTarget = member(f.company, "higher@example.com", admin)
        create.create(f.command().copy(membershipId = hiddenTarget.second))
        val page = pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(manager.first, f.company, page = 0, size = 1))
        assertThat(page.totalElements).isEqualTo(1)
        assertThat(page.content.map { it.changeRequestId }).containsExactly(visible)
        jdbc.update(
            "UPDATE company_positions SET deleted_at=CURRENT_TIMESTAMP, updated_at=CURRENT_TIMESTAMP WHERE id=?",
            f.proposedPosition,
        )
        assertThat(
            pages
                .findCompanyPage(
                    CompanyMembershipChangeRequestsQuery(manager.first, f.company, status = CompanyMembershipChangeRequestStatus.PENDING),
                ).totalElements,
        ).isZero()
        val invalid =
            pages.findCompanyPage(
                CompanyMembershipChangeRequestsQuery(manager.first, f.company, status = CompanyMembershipChangeRequestStatus.INVALIDATED),
            )
        assertThat(invalid.totalElements).isEqualTo(1)
        assertThat(invalid.content.single().changeRequestId).isEqualTo(visible)
        assertThat(assertThrows<MateException> { detail.get(GetCompanyMembershipChangeRequestQuery(manager.first, visible + 1)) }.errorCode)
            .isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
    }

    @Test
    fun `unknown target snapshot is admin-only history while issuer catalog changes do not invalidate`() {
        val f = fixture(targetPermissions = agent)
        val manager = member(f.company, "manager@example.com", agent)
        val id = requireNotNull(create.create(f.command().copy(actorAccountId = manager.first)).request).changeRequestId
        jdbc.execute("ALTER TABLE company_membership_change_request_permissions DROP CONSTRAINT chk_cmcr_permission_code")
        try {
            jdbc.update("INSERT INTO company_membership_change_request_permissions VALUES (?, 'POSITION', 'ISSUER', 'OLD_LEAF')", id)
            assertThat(
                detail.get(GetCompanyMembershipChangeRequestQuery(manager.first, id)).status,
            ).isEqualTo(CompanyMembershipChangeRequestStatus.PENDING)
            // POSITION의 전후 동일성은 보존하면서 catalog만 과거 코드로 만든다.
            listOf("BEFORE", "PROPOSED").forEach {
                jdbc.update("INSERT INTO company_membership_change_request_permissions VALUES (?, 'POSITION', ?, 'OLD_LEAF')", id, it)
            }
            assertThat(pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(manager.first, f.company)).totalElements).isZero()
            assertThat(
                detail.get(GetCompanyMembershipChangeRequestQuery(f.actor, id)).status,
            ).isEqualTo(CompanyMembershipChangeRequestStatus.INVALIDATED)
            assertThat(detail.get(GetCompanyMembershipChangeRequestQuery(f.target, id)).beforePermissionCodes).contains("OLD_LEAF")
            assertThat(
                assertThrows<MateException> {
                    cancel.cancel(CancelCompanyMembershipChangeRequestCommand(manager.first, id, 1, UUID.randomUUID()))
                }.errorCode,
            ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            assertThat(
                assertThrows<MateException> {
                    cancel.cancel(CancelCompanyMembershipChangeRequestCommand(f.actor, id, 1, UUID.randomUUID()))
                }.errorCode,
            ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        } finally {
            jdbc.update("DELETE FROM company_membership_change_request_permissions WHERE permission_code='OLD_LEAF'")
            val codes = CompanyPermission.entries.joinToString(",") { "'${it.name}'" }
            jdbc.execute(
                "ALTER TABLE company_membership_change_request_permissions ADD CONSTRAINT chk_cmcr_permission_code CHECK (permission_code IN ($codes))",
            )
        }
    }

    @Test
    fun `target can read ended membership history and source target lock prevents creation and no-op`() {
        val f = fixture()
        val id = requireNotNull(create.create(f.command()).request).changeRequestId
        jdbc.update(
            "UPDATE company_memberships SET status='REMOVED', ended_at=CURRENT_TIMESTAMP, ended_by_account_id=? WHERE id=?",
            f.actor,
            f.targetMembership,
        )
        assertThat(
            pages
                .findMyPage(CompanyMembershipChangeRequestsQuery(f.target))
                .content
                .single()
                .changeRequestId,
        ).isEqualTo(id)
        assertThat(
            detail.get(GetCompanyMembershipChangeRequestQuery(f.target, id)).status,
        ).isEqualTo(CompanyMembershipChangeRequestStatus.INVALIDATED)
        val other = fixture(1)
        lockInPlace(other)
        listOf(other.proposedPosition, other.originalPosition).forEach { position ->
            assertThat(
                assertThrows<MateException> {
                    create.create(other.command().copy(positionId = position))
                }.errorCode,
            ).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
    }

    @Test
    fun `current representative stays protected even when permission catalog no longer classifies target as admin`() {
        val f = fixture(targetPermissions = agent)
        val manager = member(f.company, "manager@example.com", agent)
        val id = requireNotNull(create.create(f.command().copy(actorAccountId = manager.first)).request).changeRequestId
        val representative =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'REPRESENTATIVE','대표자') RETURNING id",
                    Long::class.java,
                    f.company,
                ),
            )
        jdbc.update("UPDATE company_memberships SET position_id=?,version=version+1 WHERE id=?", representative, f.targetMembership)
        assertThat(pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(manager.first, f.company)).totalElements).isZero()
        assertThat(
            detail.get(GetCompanyMembershipChangeRequestQuery(f.actor, id)).status,
        ).isEqualTo(CompanyMembershipChangeRequestStatus.INVALIDATED)
    }

    private fun lockInPlace(f: Fixture) {
        val number = jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, f.company)
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            number,
            f.company,
        )
        jdbc.update(
            "INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,initiator_membership_id,review_requested_by_account_id,review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at) VALUES (?,'IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',?,?,?,?,?,?,CURRENT_TIMESTAMP,'NOT_APPLICABLE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            number,
            f.company,
            f.company,
            f.actor,
            f.actorMembership,
            f.actor,
            f.actorMembership,
        )
    }

    private fun fixture(
        index: Int = 0,
        targetPermissions: Set<CompanyPermission> = admin,
    ): Fixture {
        val company =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','요청 회사',?,'대표자','LEGACY') RETURNING id",
                    Long::class.java,
                    (
                        5100000000L +
                            index
                    ).toString(),
                ),
            )
        val actor = member(company, "actor$index@example.com", admin)
        val target = member(company, "target$index@example.com", targetPermissions)
        val original =
            requireNotNull(jdbc.queryForObject("SELECT position_id FROM company_memberships WHERE id=?", Long::class.java, target.second))
        return Fixture(company, actor.first, actor.second, target.first, target.second, original, position(company, "승낙할 직급"))
    }

    private fun member(
        company: Long,
        email: String,
        permissions: Set<CompanyPermission>,
    ): Pair<Long, Long> {
        val account =
            requireNotNull(
                jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email),
            )
        return account to
            jdbc.insertCompanyMembershipFixture(
                account,
                company,
                "ADMIN",
                "ACTIVE",
                OffsetDateTime.parse("2026-01-01T00:00Z"),
                permissions = permissions,
            )
    }

    private fun position(
        company: Long,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM',?) RETURNING id",
                Long::class.java,
                company,
                name,
            ),
        )

    private fun count(table: String): Long = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table", Long::class.java))

    private data class Fixture(
        val company: Long,
        val actor: Long,
        val actorMembership: Long,
        val target: Long,
        val targetMembership: Long,
        val originalPosition: Long,
        val proposedPosition: Long,
    ) {
        fun command() =
            CreateCompanyMembershipChangeRequestCommand(
                actor,
                targetMembership,
                1,
                UUID.randomUUID(),
                CompanyMembershipChangeKind.POSITION,
                proposedPosition,
            )
    }

    private companion object {
        val admin = CompanyPermissionPresetRegistry.adminPermissions
        val agent =
            CompanyPermissionPresetRegistry.agentPermissions +
                setOf(
                    CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT,
                    CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE,
                    CompanyPermission.COMPANY_MEMBER_REMOVE,
                )
    }
}
