package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeCreateOutcome
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestsUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, CompanyMembershipChangeContractIntegrationTest.TimeConfiguration::class)
class CompanyMembershipChangeContractIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var clock: ContractClock

    @Autowired private lateinit var create: CreateCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var decide: DecideCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var cancel: CancelCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var details: GetCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var pages: GetCompanyMembershipChangeRequestsUseCase

    @Autowired private lateinit var direct: CompanyMembershipCommandUseCase
    private lateinit var fixture: MembershipChangeContractFixture

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE TABLE accounts,companies RESTART IDENTITY CASCADE")
        fixture = MembershipChangeContractFixture(jdbc)
        clock.current = fixture.now.toInstant()
    }

    @Test
    fun accept_afterFortyDaysAndIssuerPermissionRevocation_appliesOriginalCompanyDecision() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val proposed = fixture.position(company)
        val request = create.create(fixture.proposal(actor, target, position = proposed)).request!!
        val before = fixture.snapshot(target)
        direct.selfDemote(CompanyMembershipSelfDemotionCommand(actor.account, actor.membership, 1, fixture.viewer.map { it.name }))
        clock.current = clock.current.plusSeconds(40L * 24 * 60 * 60)
        assertThat(
            details.get(GetCompanyMembershipChangeRequestQuery(target.account, request.changeRequestId)).status,
        ).isEqualTo(CompanyMembershipChangeRequestStatus.PENDING)
        assertThat(fixture.snapshot(target)).isEqualTo(before)
        val result = decide.decide(decision(target.account, request.changeRequestId))
        assertThat(result.status).isEqualTo(CompanyMembershipChangeRequestStatus.APPLIED)
        assertThat(result.createdAt.toInstant()).isEqualTo(fixture.now.toInstant())
        assertThat(result.processedAt!!.toInstant()).isEqualTo(clock.current)
        assertThat(fixture.snapshot(target)["position_id"]).isEqualTo(proposed)
        assertThat(fixture.snapshot(target)["version"]).isEqualTo(2L)
        assertThat(fixture.count("account_notifications")).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(strings = ["PROPOSED_VERSION", "BEFORE_VERSION", "REJOIN"])
    fun decide_changedPremiseInvalidatesOldRequest_neverMutatesCurrentMembership(change: String) {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val proposed = fixture.position(company)
        val request = create.create(fixture.proposal(actor, target, position = proposed)).request!!
        var rejoined: Long? = null
        when (change) {
            "PROPOSED_VERSION" -> jdbc.update("UPDATE company_positions SET version=version+1 WHERE id=?", proposed)
            "BEFORE_VERSION" -> jdbc.update("UPDATE company_positions SET version=version+1 WHERE id=?", target.position)
            else -> {
                jdbc.update(
                    "UPDATE company_memberships SET status='LEFT',version=version+1,ended_at=CURRENT_TIMESTAMP,ended_by_account_id=? WHERE id=?",
                    target.account,
                    target.membership,
                )
                rejoined = jdbc.insertCompanyMembershipFixture(target.account, company, "VIEWER", "ACTIVE", fixture.now)
            }
        }
        val before = fixture.snapshot(target)
        assertThat(
            assertThrows<MateException> {
                decide.decide(decision(target.account, request.changeRequestId))
            }.errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        val stored = details.get(GetCompanyMembershipChangeRequestQuery(target.account, request.changeRequestId))
        assertThat(stored.status).isEqualTo(CompanyMembershipChangeRequestStatus.INVALIDATED)
        assertThat(stored.invalidationReason!!.name).isEqualTo(
            when (change) {
                "PROPOSED_VERSION" -> "PROPOSED_POSITION_CHANGED"
                "BEFORE_VERSION" -> "TARGET_CHANGED"
                else -> "TARGET_ENDED"
            },
        )
        assertThat(fixture.snapshot(target)).isEqualTo(before)
        if (rejoined !=
            null
        ) {
            assertThat(
                jdbc.queryForMap("SELECT version,status,position_id FROM company_memberships WHERE id=?", rejoined),
            ).containsEntry("version", 1L).containsEntry("status", "ACTIVE").containsEntry("position_id", target.position)
        }
    }

    @Test
    fun noChange_doesNotReserveKeyOrWriteMembership_thenSameKeyCreatesRealProposal() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val command = fixture.proposal(actor, target, position = target.position)
        val before = fixture.snapshot(target)
        val permissions =
            jdbc.queryForList(
                "SELECT * FROM company_membership_permissions WHERE membership_id=? ORDER BY permission_code",
                target.membership,
            )
        // 같은 값을 다시 쓰는 UPDATE까지 검출한다. SELECT FOR UPDATE 잠금 자체는 허용한다.
        jdbc.execute(
            "CREATE FUNCTION test_reject_noop_write() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''no-op attempted membership write''; END'",
        )
        val tables = listOf("company_memberships", "company_membership_permissions")
        try {
            tables.forEach {
                jdbc.execute(
                    "CREATE TRIGGER test_reject_noop_write BEFORE INSERT OR UPDATE OR DELETE ON $it FOR EACH STATEMENT EXECUTE FUNCTION test_reject_noop_write()",
                )
            }
            assertThat(create.create(command).outcome).isEqualTo(CompanyMembershipChangeCreateOutcome.NO_CHANGE)
        } finally {
            tables.forEach { jdbc.execute("DROP TRIGGER IF EXISTS test_reject_noop_write ON $it") }
            jdbc.execute("DROP FUNCTION test_reject_noop_write()")
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_trigger WHERE tgname='test_reject_noop_write'", Long::class.java)).isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_proc WHERE proname='test_reject_noop_write'", Long::class.java)).isZero()
        assertThat(fixture.snapshot(target)).isEqualTo(before)
        assertThat(
            jdbc.queryForList(
                "SELECT * FROM company_membership_permissions WHERE membership_id=? ORDER BY permission_code",
                target.membership,
            ),
        ).isEqualTo(permissions)
        listOf(
            "company_membership_change_requests",
            "company_membership_change_request_permissions",
            "company_membership_change_request_commands",
            "account_notifications",
        ).forEach {
            assertThat(fixture.count(it)).isZero()
        }
        assertThat(
            create.create(command.copy(positionId = fixture.position(company))).outcome,
        ).isEqualTo(CompanyMembershipChangeCreateOutcome.CREATED)
    }

    @Test
    fun replay_reorderedPermissionCodesReturnsSameResource_butFreshStaleKeyFails() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val command = fixture.proposal(actor, target, permissions = fixture.agent)
        val id = create.create(command).request!!.changeRequestId
        assertThat(
            create.create(command.copy(permissionCodes = command.permissionCodes!!.reversed())).request!!.changeRequestId,
        ).isEqualTo(id)
        decide.decide(decision(target.account, id))
        assertThat(create.create(command).request!!.changeRequestId).isEqualTo(id)
        assertThat(
            assertThrows<MateException> {
                create.create(command.copy(requestKey = UUID.randomUUID()))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.STALE_MEMBERSHIP_VERSION)
        assertThat(fixture.count("company_membership_change_requests")).isEqualTo(1)
        assertThat(fixture.count("account_notifications")).isEqualTo(1)
    }

    @Test
    fun page_sameTimestampMixedStates_filtersBeforeStablePaginationAndCount() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val targets = List(3) { fixture.member(company) }
        val requests = targets.map { create.create(fixture.proposal(actor, it, position = fixture.position(company))).request!! }
        decide.decide(decision(targets[1].account, requests[1].changeRequestId, CompanyMembershipChangeRequestDecision.REJECT))
        jdbc.update("UPDATE company_memberships SET version=version+1 WHERE id=?", targets[2].membership)
        val expected = requests.map { it.changeRequestId }.reversed()
        (0..3).forEach { page ->
            val result = pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(actor.account, company, page = page, size = 1))
            assertThat(result.totalElements).isEqualTo(3)
            assertThat(result.totalPages).isEqualTo(3)
            assertThat(result.content.map { it.changeRequestId }).containsExactlyElementsOf(expected.drop(page).take(1))
        }
        listOf(
            CompanyMembershipChangeRequestStatus.PENDING,
            CompanyMembershipChangeRequestStatus.REJECTED,
            CompanyMembershipChangeRequestStatus.INVALIDATED,
        ).forEachIndexed {
            index,
            state,
            ->
            val page = pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(actor.account, company, status = state, size = 1))
            assertThat(page.totalElements).isEqualTo(1)
            assertThat(page.content.single().changeRequestId).isEqualTo(requests[index].changeRequestId)
            assertThat(
                details.get(GetCompanyMembershipChangeRequestQuery(actor.account, requests[index].changeRequestId)).status,
            ).isEqualTo(state)
        }
        assertThat(
            pages
                .findCompanyPage(
                    CompanyMembershipChangeRequestsQuery(actor.account, company, membershipId = targets[1].membership),
                ).content
                .single()
                .changeRequestId,
        ).isEqualTo(requests[1].changeRequestId)
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM company_membership_change_requests WHERE id=?",
                String::class.java,
                requests[2].changeRequestId,
            ),
        ).isEqualTo("PENDING")
    }

    @Test
    fun visibility_permissionSubsetAppliesOnlyToPermissionChanges_andActionLeafIsRequired() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val managerPermissions =
            fixture.agent + setOf(CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT, CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE)
        val manager = fixture.member(company, managerPermissions)
        val withoutAction = fixture.member(company, fixture.agent)
        val positionTarget = fixture.member(company, fixture.agent + CompanyPermission.COMPANY_MEMBER_REMOVE)
        val permissionTarget = fixture.member(company, fixture.agent)
        val positionRequest = create.create(fixture.proposal(manager, positionTarget, position = fixture.position(company))).request!!
        val permissionRequest = create.create(fixture.proposal(actor, permissionTarget, permissions = fixture.admin)).request!!
        val visible = pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(manager.account, company))
        assertThat(visible.totalElements).isEqualTo(1)
        assertThat(visible.content.single().changeRequestId).isEqualTo(positionRequest.changeRequestId)
        assertThat(
            details.get(GetCompanyMembershipChangeRequestQuery(manager.account, positionRequest.changeRequestId)).capabilities.canCancel,
        ).isTrue()
        assertThat(
            assertThrows<MateException> {
                details.get(GetCompanyMembershipChangeRequestQuery(manager.account, permissionRequest.changeRequestId))
            }.errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
        assertThat(
            assertThrows<MateException> {
                cancel.cancel(
                    CancelCompanyMembershipChangeRequestCommand(manager.account, permissionRequest.changeRequestId, 1, UUID.randomUUID()),
                )
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(pages.findCompanyPage(CompanyMembershipChangeRequestsQuery(withoutAction.account, company)).totalElements).isZero()
        assertThat(
            assertThrows<MateException> {
                details.get(GetCompanyMembershipChangeRequestQuery(withoutAction.account, positionRequest.changeRequestId))
            }.errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
    }

    private fun decision(
        account: Long,
        request: Long,
        decision: CompanyMembershipChangeRequestDecision = CompanyMembershipChangeRequestDecision.ACCEPT,
    ) = DecideCompanyMembershipChangeRequestCommand(account, request, 1, UUID.randomUUID(), decision)

    class ContractClock : Clock() {
        var current: Instant = Instant.parse("2026-09-08T00:00:00Z")

        override fun instant(): Instant = current

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = Clock.fixed(current, zone)
    }

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean
        @Primary
        fun contractClock(): ContractClock = ContractClock()
    }
}
