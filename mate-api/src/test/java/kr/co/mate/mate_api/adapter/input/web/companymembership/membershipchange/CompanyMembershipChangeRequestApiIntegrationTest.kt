package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange

import com.jayway.jsonpath.JsonPath
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CompanyMembershipChangeRequestApiIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var issuer: AccessTokenIssuerPort

    @Autowired private lateinit var sessions: AccountLoginSessionPort

    @Autowired private lateinit var clock: Clock
    private lateinit var fixture: MembershipChangeContractFixture
    private val tokens = mutableMapOf<Long, String>()

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE TABLE accounts,companies RESTART IDENTITY CASCADE")
        fixture = MembershipChangeContractFixture(jdbc)
        tokens.clear()
    }

    @Test
    fun representativeAppointment_authenticatedAdminToTargetOnly_appliesAfterNotificationReadAndConsent() {
        val company = fixture.company()
        val representative = fixture.member(company)
        val actor = fixture.member(company)
        val target = fixture.member(company, fixture.viewer)
        val stranger = fixture.member(fixture.company())
        // 받은 알림을 바로 읽는 흐름이다. 대상 계정이 야간 수신에 동의해야 실행 시각(21:00~09:00 KST)과 무관하게 알림이 보류되지 않는다.
        jdbc.update("INSERT INTO account_notification_settings(account_id, night_alerts_enabled) VALUES (?, true)", target.account)
        val title = fixture.position(company, true)
        jdbc.update("UPDATE company_memberships SET position_id=? WHERE id=?", title, representative.membership)
        val targetBefore = fixture.snapshot(target)
        val request = create(actor, target, "POSITION", "\"positionId\":$title")
        val notification = jdbc.queryForMap("SELECT id,account_id,type,resource_id,action_path_snapshot FROM account_notifications")
        assertThat(
            notification,
        ).containsEntry(
            "account_id",
            target.account,
        ).containsEntry(
            "resource_id",
            request,
        ).containsEntry(
            "type",
            "COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED",
        ).containsEntry("action_path_snapshot", "/my/team/change-requests/$request")
        send(patch("/api/v1/me/notifications/${notification["id"]}/read"), target).andExpect(status().isOk)
        assertThat(fixture.snapshot(target)).isEqualTo(targetBefore)
        send(
            get("/api/v1/company-membership-change-requests/$request"),
            target,
        ).andExpect(
            status().isOk,
        ).andExpect(jsonPath("$.data.status").value("PENDING"))
            .andExpect(jsonPath("$.data.issuerPermissions").doesNotExist())
        listOf(representative, actor, stranger).forEach {
            send(
                post("/api/v1/company-membership-change-requests/$request/decisions"),
                it,
                decision(),
            ).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("CMC001"))
        }
        send(
            get("/api/v1/company-membership-change-requests/$request"),
            stranger,
        ).andExpect(status().isNotFound).andExpect(jsonPath("$.data").doesNotExist())
        send(
            post("/api/v1/company-membership-change-requests/$request/decisions"),
            target,
            decision(),
        ).andExpect(
            status().isOk,
        ).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.status").value("APPLIED"))
        assertThat(fixture.snapshot(target)).containsEntry("position_id", title).containsEntry("version", 2L)
        assertThat(
            jdbc.queryForList(
                "SELECT permission_code FROM company_membership_permissions WHERE membership_id=?",
                String::class.java,
                target.membership,
            ),
        ).containsExactlyInAnyOrderElementsOf(
            fixture.admin.map {
                it.name
            },
        )
        assertThat(fixture.count("account_notifications")).isEqualTo(1)
    }

    @Test
    fun remove_rejectThenAcceptAndRejoin_preservesAuthenticatedPersonalHistoryAndReplay() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val rejected = create(actor, target)
        send(
            post("/api/v1/company-membership-change-requests/$rejected/decisions"),
            target,
            decision(action = "REJECT"),
        ).andExpect(status().isOk)
        assertThat(fixture.snapshot(target)).containsEntry("status", "ACTIVE").containsEntry("version", 1L)
        val request = create(actor, target)
        val payload = decision()
        send(
            post("/api/v1/company-membership-change-requests/$request/decisions"),
            target,
            payload,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.processedBy").value(target.account))
        assertThat(
            jdbc.queryForMap("SELECT status,ended_by_account_id FROM company_memberships WHERE id=?", target.membership),
        ).containsEntry("status", "REMOVED").containsEntry("ended_by_account_id", target.account)
        send(
            get("/api/v1/me/membership-change-requests"),
            target,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.totalElements").value(2))
        val newMembership =
            jdbc.insertCompanyMembershipFixture(
                target.account,
                fixture.company(),
                "VIEWER",
                "ACTIVE",
                OffsetDateTime.now(clock),
            )
        send(
            post("/api/v1/company-membership-change-requests/$request/decisions"),
            target,
            payload,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("APPLIED"))
        send(
            get("/api/v1/company-membership-change-requests/$request"),
            target,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.targetMembershipId").value(target.membership))
        assertThat(jdbc.queryForObject("SELECT version FROM company_memberships WHERE id=?", Long::class.java, newMembership)).isEqualTo(1)
        assertThat(fixture.count("account_notifications")).isEqualTo(2)
    }

    @Test
    fun decision_invalidatedHttpConflictCommits_beforeKeyAndVersionReplays() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val request = create(actor, target, "POSITION", "\"positionId\":${fixture.position(company)}")
        jdbc.update("UPDATE company_memberships SET version=version+1 WHERE id=?", target.membership)
        val key = UUID.randomUUID()
        repeat(2) {
            send(
                post("/api/v1/company-membership-change-requests/$request/decisions"),
                target,
                decision(key),
            ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CMC006"))
        }
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, request),
        ).isEqualTo("INVALIDATED")
        assertThat(fixture.count("company_membership_change_request_commands")).isEqualTo(2)
        send(
            post("/api/v1/company-membership-change-requests/$request/decisions"),
            target,
            decision(),
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CMC003"))
        send(
            post("/api/v1/company-membership-change-requests/$request/decisions"),
            target,
            decision(key, "REJECT"),
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CMC005"))
        assertThat(fixture.snapshot(target)).containsEntry("position_id", target.position).containsEntry("version", 2L)
    }

    @Test
    fun cancellation_requiresCurrentCompanyAuthority_whileLockedTargetKeepsPersonalRead() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val manager = fixture.member(company)
        val target = fixture.member(company)
        val request = create(actor, target)
        send(post("/api/v1/company-memberships/${actor.membership}/leave"), actor, "{\"expectedVersion\":1}").andExpect(status().isOk)
        send(
            post("/api/v1/company-membership-change-requests/$request/cancellations"),
            actor,
            cancellation(),
        ).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("CM005"))
        send(
            get("/api/v1/companies/$company/membership-change-requests"),
            actor,
        ).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("CM005"))
        send(
            post("/api/v1/company-membership-change-requests/$request/cancellations"),
            manager,
            cancellation(),
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("CANCELED"))
        val locked = create(manager, target)
        val number = jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, company)!!
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            number,
            company,
        )
        jdbc.update(
            "INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,initiator_membership_id,review_requested_by_account_id,review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at) VALUES (?,'IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',?,?,?,?,?,?,CURRENT_TIMESTAMP,'NOT_APPLICABLE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            number,
            company,
            company,
            manager.account,
            manager.membership,
            manager.account,
            manager.membership,
        )
        send(
            get("/api/v1/company-membership-change-requests/$locked"),
            target,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.capabilities.canAccept").value(false))
        send(
            get("/api/v1/me/membership-change-requests"),
            target,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.totalElements").value(2))
        listOf("ACCEPT", "REJECT").forEach {
            send(
                post("/api/v1/company-membership-change-requests/$locked/decisions"),
                target,
                decision(action = it),
            ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("COMPANY_MERGE_COMPANY_CHANGE_LOCKED"))
        }
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, locked),
        ).isEqualTo("PENDING")
    }

    @Test
    fun selfRepresentative_directHttpLifecycle_keepsLastAdminAndRejectsStaleOrForbiddenChanges() {
        val company = fixture.company()
        val self = fixture.member(company)
        val title = fixture.position(company, true)
        send(
            get("/api/v1/companies/$company/members/${self.membership}"),
            self,
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.capabilities.canAppointSelfRepresentative").value(true))
        val url = "/api/v1/company-memberships/${self.membership}/position"
        send(
            patch(url),
            self,
            "{\"expectedVersion\":1,\"positionId\":$title}",
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(2))
        val appointed = fixture.snapshot(self)
        send(patch(url), self, "{\"expectedVersion\":2,\"positionId\":$title}").andExpect(status().isOk)
        assertThat(fixture.snapshot(self)).isEqualTo(appointed)
        send(
            patch(url),
            self,
            "{\"expectedVersion\":1,\"positionId\":$title}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM010"))
        send(
            post("/api/v1/company-memberships/${self.membership}/self-demotion"),
            self,
            "{\"expectedVersion\":2,\"positionId\":${self.position},\"permissionCodes\":${codes(true)}}",
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(3))
        val released = fixture.snapshot(self)
        send(
            post("/api/v1/company-memberships/${self.membership}/self-demotion"),
            self,
            "{\"expectedVersion\":3,\"permissionCodes\":${codes(true)}}",
        ).andExpect(status().isOk)
        assertThat(fixture.snapshot(self)).isEqualTo(released)
        send(
            post("/api/v1/company-memberships/${self.membership}/self-demotion"),
            self,
            "{\"expectedVersion\":3,\"permissionCodes\":${codes(false)}}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM006"))
        send(
            post("/api/v1/company-memberships/${self.membership}/leave"),
            self,
            "{\"expectedVersion\":3}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM006"))
        send(
            patch(url),
            self,
            "{\"expectedVersion\":3,\"positionId\":${fixture.position(company)}}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM011"))
        val another = fixture.member(company)
        jdbc.update("UPDATE company_memberships SET position_id=? WHERE id=?", title, another.membership)
        send(
            patch(url),
            self,
            "{\"expectedVersion\":3,\"positionId\":$title}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM011"))
        assertThat(fixture.snapshot(self)).isEqualTo(released)
    }

    @Test
    fun directEndpoints_preserveConsentAndNoOpMeanings_newDirectRequestIsNotCreated() {
        val company = fixture.company()
        val actor = fixture.member(company)
        val peer = fixture.member(company)
        val lower = fixture.member(company, fixture.viewer)
        val position = fixture.position(company)
        val url = "/api/v1/company-memberships/${peer.membership}/position"
        send(
            patch(url),
            actor,
            "{\"expectedVersion\":1,\"positionId\":$position}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CM008"))
        val before = fixture.snapshot(peer)
        send(patch(url), actor, "{\"expectedVersion\":1,\"positionId\":${peer.position}}").andExpect(status().isOk)
        send(
            patch(url),
            lower,
            "{\"expectedVersion\":1,\"positionId\":${peer.position}}",
        ).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("CM005"))
        send(
            post("/api/v1/company-memberships/${lower.membership}/change-requests"),
            actor,
            "{\"requestKey\":\"${UUID.randomUUID()}\",\"expectedMembershipVersion\":1,\"kind\":\"POSITION\",\"positionId\":$position}",
        ).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CMC007"))
        assertThat(fixture.snapshot(peer)).isEqualTo(before)
        assertThat(fixture.count("company_membership_change_requests")).isZero()
        assertThat(fixture.count("account_notifications")).isZero()
    }

    private fun create(
        actor: MembershipChangeContractFixture.Member,
        target: MembershipChangeContractFixture.Member,
        kind: String = "REMOVE",
        extra: String? = null,
    ): Long {
        val response =
            send(
                post("/api/v1/company-memberships/${target.membership}/change-requests"),
                actor,
                "{\"requestKey\":\"${UUID.randomUUID()}\",\"expectedMembershipVersion\":1,\"kind\":\"$kind\"${extra?.let {
                    ",$it"
                } ?: ""}}",
            ).andExpect(
                status().isCreated,
            ).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn()
                .response.contentAsString
        return JsonPath.read<Number>(response, "$.data.request.changeRequestId").toLong()
    }

    private fun decision(
        key: UUID = UUID.randomUUID(),
        action: String = "ACCEPT",
    ) = "{\"requestKey\":\"$key\",\"expectedRequestVersion\":1,\"decision\":\"$action\"}"

    private fun cancellation() = "{\"requestKey\":\"${UUID.randomUUID()}\",\"expectedRequestVersion\":1}"

    private fun codes(admin: Boolean) = (if (admin) fixture.admin else fixture.viewer).joinToString(",", "[", "]") { "\"${it.name}\"" }

    private fun send(
        builder: MockHttpServletRequestBuilder,
        actor: MembershipChangeContractFixture.Member,
        body: String? = null,
    ): ResultActions {
        // 같은 계정의 요청들은 하나의 유효 WEB 로그인 세션을 재사용한다.
        val token =
            tokens.getOrPut(actor.account) {
                val now = OffsetDateTime.now(clock)
                val session = UUID.randomUUID()
                sessions.insert(
                    AccountLoginSessionInsertCommand(
                        session,
                        actor.account,
                        AuthClientType.WEB,
                        "synthetic-$session",
                        now.plusHours(1),
                        now,
                        null,
                        null,
                        null,
                        now,
                    ),
                )
                issuer.issue(AccessTokenIssueCommand(actor.account, session, now)).value
            }
        builder.header(HttpHeaders.AUTHORIZATION, "Bearer $token")
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(body)
        return mvc.perform(builder)
    }
}
