package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.account.WithdrawAccountUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AccountWithdrawalPersistenceAdapterTest.SlowClock::class)
class AccountWithdrawalPersistenceAdapterTest {
    @TestConfiguration(proxyBeanMethods = false)
    class SlowClock {
        /** DB가 갓 생성한 대기 신청의 취소 시각이 앞서지 않도록 앱 시계가 늦는 환경을 재현한다. */
        @Bean
        @Primary
        fun withdrawalTestClock(): Clock = Clock.offset(Clock.systemUTC(), Duration.ofMillis(-100))
    }

    @Autowired private lateinit var withdrawal: WithdrawAccountUseCase

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Test
    fun `미소속 회원은 개인정보와 재로그인 수단을 제거하고 본인 신청과 인증 이메일 초대만 취소한다`() {
        val owner = account()
        val other = account()
        val companyId = company()
        val id = owner.accountId
        val verified = "verified-$id@example.invalid"
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id,provider,subject,created_at,last_authenticated_at,updated_at,last_verified_email,last_verified_email_at)
            VALUES (?,'GOOGLE',?,now(),now(),now(),?,now())
            """.trimIndent(),
            id,
            "test-$id",
            verified,
        )
        jdbc.update("INSERT INTO account_notification_settings(account_id) VALUES (?), (?)", id, other.accountId)
        jdbc.update(
            """
            WITH campaign AS (
                INSERT INTO matched_bid_email_campaigns
                    (delivery_date,window_start,window_end,prepared_at,account_id_upper_bound)
                VALUES ('2001-01-02','2001-01-01 08:30+09','2001-01-02 08:30+09',now(),?) RETURNING id
            )
            INSERT INTO account_matched_bid_email_jobs
                (campaign_id,account_id,status,filter_snapshot,recommendation_queried_at,created_at,updated_at)
            SELECT id,?,'READY','{"schemaVersion":1}',now(),now(),now() FROM campaign
            """.trimIndent(),
            id,
            id,
        )
        jdbc.update(
            """
            INSERT INTO company_membership_requests(account_id,company_id,requested_representative,status,created_at,updated_at)
            VALUES (?,?,true,'PENDING',now(),now())
            """.trimIndent(),
            id,
            companyId,
        )
        invite(companyId, other.accountId, verified)
        invite(companyId, other.accountId, "contact-${owner.loginSessionId}@example.invalid")

        withdrawal.withdraw(owner)

        val account = jdbc.queryForMap("SELECT * FROM accounts WHERE id=?", id)
        assertThat(account["status"]).isEqualTo("WITHDRAWN")
        assertThat(account["deleted_at"]).isNotNull()
        assertThat(account["email"].toString()).startsWith("withdrawn-").endsWith("@example.invalid")
        assertThat(account["name"]).isNull()
        assertThat(account["birth_date"]).isNull()
        assertThat(account["profile_image_url"]).isNull()
        val session = jdbc.queryForMap("SELECT * FROM account_login_sessions WHERE account_id=?", id)
        assertThat(session["revoke_reason"]).isEqualTo("ACCOUNT_WITHDRAWN")
        assertThat(session["refresh_token_digest"]).isNull()
        assertThat(jdbc.queryForList("SELECT id FROM account_social_identities WHERE account_id=?", id)).isEmpty()
        assertThat(jdbc.queryForList("SELECT * FROM account_notification_settings WHERE account_id=?", id)).isEmpty()
        assertThat(jdbc.queryForList("SELECT * FROM account_notification_settings WHERE account_id=?", other.accountId)).hasSize(1)
        val job = jdbc.queryForMap("SELECT status,filter_snapshot FROM account_matched_bid_email_jobs WHERE account_id=?", id)
        assertThat(job["status"]).isEqualTo("INELIGIBLE")
        assertThat(job["filter_snapshot"]).isNull()
        val request =
            jdbc.queryForMap(
                "SELECT status,completed_at >= created_at AS ordered FROM company_membership_requests WHERE account_id=?",
                id,
            )
        assertThat(request["status"]).isEqualTo("CANCELED")
        assertThat(request["ordered"]).isEqualTo(true)
        val invitations =
            jdbc.queryForList(
                "SELECT status FROM company_membership_invitations WHERE company_id=? ORDER BY id",
                String::class.java,
                companyId,
            )
        assertThat(invitations).containsExactly("CANCELED", "PENDING")
        val repeated = assertThrows<MateException> { withdrawal.withdraw(owner) }
        assertThat(repeated.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
    }

    @Test
    fun `타인 세션으로 탈퇴를 시도해도 계정과 세션은 그대로 남는다`() {
        val owner = account()
        val other = account()
        val error = assertThrows<MateException> { withdrawal.withdraw(owner.copy(loginSessionId = other.loginSessionId)) }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("ACTIVE")
        assertThat(status("SELECT status FROM accounts WHERE id=?", other.accountId)).isEqualTo("ACTIVE")
    }

    @ParameterizedTest
    @EnumSource(CompanyPermissionPreset::class, names = ["VIEWER", "ADMIN"])
    fun `다른 관리자가 남으면 본인 소속만 종료하고 회사를 유지한다`(role: CompanyPermissionPreset) {
        val owner = account()
        val other = account()
        val companyId = company()
        join(owner, companyId, role)
        join(other, companyId, CompanyPermissionPreset.ADMIN)

        withdrawal.withdraw(owner)

        assertThat(memberships.findActiveByAccountId(owner.accountId)).isNull()
        assertThat(memberships.findActiveByAccountId(other.accountId)?.companyId).isEqualTo(companyId)
        assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
        assertThat(jdbc.queryForMap("SELECT deleted_at FROM companies WHERE id=?", companyId)["deleted_at"]).isNull()
    }

    @Test
    fun `팀원이 남으면 마지막 관리자 탈퇴와 소속 종료를 함께 되돌린다`() {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        join(account(), companyId, CompanyPermissionPreset.VIEWER)

        val error = assertThrows<MateException> { withdrawal.withdraw(owner) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
        assertThat(memberships.findActiveByAccountId(owner.accountId)?.companyId).isEqualTo(companyId)
        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("ACTIVE")
        val session = jdbc.queryForMap("SELECT revoked_at FROM account_login_sessions WHERE id=?", owner.loginSessionId)
        assertThat(session["revoked_at"]).isNull()
    }

    @Test
    fun `팀원을 두고 관리자 둘이 동시에 탈퇴하면 한 명만 성공한다`() {
        val companyId = company()
        val admins = listOf(account(), account())
        admins.forEach { join(it, companyId, CompanyPermissionPreset.ADMIN) }
        join(account(), companyId, CompanyPermissionPreset.VIEWER)
        val start = CyclicBarrier(2)
        Executors.newFixedThreadPool(2).use { pool ->
            val attempts =
                admins.map { admin ->
                    pool.submit<Boolean> {
                        start.await(10, TimeUnit.SECONDS)
                        try {
                            withdrawal.withdraw(admin)
                            true
                        } catch (error: MateException) {
                            assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
                            false
                        }
                    }
                }
            assertThat(attempts.map { it.get(20, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(true, false)
        }
        assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `한 명뿐이면 회사 자료를 보존하며 회사와 계정을 동시에 비활성화한다`(verified: Boolean) {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        if (!verified) jdbc.update("UPDATE companies SET verification_status='UNVERIFIED' WHERE id=?", companyId)
        jdbc.update(
            """
            INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at)
            SELECT business_number,?,CASE WHEN ? THEN id END,CASE WHEN NOT ? THEN id END,now(),now() FROM companies WHERE id=?
            """.trimIndent(),
            if (verified) "VERIFIED" else "UNVERIFIED",
            verified,
            verified,
            companyId,
        )
        invite(companyId, owner.accountId, "next-$companyId@example.invalid")

        withdrawal.withdraw(owner)

        assertThat(memberships.findActiveByAccountId(owner.accountId)).isNull()
        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("WITHDRAWN")
        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", companyId)
        assertThat(company["deleted_at"]).isNotNull()
        assertThat(company["representative_name"]).isEqualTo("합성 대표")
        val identity = jdbc.queryForMap("SELECT * FROM business_identities WHERE business_number=?", company["business_number"])
        assertThat(identity["verified_company_id"]).isNull()
        assertThat(identity["unverified_company_id"]).isNull()
        assertThat(identity["status"]).isEqualTo("UNVERIFIED")
        assertThat(status("SELECT status FROM company_membership_invitations WHERE company_id=?", companyId)).isEqualTo("CANCELED")
    }

    private fun account(): AccountPrincipal {
        val session = UUID.randomUUID()
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO accounts(email,name,status,birth_date,profile_image_url)
                    VALUES (?,'합성 회원','ACTIVE','2001-01-01','https://example.invalid/profile') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "contact-$session@example.invalid",
                ),
            )
        jdbc.update(
            """
            INSERT INTO account_login_sessions
                (id,account_id,client_type,refresh_token_digest,refresh_expires_at,last_refreshed_at,created_at,updated_at)
            VALUES (?,?,'WEB',?,now()+interval '1 day',now(),now(),now())
            """.trimIndent(),
            session,
            id,
            "test-$session",
        )
        return AccountPrincipal(id, session)
    }

    private fun company(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type,company_name,business_number,representative_name,verification_status)
                VALUES ('CONSTRUCTION','합성 회사',?,'합성 대표','LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                Random.nextLong(1000000000, 9999999999).toString(),
            ),
        )

    private fun join(
        principal: AccountPrincipal,
        companyId: Long,
        role: CompanyPermissionPreset,
    ) {
        val position =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM',?) RETURNING id",
                    Long::class.java,
                    companyId,
                    "직급-${principal.accountId}",
                ),
            )
        val now = OffsetDateTime.now()
        memberships.insert(
            CompanyMembershipInsertCommand(
                principal.accountId,
                companyId,
                position,
                CompanyPermissionPresetRegistry.permissionsFor(role),
                now,
                now,
            ),
        )
    }

    private fun invite(
        companyId: Long,
        inviter: Long,
        email: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_membership_invitations
                (company_id,invited_email,invitee_display_name,invited_by_account_id,representative,status,
                 token_digest,expires_at,created_at,updated_at)
            VALUES (?,?,'합성 초대',?,true,'PENDING',?,now()+interval '1 day',now(),now())
            """.trimIndent(),
            companyId,
            email,
            inviter,
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
        )
    }

    private fun status(
        query: String,
        id: Long,
    ): String? = jdbc.queryForObject(query, String::class.java, id)
}
