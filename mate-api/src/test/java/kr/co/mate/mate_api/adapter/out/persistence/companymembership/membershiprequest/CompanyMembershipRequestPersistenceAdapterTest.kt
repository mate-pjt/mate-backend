package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershiprequest

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestApproveCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestCancelCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRejectCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.PendingCompanyMembershipRequestConflictException
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipRequestPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyMembershipRequestPort

    @Autowired
    private lateinit var companies: CompanySearchQueryPort

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var reviewQueries: CompanyMembershipRequestReviewQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute(
            "TRUNCATE TABLE company_membership_request_applied_permissions, company_membership_requests, " +
                "account_social_identities, accounts, company_positions, companies RESTART IDENTITY CASCADE",
        )
    }

    @Test
    @DisplayName("검색과 신청에서 대표자 이름을 가리고 신청에만 현재 선택된 대표 업종을 표시한다")
    fun findById_selectedIndustry_returnsMaskedNameAndCurrentIndustry() {
        val accountId = insertAccount("summary@example.com")
        val companyId = insertCompany("3000000009")
        jdbc.update(
            """
            INSERT INTO company_industries (company_id, industry_id, is_primary, created_at, updated_at)
            SELECT ?, id, code = '4989', ?, ? FROM industries WHERE code IN ('4989', '4991')
            """.trimIndent(),
            companyId,
            NOW,
            NOW,
        )
        val request = port.insert(command(accountId, companyId))
        assertThat(request.primaryIndustryName).isNull()
        jdbc.update(
            """
            INSERT INTO company_industry_representative_states
                (company_id, representative_status, selected_company_industry_id, version, value_source,
                 confirmed_at, created_at, updated_at)
            SELECT ci.company_id, 'SELECTED', ci.id, 1, 'USER_CONFIRMED', ?, ?, ?
            FROM company_industries ci JOIN industries i ON i.id = ci.industry_id
            WHERE ci.company_id = ? AND i.code = '4991'
            """.trimIndent(),
            NOW,
            NOW,
            NOW,
            companyId,
        )

        val page = companies.findPage(CompanySearchPageQuery("신청 회사", CompanySearchType.COMPANY_NAME, 0, 10))
        val company = requireNotNull(companies.findActiveById(companyId))
        val mine = requireNotNull(port.findById(request.id))

        assertThat(page.content.single().maskedRepresentativeName).isEqualTo("대*자")
        assertThat(page.content.single().primaryIndustryName).isNull()
        assertThat(company.maskedRepresentativeName).isEqualTo("대*자")
        assertThat(company.primaryIndustryName).isEqualTo("금속창호ㆍ지붕건축물조립공사업")
        assertThat(mine.maskedRepresentativeName).isEqualTo(company.maskedRepresentativeName)
        assertThat(mine.primaryIndustryName).isEqualTo(company.primaryIndustryName)
    }

    @Test
    fun `닫힌 회사에 낸 신청에서는 지운 대표자 이름을 빈 값으로 보여 준다`() {
        val companyId = insertCompany("3000000010")
        val request = port.insert(command(insertAccount("closed@example.com"), companyId))
        jdbc.update("UPDATE companies SET deleted_at = now(), representative_name = '삭제된 정보' WHERE id = ?", companyId)

        val mine = requireNotNull(port.findById(request.id))

        assertThat(mine.companyName).isEqualTo("신청 회사")
        assertThat(mine.maskedRepresentativeName).isNull()
    }

    @Test
    fun `insert and cancel preserve request values and advance version once`() {
        val accountId = insertAccount("request@example.com")
        val companyId = insertCompany("3000000001")
        val positionId = insertPosition(companyId, "사원")
        val inserted =
            port.insert(
                CompanyMembershipRequestInsertCommand(
                    accountId,
                    companyId,
                    false,
                    positionId,
                    null,
                    "함께 일하고 싶습니다.",
                    NOW,
                ),
            )

        assertThat(inserted.status).isEqualTo(CompanyMembershipRequestStatus.PENDING)
        assertThat(inserted.requestedPositionName).isEqualTo("사원")
        assertThat(port.cancel(CompanyMembershipRequestCancelCommand(inserted.id, 1L, NOW.plusMinutes(1)))).isTrue()
        assertThat(port.cancel(CompanyMembershipRequestCancelCommand(inserted.id, 1L, NOW.plusMinutes(2)))).isFalse()
        val canceled = requireNotNull(port.findById(inserted.id))
        assertThat(canceled.status).isEqualTo(CompanyMembershipRequestStatus.CANCELED)
        assertThat(canceled.version).isEqualTo(2L)
        assertThat(canceled.completedAt).isEqualTo(NOW.plusMinutes(1))
    }

    @Test
    fun `account can have only one pending request but can submit after cancellation`() {
        val accountId = insertAccount("unique@example.com")
        val firstCompanyId = insertCompany("3000000002")
        val secondCompanyId = insertCompany("3000000003")
        val first = port.insert(command(accountId, firstCompanyId))

        assertThrows<PendingCompanyMembershipRequestConflictException> {
            port.insert(command(accountId, secondCompanyId))
        }

        assertThat(port.cancel(CompanyMembershipRequestCancelCommand(first.id, 1L, NOW.plusMinutes(1)))).isTrue()
        assertThat(port.insert(command(accountId, secondCompanyId)).companyId).isEqualTo(secondCompanyId)
    }

    @Test
    fun `database rejects request and terminal values that do not match lifecycle`() {
        val accountId = insertAccount("constraint@example.com")
        val companyId = insertCompany("3000000004")

        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                INSERT INTO company_membership_requests
                    (account_id, company_id, requested_representative, requested_position_id,
                     proposed_position_name, status, version, created_at, updated_at)
                VALUES (?, ?, TRUE, NULL, '사원', 'PENDING', 1, ?, ?)
                """.trimIndent(),
                accountId,
                companyId,
                NOW,
                NOW,
            )
        }
        assertThrows<DataIntegrityViolationException> {
            jdbc.update(
                """
                INSERT INTO company_membership_requests
                    (account_id, company_id, requested_representative, proposed_position_name,
                     status, version, rejection_reason, created_at, updated_at, completed_at)
                VALUES (?, ?, FALSE, '사원', 'REJECTED', 1, '거절', ?, ?, ?)
                """.trimIndent(),
                accountId,
                companyId,
                NOW,
                NOW,
                NOW,
            )
        }
    }

    @Test
    fun `approval stores exact permission snapshot and stale cancellation cannot replace terminal state`() {
        val accountId = insertAccount("approved@example.com")
        val deciderId = insertAccount("decider@example.com")
        val companyId = insertCompany("3000000005")
        val positionId = insertPosition(companyId, "사원")
        val request = port.insert(CompanyMembershipRequestInsertCommand(accountId, companyId, false, positionId, null, null, NOW))
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val membership =
            memberships.insert(
                CompanyMembershipInsertCommand(accountId, companyId, positionId, viewer, NOW.plusMinutes(1), NOW.plusMinutes(1)),
            )

        assertThat(
            port.approve(
                CompanyMembershipRequestApproveCommand(
                    request.id,
                    request.version,
                    deciderId,
                    false,
                    positionId,
                    membership.id,
                    viewer.toSet(),
                    NOW.plusMinutes(1),
                ),
            ),
        ).isTrue()
        assertThat(port.cancel(CompanyMembershipRequestCancelCommand(request.id, request.version, NOW.plusMinutes(2)))).isFalse()

        val approved = requireNotNull(port.findById(request.id))
        assertThat(approved.status).isEqualTo(CompanyMembershipRequestStatus.APPROVED)
        assertThat(approved.appliedMembershipId).isEqualTo(membership.id)
        assertThat(approved.appliedPositionName).isEqualTo("사원")
        assertThat(approved.appliedPermissions).isEqualTo(viewer.toSet())
        assertThat(approved.version).isEqualTo(2L)
    }

    @Test
    fun `permission snapshot failure rolls request approval back to pending`() {
        val accountId = insertAccount("rollback@example.com")
        val deciderId = insertAccount("rollback-decider@example.com")
        val companyId = insertCompany("3000000008")
        val positionId = insertPosition(companyId, "사원")
        val request = port.insert(CompanyMembershipRequestInsertCommand(accountId, companyId, false, positionId, null, null, NOW))
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val membership = memberships.insert(CompanyMembershipInsertCommand(accountId, companyId, positionId, viewer, NOW, NOW))
        val constraint = "ck_test_request_snapshot_rollback"
        jdbc.execute(
            "ALTER TABLE company_membership_request_applied_permissions ADD CONSTRAINT $constraint " +
                "CHECK (permission_code <> 'COMPANY_INFORMATION_VIEW') NOT VALID",
        )
        try {
            assertThrows<DataIntegrityViolationException> {
                port.approve(
                    CompanyMembershipRequestApproveCommand(
                        request.id,
                        1L,
                        deciderId,
                        false,
                        positionId,
                        membership.id,
                        viewer.toSet(),
                        NOW.plusMinutes(1),
                    ),
                )
            }
            val preserved = requireNotNull(port.findById(request.id))
            assertThat(preserved.status).isEqualTo(CompanyMembershipRequestStatus.PENDING)
            assertThat(preserved.version).isEqualTo(1L)
            assertThat(preserved.appliedPermissions).isEmpty()
        } finally {
            jdbc.execute("ALTER TABLE company_membership_request_applied_permissions DROP CONSTRAINT IF EXISTS $constraint")
        }
    }

    @Test
    fun `rejection requires optimistic pending state and preserves normalized audit values`() {
        val accountId = insertAccount("rejected@example.com")
        val deciderId = insertAccount("reviewer@example.com")
        val companyId = insertCompany("3000000006")
        val request = port.insert(command(accountId, companyId))

        assertThat(
            port.reject(
                CompanyMembershipRequestRejectCommand(request.id, 1L, deciderId, "회사 확인 필요", NOW.plusMinutes(1)),
            ),
        ).isTrue()
        assertThat(
            port.reject(
                CompanyMembershipRequestRejectCommand(request.id, 1L, deciderId, "중복", NOW.plusMinutes(2)),
            ),
        ).isFalse()
        val rejected = requireNotNull(port.findById(request.id))
        assertThat(rejected.status).isEqualTo(CompanyMembershipRequestStatus.REJECTED)
        assertThat(rejected.rejectionReason).isEqualTo("회사 확인 필요")
        assertThat(rejected.decidedByAccountId).isEqualTo(deciderId)
        assertThat(rejected.decisionAt).isEqualTo(NOW.plusMinutes(1))
    }

    @Test
    fun `review page uses the same pending condition for count and content with stable order`() {
        val companyId = insertCompany("3000000007")
        val firstAccount = insertAccount("first@example.com")
        val secondAccount = insertAccount("second@example.com")
        insertGoogleIdentity(firstAccount, "first-subject", "first-google@example.com")
        val first = port.insert(command(firstAccount, companyId))
        val second = port.insert(command(secondAccount, companyId))

        val firstPage = reviewQueries.findPendingPage(CompanyMembershipRequestReviewPageReadQuery(companyId, 0, 1))
        val secondPage = reviewQueries.findPendingPage(CompanyMembershipRequestReviewPageReadQuery(companyId, 1, 1))
        val farPage = reviewQueries.findPendingPage(CompanyMembershipRequestReviewPageReadQuery(companyId, Int.MAX_VALUE, 100))

        assertThat(firstPage.totalElements).isEqualTo(2L)
        assertThat(
            firstPage.content
                .single()
                .request.id,
        ).isEqualTo(first.id)
        assertThat(
            firstPage.content
                .single()
                .googleVerifiedEmail
                ?.value,
        ).isEqualTo("first-google@example.com")
        assertThat(secondPage.totalElements).isEqualTo(2L)
        assertThat(farPage.content).isEmpty()
        assertThat(farPage.totalElements).isEqualTo(2L)
        assertThat(
            secondPage.content
                .single()
                .request.id,
        ).isEqualTo(second.id)
    }

    @Test
    @DisplayName("신청 검토 화면은 네이버 신청자의 이메일을 보여주고, 두 제공자가 연결된 계정은 Google 이메일로 한 번만 보여준다")
    fun findPendingPage_naverApplicant_showsOneVerifiedEmail() {
        val companyId = insertCompany("3000000008")
        val naverAccount = insertAccount("naver-contact@example.com")
        val bothAccount = insertAccount("both-contact@example.com")
        insertIdentity("NAVER", naverAccount, "naver-only", "naver-only@example.com")
        insertIdentity("NAVER", bothAccount, "both-naver", "both-naver@example.com")
        insertIdentity("GOOGLE", bothAccount, "both-google", "both-google@example.com")
        val naver = port.insert(command(naverAccount, companyId))
        val both = port.insert(command(bothAccount, companyId))

        val page = reviewQueries.findPendingPage(CompanyMembershipRequestReviewPageReadQuery(companyId, 0, 20))

        assertThat(page.content.map { it.request.id to it.googleVerifiedEmail?.value })
            .containsExactly(naver.id to "naver-only@example.com", both.id to "both-google@example.com")
        assertThat(reviewQueries.findPendingDetail(companyId, both.id)?.googleVerifiedEmail?.value).isEqualTo("both-google@example.com")
    }

    private fun command(
        accountId: Long,
        companyId: Long,
    ) = CompanyMembershipRequestInsertCommand(accountId, companyId, false, null, "사원", null, NOW)

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '신청 회사', ?, '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )

    private fun insertPosition(
        companyId: Long,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_positions (company_id, type, name)
                VALUES (?, 'CUSTOM', ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                companyId,
                name,
            ),
        )

    private fun insertGoogleIdentity(
        accountId: Long,
        subject: String,
        email: String,
    ) = insertIdentity("GOOGLE", accountId, subject, email)

    private fun insertIdentity(
        provider: String,
        accountId: Long,
        subject: String,
        email: String,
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
            subject,
            NOW,
            NOW,
            email,
            NOW,
            NOW,
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
