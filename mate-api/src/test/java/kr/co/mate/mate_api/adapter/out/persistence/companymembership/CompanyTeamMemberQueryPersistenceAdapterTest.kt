package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPermissionRecipientQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyTeamMemberQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var queries: CompanyTeamMemberQueryPort

    @Autowired
    private lateinit var recipients: CompanyPermissionRecipientQueryPort

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var dsl: DSLContext

    @BeforeEach
    fun setUp() {
        jdbc.execute(
            "TRUNCATE TABLE account_notifications, company_membership_permissions, company_memberships, " +
                "account_social_identities, accounts, company_positions, companies RESTART IDENTITY CASCADE",
        )
    }

    @ParameterizedTest
    @CsvSource("1992-02-29,01000000000", "1992-02-29,NULL", "NULL,01000000000", "NULL,NULL", nullValues = ["NULL"])
    fun `list and detail read independent account values within the requested company`(
        date: String?,
        phone: String?,
    ) {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val accountId = insertAccount("optional@example.com", "선택 정보 팀원")
        val birthDate = date?.let(LocalDate::parse)
        jdbc.update("UPDATE accounts SET birth_date = ?, mobile_phone = ? WHERE id = ?", birthDate, phone, accountId)
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val membership = memberships.insert(CompanyMembershipInsertCommand(accountId, companyId, positionId, viewer, NOW, NOW))

        val page = queries.findPage(CompanyTeamMemberPageReadQuery(companyId, 0, 20))
        val row = page.content.single()
        assertThat(page.totalElements).isEqualTo(1L)
        assertThat(row.birthDate).isEqualTo(birthDate)
        assertThat(row.mobilePhone).isEqualTo(phone)
        assertThat(queries.findById(companyId, membership.id)).isEqualTo(row)
        assertThat(queries.findById(companyId + 100, membership.id)).isNull()
        assertThat(queries.findPage(CompanyTeamMemberPageReadQuery(companyId + 100, 0, 20)).content).isEmpty()
        assertThat(queries.findPage(CompanyTeamMemberPageReadQuery(companyId, Int.MAX_VALUE, 100)).content).isEmpty()
    }

    @Test
    fun `active team page reads contact email and Google authentication time in stable order`() {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val firstAccountId = insertAccount("contact-one@example.com", "첫 팀원")
        val secondAccountId = insertAccount("contact-two@example.com", "둘째 팀원")
        insertGoogleIdentity(firstAccountId, "verified-one@example.com", LAST_LOGIN)
        insertGoogleIdentity(secondAccountId, "verified-two@example.com", LAST_LOGIN.plusMinutes(1))
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val first = memberships.insert(CompanyMembershipInsertCommand(firstAccountId, companyId, positionId, viewer, NOW, NOW))
        val second =
            memberships.insert(
                CompanyMembershipInsertCommand(secondAccountId, companyId, positionId, viewer, NOW.plusSeconds(1), NOW),
            )

        val page = queries.findPage(CompanyTeamMemberPageReadQuery(companyId, 0, 20))

        assertThat(page.totalElements).isEqualTo(2L)
        assertThat(page.content.map { it.membershipId }).containsExactly(first.id, second.id)
        assertThat(page.content.first().contactEmail).isEqualTo("contact-one@example.com")
        assertThat(page.content.first().lastLoginAt).isEqualTo(LAST_LOGIN)
        assertThat(requireNotNull(queries.findById(companyId, first.id)).displayName).isEqualTo("첫 팀원")
        assertThat(recipients.findActiveAccountIdsWithPermission(companyId, CompanyPermission.COMPANY_MEMBER_LIST_VIEW))
            .containsExactlyInAnyOrder(firstAccountId, secondAccountId)
        assertThat(recipients.findActiveAccountIdsWithPermission(companyId, CompanyPermission.COMPANY_MEMBER_INVITE)).isEmpty()
    }

    @Test
    @DisplayName("팀원의 마지막 로그인은 네이버를 포함한 가장 최근 인증 시각이고, 두 제공자가 연결돼도 팀원은 한 번만 나온다")
    fun lastLogin_usesLatestAuthenticationAcrossProviders() {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val naverAccountId = insertAccount("naver@example.com", "네이버 팀원")
        val bothAccountId = insertAccount("both@example.com", "둘 다 연결한 팀원")
        insertIdentity("NAVER", naverAccountId, "naver@example.com", LAST_LOGIN)
        insertIdentity("GOOGLE", bothAccountId, "google@example.com", LAST_LOGIN)
        insertIdentity("NAVER", bothAccountId, "naver2@example.com", LAST_LOGIN.plusMinutes(5))
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        memberships.insert(CompanyMembershipInsertCommand(naverAccountId, companyId, positionId, viewer, NOW, NOW))
        val both =
            memberships.insert(CompanyMembershipInsertCommand(bothAccountId, companyId, positionId, viewer, NOW.plusSeconds(1), NOW))

        val page = queries.findPage(CompanyTeamMemberPageReadQuery(companyId, 0, 20))

        assertThat(page.content.map { it.lastLoginAt?.toInstant() })
            .containsExactly(LAST_LOGIN.toInstant(), LAST_LOGIN.plusMinutes(5).toInstant())
        assertThat(queries.findById(companyId, both.id)?.lastLoginAt).isEqualTo(LAST_LOGIN.plusMinutes(5))
    }

    @Test
    fun `page total and detail exclude active memberships whose accounts are deleted or suspended`() {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val visibleAccountId = insertAccount("visible@example.com", "표시 팀원")
        val deletedAccountId = insertAccount("deleted@example.com", "삭제 팀원")
        val suspendedAccountId = insertAccount("suspended@example.com", "정지 팀원")
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val visible = memberships.insert(CompanyMembershipInsertCommand(visibleAccountId, companyId, positionId, viewer, NOW, NOW))
        val deleted =
            memberships.insert(
                CompanyMembershipInsertCommand(deletedAccountId, companyId, positionId, viewer, NOW.plusSeconds(1), NOW),
            )
        val suspended =
            memberships.insert(
                CompanyMembershipInsertCommand(suspendedAccountId, companyId, positionId, viewer, NOW.plusSeconds(2), NOW),
            )
        jdbc.update("UPDATE accounts SET deleted_at = ? WHERE id = ?", NOW, deletedAccountId)
        jdbc.update("UPDATE accounts SET status = 'SUSPENDED' WHERE id = ?", suspendedAccountId)

        val page = queries.findPage(CompanyTeamMemberPageReadQuery(companyId, 0, 20))

        assertThat(page.totalElements).isEqualTo(1L)
        assertThat(page.content.map { it.membershipId }).containsExactly(visible.id)
        assertThat(queries.findById(companyId, deleted.id)).isNull()
        assertThat(queries.findById(companyId, suspended.id)).isNull()
    }

    @Test
    fun `team page uses count and content selects regardless of member count`() {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        repeat(5) { index ->
            val accountId = insertAccount("member-$index@example.com", "팀원 $index")
            memberships.insert(
                CompanyMembershipInsertCommand(
                    accountId,
                    companyId,
                    positionId,
                    viewer,
                    NOW.plusSeconds(index.toLong()),
                    NOW,
                ),
            )
        }
        val selectCount = AtomicInteger()
        val configuration =
            dsl.configuration().derive(
                DefaultExecuteListenerProvider(
                    object : DefaultExecuteListener() {
                        override fun executeStart(ctx: ExecuteContext) {
                            if (ctx
                                    .query()
                                    ?.sql
                                    ?.trimStart()
                                    ?.startsWith("select", ignoreCase = true) == true
                            ) {
                                selectCount.incrementAndGet()
                            }
                        }
                    },
                ),
            )
        val countingQueries = CompanyTeamMemberQueryPersistenceAdapter(DSL.using(configuration))

        val page = countingQueries.findPage(CompanyTeamMemberPageReadQuery(companyId, 0, 20))

        assertThat(page.content).hasSize(5)
        assertThat(selectCount).hasValue(2)
    }

    @Test
    fun `notification recipients exclude deleted and suspended accounts even when membership remains active`() {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val activeAccountId = insertAccount("active@example.com", "활성 팀원")
        val deletedAccountId = insertAccount("recipient-deleted@example.com", "삭제 팀원")
        val suspendedAccountId = insertAccount("recipient-suspended@example.com", "정지 팀원")
        listOf(activeAccountId, deletedAccountId, suspendedAccountId).forEach { accountId ->
            memberships.insert(CompanyMembershipInsertCommand(accountId, companyId, positionId, viewer, NOW, NOW))
        }
        jdbc.update("UPDATE accounts SET deleted_at = ? WHERE id = ?", NOW, deletedAccountId)
        jdbc.update("UPDATE accounts SET status = 'SUSPENDED' WHERE id = ?", suspendedAccountId)

        val accountIds =
            recipients.findActiveAccountIdsWithPermission(
                companyId,
                CompanyPermission.COMPANY_MEMBER_LIST_VIEW,
            )

        assertThat(accountIds).containsExactly(activeAccountId)
    }

    private fun insertAccount(
        email: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, name, status) VALUES (?, ?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
                name,
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '팀 조회 회사', '3000000190', '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertPosition(companyId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'CUSTOM', '사원') RETURNING id",
                Long::class.java,
                companyId,
            ),
        )

    private fun insertGoogleIdentity(
        accountId: Long,
        verifiedEmail: String,
        authenticatedAt: OffsetDateTime,
    ) = insertIdentity("GOOGLE", accountId, verifiedEmail, authenticatedAt)

    private fun insertIdentity(
        provider: String,
        accountId: Long,
        verifiedEmail: String,
        authenticatedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id, provider, subject, created_at, last_authenticated_at,
                 last_verified_email, last_verified_email_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            provider,
            "subject-$accountId",
            NOW.minusDays(1),
            authenticatedAt,
            verifiedEmail,
            authenticatedAt,
            authenticatedAt,
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val LAST_LOGIN: OffsetDateTime = NOW.minusHours(3)
    }
}
