package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipchange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companymerge.CompanyMergeOwnedDataPurger
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandKeyConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestCompleteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.PendingCompanyMembershipChangeRequestConflictException
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePermissionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePositionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeProposal
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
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
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipChangeRequestPersistenceAdapterTest {
    @Autowired private lateinit var requests: CompanyMembershipChangeRequestPort

    @Autowired private lateinit var commands: CompanyMembershipChangeCommandPort

    @Autowired private lateinit var purger: CompanyMergeOwnedDataPurger

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE TABLE accounts, companies RESTART IDENTITY CASCADE")
    }

    @Test
    fun `all kinds preserve immutable snapshots without changing membership and never expire by time`() {
        CompanyMembershipChangeKind.entries.forEachIndexed { index, kind ->
            val command = fixture(index, kind)
            val row = requests.insert(command)
            assertThat(row.proposal).isEqualTo(command.proposal)
            assertThat(row.version).isEqualTo(1)
            assertThat(row.status).isEqualTo(CompanyMembershipChangeRequestStatus.PENDING)
            jdbc.update(
                "UPDATE company_positions SET name = '새 이름', version = version + 1 WHERE id = ?",
                command.proposal.beforePosition.id,
            )
            assertThat(
                requests
                    .findById(row.id)
                    ?.proposal
                    ?.beforePosition
                    ?.name,
            ).isEqualTo("테스트 직급")
            assertThat(requests.findPendingByTarget(row.targetMembershipId)?.id).isEqualTo(row.id)
            assertThat(
                jdbc.queryForObject("SELECT version FROM company_memberships WHERE id = ?", Long::class.java, row.targetMembershipId),
            ).isEqualTo(1)
            assertThat(row.createdAt).isEqualTo(NOW.minusDays(40))
        }
    }

    @Test
    fun `pending unique allows new request only after terminal transition and stale completion cannot win`() {
        val command = fixture()
        val first = requests.insert(command)
        assertThrows<PendingCompanyMembershipChangeRequestConflictException> { requests.insert(command) }
        val complete =
            CompanyMembershipChangeRequestCompleteCommand(
                first.id,
                1,
                CompanyMembershipChangeRequestStatus.CANCELED,
                NOW,
                command.issuerAccountId,
            )
        assertThat(requests.complete(complete)).isTrue()
        assertThat(requests.complete(complete.copy(status = CompanyMembershipChangeRequestStatus.REJECTED))).isFalse()
        assertThat(requests.findById(first.id)?.version).isEqualTo(2)
        assertThat(requests.insert(command).id).isNotEqualTo(first.id)
    }

    @Test
    fun `database rejects mismatched identities nullable payload lifecycle and duplicate permissions`() {
        val command = fixture()
        val row = requests.insert(command)
        val other = fixture(1)
        val mutations =
            listOf(
                "target_account_id = ${command.issuerAccountId}",
                "issuer_membership_id = ${other.issuerMembershipId}",
                "proposed_position_id = ${other.proposal.beforePosition.id}",
                "proposed_position_version = NULL",
                "before_position_version = 0",
                "version = 0",
                "status = 'APPLIED'",
                "processed_by_account_id = ${command.issuerAccountId}",
                "applied_membership_version = 2",
                "invalidation_reason = 'TARGET_CHANGED'",
            )
        mutations.forEach { assignment ->
            assertThrows<DataIntegrityViolationException>(assignment) {
                jdbc.update("UPDATE company_membership_change_requests SET $assignment WHERE id = ?", row.id)
            }
        }
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                "INSERT INTO company_membership_change_request_permissions SELECT * FROM company_membership_change_request_permissions WHERE request_id = ? LIMIT 1",
                row.id,
            )
        }
        assertThat(requests.findById(row.id)?.status).isEqualTo(CompanyMembershipChangeRequestStatus.PENDING)
    }

    @Test
    fun `remove cannot store proposed permissions or mismatched parent kind and invalidation records actual executor`() {
        val command = fixture(kind = CompanyMembershipChangeKind.REMOVE)
        val row = requests.insert(command)
        listOf("REMOVE" to "PROPOSED", "POSITION" to "PROPOSED").forEach { (kind, snapshot) ->
            assertThrows<DataIntegrityViolationException> {
                jdbc.update(
                    "INSERT INTO company_membership_change_request_permissions VALUES (?, ?, ?, 'COMPANY_INFORMATION_VIEW')",
                    row.id,
                    kind,
                    snapshot,
                )
            }
        }
        assertThat(
            requests.complete(
                CompanyMembershipChangeRequestCompleteCommand(
                    row.id,
                    1,
                    CompanyMembershipChangeRequestStatus.INVALIDATED,
                    NOW,
                    command.issuerAccountId,
                    invalidationReason = CompanyMembershipChangeInvalidationReason.TARGET_CHANGED,
                ),
            ),
        ).isTrue()
        assertThat(requests.findById(row.id)?.processedByAccountId).isEqualTo(command.issuerAccountId)
        assertThat(requests.findById(row.id)?.appliedMembershipVersion).isNull()
    }

    @Test
    fun `applied requires exact next membership version and command keys are shared across operations`() {
        val command = fixture()
        val row = requests.insert(command)
        val completion =
            CompanyMembershipChangeRequestCompleteCommand(
                row.id,
                1,
                CompanyMembershipChangeRequestStatus.APPLIED,
                NOW,
                row.targetAccountId,
                3,
            )
        assertThrows<MateException> { requests.complete(completion) }
        assertThat(requests.complete(completion.copy(appliedMembershipVersion = 2))).isTrue()
        val key = UUID.randomUUID()
        val saved =
            CompanyMembershipChangeCommandRecord(
                row.companyId,
                row.targetAccountId,
                CompanyMembershipChangeOperation.ACCEPT,
                key,
                "a".repeat(64),
                row.id,
                CompanyMembershipChangeRequestStatus.APPLIED,
                2,
                2,
                NOW,
            )
        commands.insert(saved)
        val restored = requireNotNull(commands.find(row.companyId, row.targetAccountId, key))
        assertThat(restored.processedAt.toInstant()).isEqualTo(saved.processedAt.toInstant())
        assertThat(restored.copy(processedAt = saved.processedAt)).isEqualTo(saved)
        assertThrows<CompanyMembershipChangeCommandKeyConflictException> {
            commands.insert(
                saved.copy(
                    operation = CompanyMembershipChangeOperation.REJECT,
                    resultStatus = CompanyMembershipChangeRequestStatus.REJECTED,
                    appliedMembershipVersion = null,
                ),
            )
        }
        assertThat(commands.find(row.companyId, row.issuerAccountId, key)).isNull()
    }

    @Test
    fun `snapshot write failure rolls back request row and previously inserted snapshot rows`() {
        val command = fixture()
        jdbc.execute(
            "ALTER TABLE company_membership_change_request_permissions ADD CONSTRAINT test_reject_issuer CHECK (snapshot_kind <> 'ISSUER')",
        )
        try {
            assertThrows<MateException> { requests.insert(command) }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM company_membership_change_requests", Long::class.java)).isZero()
            assertThat(jdbc.queryForObject("SELECT count(*) FROM company_membership_change_request_permissions", Long::class.java)).isZero()
        } finally {
            jdbc.execute("ALTER TABLE company_membership_change_request_permissions DROP CONSTRAINT test_reject_issuer")
        }
    }

    @Test
    fun `source purge removes only its request children while ordinary membership end keeps history`() {
        val source = requests.insert(fixture())
        val other = requests.insert(fixture(1))
        commands.insert(
            CompanyMembershipChangeCommandRecord(
                source.companyId,
                source.issuerAccountId,
                CompanyMembershipChangeOperation.CREATE,
                UUID.randomUUID(),
                "b".repeat(64),
                source.id,
                CompanyMembershipChangeRequestStatus.PENDING,
                1,
                null,
                NOW,
            ),
        )
        jdbc.update(
            "UPDATE company_memberships SET status = 'REMOVED', ended_at = ?, ended_by_account_id = ? WHERE id = ?",
            NOW,
            source.issuerAccountId,
            source.targetMembershipId,
        )
        assertThat(requests.findById(source.id)).isNotNull()
        purger.purge(source.companyId)
        assertThat(requests.findById(source.id)).isNull()
        assertThat(requests.findById(other.id)).isNotNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_membership_change_request_commands", Long::class.java)).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_membership_change_request_permissions WHERE request_id = ?",
                Long::class.java,
                source.id,
            ),
        ).isZero()
    }

    @Test
    fun `notification check accepts new request type and rejects unknown values`() {
        val command = fixture()
        jdbc.update(
            "INSERT INTO account_notifications (account_id, type, resource_id, title_snapshot, body_snapshot, action_path_snapshot, deduplication_key, created_at) VALUES (?, 'COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED', 1, '변경 요청', '확인', '/my/team/change-requests/1', 'change:1', ?)",
            command.targetAccountId,
            NOW,
        )
        assertThrows<DataIntegrityViolationException> { jdbc.update("UPDATE account_notifications SET type = 'UNKNOWN'") }
    }

    @Test
    fun `historical permission codes can be restored without current catalog approval`() {
        val row = requests.insert(fixture())
        jdbc.execute("ALTER TABLE company_membership_change_request_permissions DROP CONSTRAINT chk_cmcr_permission_code")
        try {
            jdbc.update(
                "INSERT INTO company_membership_change_request_permissions VALUES (?, 'POSITION', 'ISSUER', 'RETIRED_PERMISSION')",
                row.id,
            )
            val restored = requireNotNull(requests.findById(row.id))
            assertThat(restored.proposal.issuerPermissions.toCodes()).contains("RETIRED_PERMISSION")
            assertThrows<MateException> { restored.proposal.validateForCreation() }
        } finally {
            jdbc.update("DELETE FROM company_membership_change_request_permissions WHERE permission_code = 'RETIRED_PERMISSION'")
            val codes =
                kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission.entries
                    .joinToString(",") { "'${it.name}'" }
            jdbc.execute(
                "ALTER TABLE company_membership_change_request_permissions ADD CONSTRAINT chk_cmcr_permission_code CHECK (permission_code IN ($codes))",
            )
        }
    }

    @Test
    fun `locking read returns complete permission snapshot in the request transaction`() {
        val row = requests.insert(fixture())
        TransactionTemplate(transactionManager).executeWithoutResult {
            jdbc.queryForObject("SELECT id FROM companies WHERE id = ? FOR UPDATE", Long::class.java, row.companyId)
            assertThat(requests.findByIdForUpdate(row.id)?.proposal).isEqualTo(row.proposal)
            assertThat(requests.findByIdForUpdate(Long.MAX_VALUE)).isNull()
        }
    }

    private fun fixture(
        index: Int = 0,
        kind: CompanyMembershipChangeKind = CompanyMembershipChangeKind.POSITION,
    ): CompanyMembershipChangeRequestInsertCommand {
        val company =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies (type, company_name, business_number, representative_name, verification_status) VALUES ('CONSTRUCTION', '변경 회사', ?, '대표자', 'LEGACY') RETURNING id",
                    Long::class.java,
                    (
                        4100000000L +
                            index
                    ).toString(),
                ),
            )
        val issuer = account("issuer$index@example.com")
        val target = account("target$index@example.com")
        val issuerMembership = jdbc.insertCompanyMembershipFixture(issuer, company, "ADMIN", "ACTIVE", NOW.minusDays(60))
        val targetMembership = jdbc.insertCompanyMembershipFixture(target, company, "AGENT", "ACTIVE", NOW.minusDays(60))
        val position =
            requireNotNull(
                jdbc.queryForObject("SELECT position_id FROM company_memberships WHERE id = ?", Long::class.java, targetMembership),
            )
        val snapshot = CompanyMembershipChangePositionSnapshot(position, 1, CompanyPositionType.CUSTOM, "테스트 직급")
        val agent =
            CompanyMembershipChangePermissionSnapshot.capture(
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT),
            )
        val admin =
            CompanyMembershipChangePermissionSnapshot.capture(
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
            )
        return CompanyMembershipChangeRequestInsertCommand(
            company,
            targetMembership,
            target,
            issuerMembership,
            issuer,
            1,
            CompanyMembershipChangeProposal(
                kind,
                snapshot,
                agent,
                if (kind == CompanyMembershipChangeKind.REMOVE) null else snapshot,
                if (kind == CompanyMembershipChangeKind.REMOVE) null else agent,
                admin,
            ),
            NOW.minusDays(40),
        )
    }

    private fun account(email: String): Long =
        requireNotNull(
            jdbc.queryForObject("INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id", Long::class.java, email),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-09-08T00:00:00Z")
    }
}
