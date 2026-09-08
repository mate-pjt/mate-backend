package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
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
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipChangeDecisionIntegrationTest {
    @Autowired private lateinit var create: CreateCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var decide: DecideCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE TABLE accounts, companies RESTART IDENTITY CASCADE")
    }

    @Test
    fun `remove acceptance records target executor once and old key replay never applies to rejoined membership`() {
        val f = fixture()
        val request = request(f, CompanyMembershipChangeKind.REMOVE)
        val command = decision(f.target, request)
        val result = decide.decide(command)
        assertThat(result.status).isEqualTo(CompanyMembershipChangeRequestStatus.APPLIED)
        assertThat(result.appliedMembershipVersion).isEqualTo(2)
        val ended = requireNotNull(memberships.findById(f.targetMembership))
        assertThat(ended.status.name).isEqualTo("REMOVED")
        assertThat(ended.endedByAccountId).isEqualTo(f.target)
        assertThat(ended.version).isEqualTo(2)
        assertThat(ended.endedAt?.toInstant()).isEqualTo(result.processedAt?.toInstant())
        val newCompany = company(9)
        val rejoined = jdbc.insertCompanyMembershipFixture(f.target, newCompany, "VIEWER", "ACTIVE", NOW, permissions = viewer)
        assertThat(decide.decide(command).appliedMembershipVersion).isEqualTo(2)
        assertThat(memberships.findById(rejoined)?.version).isEqualTo(1)
        assertThat(memberships.findById(rejoined)?.permissions?.toSet()).isEqualTo(viewer)
        assertThat(count("account_notifications")).isEqualTo(1)
        assertThat(count("company_membership_change_request_commands")).isEqualTo(2)
    }

    @Test
    fun `position and permission acceptance applies full snapshot with one membership version increment`() {
        val f = fixture()
        val request = request(f, CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS, agent)
        val result = decide.decide(decision(f.target, request))
        val target = requireNotNull(memberships.findById(f.targetMembership))
        assertThat(target.positionId).isEqualTo(f.proposedPosition)
        assertThat(target.permissions.toSet()).isEqualTo(agent)
        assertThat(target.version).isEqualTo(2)
        assertThat(result.requestVersion).isEqualTo(2)
        assertThat(result.processedBy).isEqualTo(f.target)
        assertThat(count("account_notifications")).isEqualTo(1)
    }

    @Test
    fun `representative appointment survives issuer departure and does not require existing representative decision`() {
        val f = fixture(targetPermissions = viewer)
        val representative =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'REPRESENTATIVE','대표자') RETURNING id",
                    Long::class.java,
                    f.company,
                ),
            )
        val keeper = member(f.company, "keeper@example.com", admin)
        jdbc.update("UPDATE company_memberships SET position_id=? WHERE id=?", representative, keeper.second)
        val request =
            requireNotNull(
                create
                    .create(
                        CreateCompanyMembershipChangeRequestCommand(
                            f.actor,
                            f.targetMembership,
                            1,
                            UUID.randomUUID(),
                            CompanyMembershipChangeKind.POSITION,
                            representative,
                        ),
                    ).request,
            ).changeRequestId
        jdbc.update(
            "UPDATE company_memberships SET status='LEFT',version=version+1,ended_at=CURRENT_TIMESTAMP,ended_by_account_id=? WHERE id=?",
            f.actor,
            f.actorMembership,
        )
        val result = decide.decide(decision(f.target, request))
        assertThat(result.status).isEqualTo(CompanyMembershipChangeRequestStatus.APPLIED)
        assertThat(memberships.findById(f.targetMembership)?.positionType?.name).isEqualTo("REPRESENTATIVE")
        assertThat(memberships.findById(f.targetMembership)?.permissions?.toSet()).isEqualTo(admin)
        assertThat(memberships.countActiveRepresentatives(f.company)).isEqualTo(2)
    }

    @Test
    fun `only target decides and rejection needs no management leaf and changes no membership`() {
        val f = fixture(targetPermissions = viewer)
        val request = request(f, CompanyMembershipChangeKind.PERMISSIONS, admin)
        assertThat(
            assertThrows<MateException> {
                decide.decide(decision(f.actor, request))
            }.errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
        val reject = decision(f.target, request, CompanyMembershipChangeRequestDecision.REJECT)
        repeat(2) { assertThat(decide.decide(reject).status).isEqualTo(CompanyMembershipChangeRequestStatus.REJECTED) }
        assertThat(memberships.findById(f.targetMembership)?.version).isEqualTo(1)
        assertThat(memberships.findById(f.targetMembership)?.permissions?.toSet()).isEqualTo(viewer)
        assertThat(
            assertThrows<MateException> { decide.decide(reject.copy(decision = CompanyMembershipChangeRequestDecision.ACCEPT)) }.errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.REQUEST_KEY_CONFLICT)
    }

    @Test
    fun `changed target invalidates decision and receipt commits before repeatable conflict`() {
        val f = fixture()
        val request = request(f, CompanyMembershipChangeKind.POSITION)
        jdbc.update("UPDATE company_memberships SET version=version+1 WHERE id=?", f.targetMembership)
        val command = decision(f.target, request)
        repeat(2) {
            assertThat(
                assertThrows<MateException> {
                    decide.decide(command)
                }.errorCode,
            ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        }
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, request),
        ).isEqualTo("INVALIDATED")
        assertThat(count("company_membership_change_request_commands")).isEqualTo(2)
        assertThat(memberships.findById(f.targetMembership)?.positionId).isEqualTo(f.originalPosition)
        assertThat(memberships.findById(f.targetMembership)?.version).isEqualTo(2)
    }

    @Test
    fun `request or command write failure after mutation rolls back membership and pending request`() {
        listOf(
            "company_membership_change_requests" to "status <> 'APPLIED'",
            "company_membership_change_request_commands" to "operation <> 'ACCEPT'",
        ).forEachIndexed { index, (table, condition) ->
            val f = fixture(index)
            val request =
                request(
                    f,
                    if (index ==
                        0
                    ) {
                        CompanyMembershipChangeKind.REMOVE
                    } else {
                        CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
                    },
                    agent,
                )
            jdbc.execute("ALTER TABLE $table ADD CONSTRAINT test_fail_decision_write CHECK ($condition)")
            try {
                assertThrows<MateException> { decide.decide(decision(f.target, request)) }
                val target = requireNotNull(memberships.findById(f.targetMembership))
                assertThat(target.status.name).isEqualTo("ACTIVE")
                assertThat(target.version).isEqualTo(1)
                assertThat(target.positionId).isEqualTo(f.originalPosition)
                assertThat(target.permissions.toSet()).isEqualTo(admin)
                assertThat(
                    jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, request),
                ).isEqualTo("PENDING")
                assertThat(
                    jdbc.queryForObject(
                        "SELECT count(*) FROM company_membership_change_request_commands WHERE request_id=?",
                        Long::class.java,
                        request,
                    ),
                ).isEqualTo(1)
            } finally {
                jdbc.execute("ALTER TABLE $table DROP CONSTRAINT test_fail_decision_write")
            }
        }
    }

    @Test
    fun `last admin block keeps pending and does not consume key so same decision can succeed after new admin joins`() {
        val f = fixture()
        val request = request(f, CompanyMembershipChangeKind.PERMISSIONS, agent)
        jdbc.update(
            "UPDATE company_memberships SET status='LEFT',ended_at=CURRENT_TIMESTAMP,ended_by_account_id=? WHERE id=?",
            f.actor,
            f.actorMembership,
        )
        val command = decision(f.target, request)
        assertThat(
            assertThrows<MateException> { decide.decide(command) }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, request),
        ).isEqualTo("PENDING")
        assertThat(count("company_membership_change_request_commands")).isEqualTo(1)
        member(f.company, "keeper@example.com", admin)
        assertThat(decide.decide(command).status).isEqualTo(CompanyMembershipChangeRequestStatus.APPLIED)
        assertThat(memberships.countActiveAdmins(f.company)).isEqualTo(1)
    }

    @Test
    fun `source target lock blocks both accept and reject without consuming keys`() {
        val f = fixture()
        val request = request(f, CompanyMembershipChangeKind.POSITION)
        val case = lockInPlace(f)
        val reject = decision(f.target, request, CompanyMembershipChangeRequestDecision.REJECT)
        listOf(reject, decision(f.target, request)).forEach { command ->
            assertThat(
                assertThrows<MateException> { decide.decide(command) }.errorCode,
            ).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        }
        assertThat(count("company_membership_change_request_commands")).isEqualTo(1)
        jdbc.update("DELETE FROM company_merge_cases WHERE id=?", case)
        assertThat(decide.decide(reject).status).isEqualTo(CompanyMembershipChangeRequestStatus.REJECTED)
    }

    @Test
    fun `two admins accepting own reductions concurrently leave one applied admin and one pending request`() {
        val f = fixture()
        val forTarget = request(f, CompanyMembershipChangeKind.PERMISSIONS, agent)
        val forActor =
            requireNotNull(
                create
                    .create(
                        CreateCompanyMembershipChangeRequestCommand(
                            f.target,
                            f.actorMembership,
                            1,
                            UUID.randomUUID(),
                            CompanyMembershipChangeKind.PERMISSIONS,
                            permissionCodes = agent.map { it.name },
                        ),
                    ).request,
            ).changeRequestId
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(decision(f.target, forTarget), decision(f.actor, forActor)).map { command ->
                    executor.submit<Attempt> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        try {
                            Attempt(decide.decide(command).status, null)
                        } catch (error: MateException) {
                            Attempt(null, error.errorCode)
                        }
                    }
                }
            check(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            val attempts = futures.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(attempts.count { it.status == CompanyMembershipChangeRequestStatus.APPLIED }).isEqualTo(1)
            assertThat(attempts.count { it.error == CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED }).isEqualTo(1)
            assertThat(memberships.countActiveAdmins(f.company)).isEqualTo(1)
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM company_membership_change_requests WHERE status='PENDING'", Long::class.java),
            ).isEqualTo(1)
            assertThat(count("company_membership_change_request_commands")).isEqualTo(3)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun request(
        f: Fixture,
        kind: CompanyMembershipChangeKind,
        permissions: Set<CompanyPermission> = admin,
    ): Long {
        val position =
            f.proposedPosition.takeIf {
                kind == CompanyMembershipChangeKind.POSITION ||
                    kind == CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
            }
        val codes =
            permissions.map { it.name }.takeIf {
                kind == CompanyMembershipChangeKind.PERMISSIONS ||
                    kind == CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
            }
        return requireNotNull(
            create
                .create(
                    CreateCompanyMembershipChangeRequestCommand(f.actor, f.targetMembership, 1, UUID.randomUUID(), kind, position, codes),
                ).request,
        ).changeRequestId
    }

    private fun decision(
        account: Long,
        request: Long,
        decision: CompanyMembershipChangeRequestDecision = CompanyMembershipChangeRequestDecision.ACCEPT,
    ) = DecideCompanyMembershipChangeRequestCommand(account, request, 1, UUID.randomUUID(), decision)

    private fun fixture(
        index: Int = 0,
        targetPermissions: Set<CompanyPermission> = admin,
    ): Fixture {
        val company = company(index)
        val actor = member(company, "actor$index@example.com", admin)
        val target = member(company, "target$index@example.com", targetPermissions)
        val original =
            requireNotNull(jdbc.queryForObject("SELECT position_id FROM company_memberships WHERE id=?", Long::class.java, target.second))
        val next =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','승낙 직급') RETURNING id",
                    Long::class.java,
                    company,
                ),
            )
        return Fixture(company, actor.first, actor.second, target.first, target.second, original, next)
    }

    private fun company(index: Int): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','결정 회사',?,'대표자','LEGACY') RETURNING id",
                Long::class.java,
                (
                    6100000000L +
                        index
                ).toString(),
            ),
        )

    private fun member(
        company: Long,
        email: String,
        permissions: Set<CompanyPermission>,
    ): Pair<Long, Long> {
        val account =
            requireNotNull(
                jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email),
            )
        return account to jdbc.insertCompanyMembershipFixture(account, company, "ADMIN", "ACTIVE", NOW, permissions = permissions)
    }

    private fun count(table: String): Long = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table", Long::class.java))

    private fun lockInPlace(f: Fixture): Long {
        val number = jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, f.company)
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            number,
            f.company,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,initiator_membership_id,review_requested_by_account_id,review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at) VALUES (?,'IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',?,?,?,?,?,?,CURRENT_TIMESTAMP,'NOT_APPLICABLE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP) RETURNING id",
                Long::class.java,
                number,
                f.company,
                f.company,
                f.actor,
                f.actorMembership,
                f.actor,
                f.actorMembership,
            ),
        )
    }

    private data class Fixture(
        val company: Long,
        val actor: Long,
        val actorMembership: Long,
        val target: Long,
        val targetMembership: Long,
        val originalPosition: Long,
        val proposedPosition: Long,
    )

    private data class Attempt(
        val status: CompanyMembershipChangeRequestStatus?,
        val error: ErrorCode?,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-01-01T00:00Z")
        val admin = CompanyPermissionPresetRegistry.adminPermissions
        val viewer = CompanyPermissionPresetRegistry.viewerPermissions
        val agent = CompanyPermissionPresetRegistry.agentPermissions
    }
}
