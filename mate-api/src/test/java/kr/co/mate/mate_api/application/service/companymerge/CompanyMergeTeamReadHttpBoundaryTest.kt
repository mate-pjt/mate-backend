package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeContactUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.RejectCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.SubmitCompanyMergeContactCommand
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CompanyMergeTeamReadHttpBoundaryTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var contacts: CompanyMergeContactUseCase

    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var issuer: AccessTokenIssuerPort

    @Autowired private lateinit var sessions: AccountLoginSessionPort

    @Autowired private lateinit var clock: Clock

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var requests: CreateCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var positions: CreateCompanyPositionUseCase
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @ParameterizedTest
    @ValueSource(strings = ["REVIEW_PENDING", "REJECTED", "APPEAL_SUBMITTED"])
    fun read_activeMergeStates_httpAllowsSourceReadAndKeepsTargetNormal(mergeStatus: String) {
        val f = fixtures.create(cross = true)
        moveToStatus(f, mergeStatus)
        val actor = f.sources.first()
        val bearer = "Bearer " + token(actor.accountId)
        mvc
            .perform(get("/api/v1/companies/{id}/memberships/me", f.source).header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.permissionCodes", org.hamcrest.Matchers.hasItem("COMPANY_MEMBER_LIST_VIEW")))
        mvc
            .perform(get("/api/v1/companies/{id}/members", f.source).header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content.length()").value(2))
            .andExpect(jsonPath("$.data.capabilities.canInvite").value(false))
            .andExpect(jsonPath("$.data.capabilities.canReviewRequests").value(false))
            .andExpect(jsonPath("$.data.capabilities.canManagePositions").value(false))
        for (member in f.sources) {
            val result =
                mvc
                    .perform(
                        get("/api/v1/companies/{id}/members/{memberId}", f.source, member.id)
                            .header(HttpHeaders.AUTHORIZATION, bearer),
                    ).andExpect(status().isOk)
            for (capability in listOf(
                "canChangePermissions",
                "canChangePosition",
                "canRemove",
                "canSelfDemote",
                "canLeave",
                "canRequestPermissionChange",
                "canRequestPositionChange",
                "canRequestRemoval",
                "canAppointSelfRepresentative",
            )) {
                result.andExpect(jsonPath("$.data.capabilities.$capability").value(false))
            }
        }
        mvc
            .perform(get("/api/v1/companies/{id}/members", f.target).header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isForbidden)
        mvc
            .perform(
                get("/api/v1/companies/{id}/members/{memberId}", f.source, f.reviewer.id)
                    .header(HttpHeaders.AUTHORIZATION, bearer),
            ).andExpect(status().isNotFound)
        mvc
            .perform(
                get("/api/v1/companies/{id}/members", f.target)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(f.reviewer.accountId)),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.capabilities.canInvite").value(true))
    }

    @ParameterizedTest
    @ValueSource(strings = ["REVIEW_PENDING", "REJECTED", "APPEAL_SUBMITTED"])
    fun mutate_activeMergeStates_selfDemotionPositionsAndRequestsRemainLocked(mergeStatus: String) {
        val f = fixtures.create(cross = true)
        moveToStatus(f, mergeStatus)
        val actor = f.sources.first()
        val target = f.sources.last()
        val viewer = CompanyPermissionPresetRegistry.viewerPermissions.map { it.name }
        val before = snapshot()
        val attempts: List<() -> Any> =
            listOf(
                { mutations.selfDemote(CompanyMembershipSelfDemotionCommand(actor.accountId, actor.id, actor.version, viewer)) },
                { positions.create(CreateCompanyPositionCommand(actor.accountId, f.source, "잠긴 새 직급")) },
            ) +
                listOf(CompanyMembershipChangeKind.PERMISSIONS, CompanyMembershipChangeKind.POSITION, CompanyMembershipChangeKind.REMOVE)
                    .map { kind ->
                        {
                            requests.create(
                                CreateCompanyMembershipChangeRequestCommand(
                                    actor.accountId,
                                    target.id,
                                    target.version,
                                    UUID.randomUUID(),
                                    kind,
                                    positionId = target.positionId.takeIf { kind == CompanyMembershipChangeKind.POSITION },
                                    permissionCodes = viewer.takeIf { kind == CompanyMembershipChangeKind.PERMISSIONS },
                                ),
                            )
                        }
                    }
        for (attempt in attempts) {
            assertThat(assertThrows<MateException> { attempt() }.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
            assertThat(snapshot()).isEqualTo(before)
        }
    }

    /** 실제 상태 전이로 반려·이의제기의 필수 기록까지 갖춘 합치기 검토를 준비한다. */
    private fun moveToStatus(
        f: AdminRetentionFixture,
        mergeStatus: String,
    ) {
        if (mergeStatus == "REVIEW_PENDING") return
        review.reject(RejectCompanyMergeCommand(f.reviewer.accountId, f.target, f.caseId, fixtures.revision(f), "다른 회사 확인 필요"))
        if (mergeStatus == "APPEAL_SUBMITTED") {
            contacts.appeal(
                SubmitCompanyMergeContactCommand(
                    f.sources.first().accountId,
                    f.source,
                    f.caseId,
                    fixtures.revision(f),
                    UUID.randomUUID(),
                    "같은 회사임을 다시 검토해주세요",
                ),
            )
        }
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId))
            .isEqualTo(mergeStatus)
    }

    private fun snapshot() =
        fixtures.snapshot() +
            listOf(
                "company_membership_change_requests",
                "company_membership_change_request_permissions",
                "company_membership_change_request_commands",
            ).associateWith { table -> jdbc.queryForList("SELECT row_to_json(t)::text FROM $table t ORDER BY 1", String::class.java) }

    private fun token(accountId: Long): String {
        val now = OffsetDateTime.now(clock)
        val id = UUID.randomUUID()
        sessions.insert(
            AccountLoginSessionInsertCommand(
                id,
                accountId,
                AuthClientType.WEB,
                "synthetic-session-digest-$id",
                now.plusHours(1),
                now,
                null,
                null,
                null,
                now,
            ),
        )
        return issuer.issue(AccessTokenIssueCommand(accountId, id, now)).value
    }
}
