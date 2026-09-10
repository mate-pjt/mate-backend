package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture.Member
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CompanyTeamEditCapabilityHttpIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var issuer: AccessTokenIssuerPort

    @Autowired private lateinit var sessions: AccountLoginSessionPort

    @Autowired private lateinit var clock: Clock
    private lateinit var fixture: MembershipChangeContractFixture
    private var company = 0L

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixture = MembershipChangeContractFixture(jdbc)
        company = fixture.company()
    }

    @Test
    fun changePermissions_lowerTargetWithOutsideLeaf_opensEditorAndPersistsFinalSubset() {
        fixture.member(company)
        val actor = fixture.member(company, fixture.agent + CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE)
        val target = fixture.member(company, fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE)
        val bearer = bearer(actor)
        capability(actor, target, bearer, "canChangePermissions", true)
        mvc
            .perform(
                patch("/api/v1/company-memberships/{id}/permissions", target.membership)
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body(fixture.viewer)),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))
        assertState(target, fixture.viewer, 2)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun changePermissions_retainedOrAddedOutsideLeaf_rejectsWithoutDatabaseChange(retain: Boolean) {
        fixture.member(company)
        val actor = fixture.member(company, fixture.agent + CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE)
        val target = fixture.member(company, fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE)
        val bearer = bearer(actor)
        capability(actor, target, bearer, "canChangePermissions", true)
        val before = snapshot(target)
        val outside = if (retain) CompanyPermission.COMPANY_MEMBER_INVITE else CompanyPermission.COMPANY_POSITION_MANAGE
        mvc
            .perform(
                patch("/api/v1/company-memberships/{id}/permissions", target.membership)
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body(fixture.viewer + outside)),
            ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("CM005"))
        assertThat(snapshot(target)).isEqualTo(before)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun selfDemote_agentOrExtraViewer_opensEditorAndPersistsReduction(agent: Boolean) {
        fixture.member(company)
        val current = if (agent) fixture.agent else fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE
        val actor = fixture.member(company, current)
        val bearer = bearer(actor)
        capability(actor, actor, bearer, "canSelfDemote", true)
        selfDemote(actor, bearer, fixture.viewer).andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(2))
        assertState(actor, fixture.viewer, 2)
        capability(actor, actor, bearer, "canSelfDemote", false)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun selfDemote_newLeafOrMissingViewerMinimum_rejectsWithoutDatabaseChange(addLeaf: Boolean) {
        fixture.member(company)
        val actor = fixture.member(company, fixture.agent)
        val bearer = bearer(actor)
        capability(actor, actor, bearer, "canSelfDemote", true)
        val before = snapshot(actor)
        val requested =
            if (addLeaf) {
                fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE
            } else {
                fixture.viewer - CompanyPermission.COMPANY_INFORMATION_VIEW
            }
        selfDemote(actor, bearer, requested)
            .andExpect(status().`is`(if (addLeaf) 403 else 400))
            .andExpect(jsonPath("$.code").value(if (addLeaf) "CM005" else "C001"))
        assertThat(snapshot(actor)).isEqualTo(before)
    }

    @Test
    fun selfDemote_minimumViewer_hasNoEditorAndIdenticalRequestIsNoOp() {
        fixture.member(company)
        val actor = fixture.member(company, fixture.viewer)
        val bearer = bearer(actor)
        capability(actor, actor, bearer, "canSelfDemote", false)
        val before = snapshot(actor)
        selfDemote(actor, bearer, fixture.viewer).andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(1))
        assertThat(snapshot(actor)).isEqualTo(before)
    }

    @Test
    fun selfDemote_lastOrdinaryAdmin_hasNoEditorAndCannotLoseAdmin() {
        val actor = fixture.member(company)
        val bearer = bearer(actor)
        capability(actor, actor, bearer, "canSelfDemote", false)
        val before = snapshot(actor)
        selfDemote(actor, bearer, fixture.viewer).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM006"))
        assertThat(snapshot(actor)).isEqualTo(before)
    }

    @Test
    fun selfDemote_soleRepresentative_canReleasePositionWhileRetainingAdmin() {
        val actor = representative()
        val bearer = bearer(actor)
        capability(actor, actor, bearer, "canSelfDemote", true)
        selfDemote(actor, bearer, fixture.admin, actor.position)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))
        assertState(actor, fixture.admin, 2)
        capability(actor, actor, bearer, "canSelfDemote", false)
    }

    @Test
    fun selfDemote_soleRepresentative_cannotReleaseLastAdminWithPosition() {
        val actor = representative()
        val bearer = bearer(actor)
        capability(actor, actor, bearer, "canSelfDemote", true)
        val before = snapshot(actor)
        selfDemote(actor, bearer, fixture.viewer, actor.position)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CM006"))
        assertThat(snapshot(actor)).isEqualTo(before)
    }

    private fun representative(): Member {
        val actor = fixture.member(company)
        val representativePosition = fixture.position(company, representative = true)
        jdbc.update("UPDATE company_memberships SET position_id=? WHERE id=?", representativePosition, actor.membership)
        return actor
    }

    private fun capability(
        actor: Member,
        target: Member,
        bearer: String,
        name: String,
        expected: Boolean,
    ) {
        mvc
            .perform(
                get("/api/v1/companies/{company}/members/{id}", company, target.membership)
                    .header(HttpHeaders.AUTHORIZATION, bearer),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.capabilities.$name").value(expected))
        val page =
            mvc
                .perform(
                    get("/api/v1/companies/{company}/members", actor.company)
                        .header(HttpHeaders.AUTHORIZATION, bearer),
                ).andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val matchingRows =
            JsonMapper
                .builder()
                .build()
                .readTree(page)["data"]["content"]
                .filter { it["membershipId"].asLong() == target.membership }
        assertThat(matchingRows).hasSize(1)
        val actual = matchingRows.single()["capabilities"][name]
        assertThat(actual.isBoolean).isTrue()
        assertThat(actual.asBoolean()).isEqualTo(expected)
    }

    private fun selfDemote(
        actor: Member,
        bearer: String,
        permissions: Set<CompanyPermission>,
        position: Long? = null,
    ) = mvc.perform(
        post("/api/v1/company-memberships/{id}/self-demotion", actor.membership)
            .header(HttpHeaders.AUTHORIZATION, bearer)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(permissions, position)),
    )

    private fun body(
        permissions: Set<CompanyPermission>,
        position: Long? = null,
    ): String {
        val codes = permissions.joinToString(",") { "\"${it.name}\"" }
        val positionField = position?.let { ",\"positionId\":$it" }.orEmpty()
        return "{\"expectedVersion\":1,\"permissionCodes\":[$codes]$positionField}"
    }

    private fun assertState(
        member: Member,
        permissions: Set<CompanyPermission>,
        version: Long,
    ) {
        assertThat(storedPermissions(member)).containsExactlyInAnyOrderElementsOf(permissions.map { it.name })
        assertThat(fixture.snapshot(member)).containsEntry("version", version).containsEntry("position_id", member.position)
    }

    private fun storedPermissions(member: Member) =
        jdbc.queryForList(
            "SELECT permission_code FROM company_membership_permissions WHERE membership_id=? ORDER BY permission_code",
            String::class.java,
            member.membership,
        )

    private fun snapshot(member: Member) = fixture.snapshot(member) + ("permissions" to storedPermissions(member))

    private fun bearer(member: Member): String {
        val now = OffsetDateTime.now(clock)
        val id = UUID.randomUUID()
        sessions.insert(
            AccountLoginSessionInsertCommand(
                id,
                member.account,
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
        return "Bearer " + issuer.issue(AccessTokenIssueCommand(member.account, id, now)).value
    }
}
