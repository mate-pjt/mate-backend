package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPersistenceAdapter
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.CompanyRegistrationConflictWriter
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeQueryPersistenceAdapterTest {
    @Autowired private lateinit var queries: CompanyMergeQueryPort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `source 구성원은 자기 결정만 보고 다른 구성원과 수동 설정 상세은 보지 못한다`() {
        val fixture = insertCase(sourceMemberCount = 2)

        val view = queries.findCase(fixture.firstSourceAccountId, fixture.sourceCompanyId, fixture.caseId)
        val otherView = queries.findCurrentCase(requireNotNull(fixture.secondSourceAccountId), fixture.sourceCompanyId)

        assertThat(view).isInstanceOf(CompanyMergeCaseView.Source::class.java)
        val source = view as CompanyMergeCaseView.Source
        assertThat(source.ownMember?.sourceAccountId).isEqualTo(fixture.firstSourceAccountId)
        assertThat(source.case.requestMessage).isEqualTo("합쳐 주세요")
        assertThat(otherView).isInstanceOf(CompanyMergeCaseView.Source::class.java)
        otherView as CompanyMergeCaseView.Source
        assertThat(otherView.ownMember?.sourceAccountId).isEqualTo(fixture.secondSourceAccountId)
        assertThat(otherView.case.reviewRequested).isTrue()
        assertThat(otherView.case.requestMessage).isNull()
    }

    @Test
    @DisplayName("인증 회사 검토자만 원본 팀원 연락 이메일과 Google·네이버 로그인 이메일을 본다")
    fun findCase_openReview_restrictsMemberEmailsToReviewer() {
        val fixture = insertCaseWithEmails()
        val reviewer = queries.findCurrentCase(fixture.reviewerAccountId, fixture.targetCompanyId) as CompanyMergeCaseView.Reviewer
        assertThat(reviewer.members.map { it.email }).containsExactly("source-1@example.com", "source-2@example.com")
        assertThat(reviewer.members.map { it.googleVerifiedEmail }).containsExactly("verified@example.com", "naver@example.com")

        val source = queries.findCurrentCase(fixture.firstSourceAccountId, fixture.sourceCompanyId) as CompanyMergeCaseView.Source
        assertThat(source.ownMember?.email).isNull()
        assertThat(source.ownMember?.googleVerifiedEmail).isNull()
        assertThat(queries.findCase(fixture.firstSourceAccountId, fixture.targetCompanyId, fixture.caseId)).isNull()

        val viewerId = insertAccount("viewer@example.com", "조회자")
        assertThat(queries.findCase(viewerId, fixture.targetCompanyId, fixture.caseId)).isNull()
        memberships.insert(
            CompanyMembershipInsertCommand(
                viewerId,
                fixture.targetCompanyId,
                insertPosition(fixture.targetCompanyId, "CUSTOM", "사원"),
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                NOW,
                NOW,
            ),
        )
        assertThat(queries.findCase(viewerId, fixture.targetCompanyId, fixture.caseId)).isNull()
    }

    @Test
    @DisplayName("같은 회사 구성원 심사에서 최초 인증자에게만 팀원의 연락 이메일과 Google 확인 이메일을 공개한다")
    fun findCase_inPlaceMemberReview_restrictsMemberEmailsToInitiator() {
        val number = BusinessNumber.of("4100000003")
        val companyId = insertCompany(number.value, "LEGACY", "인증 회사")

        fun join(
            accountId: Long,
            positionId: Long,
            preset: CompanyPermissionPreset,
        ) = memberships.insert(
            CompanyMembershipInsertCommand(
                accountId,
                companyId,
                positionId,
                CompanyPermissionPresetRegistry.permissionsFor(preset),
                NOW,
                NOW,
            ),
        )

        val initiator =
            join(
                insertAccount("initiator@example.com", "최초 인증자"),
                insertPosition(companyId, "CUSTOM", "관리자"),
                CompanyPermissionPreset.ADMIN,
            )
        val representative =
            join(
                insertAccount("representative@example.com", "기존 대표자"),
                insertPosition(companyId, "REPRESENTATIVE", "대표자"),
                CompanyPermissionPreset.ADMIN,
            )
        val member =
            join(
                insertAccount("member@example.com", "팀원"),
                insertPosition(companyId, "CUSTOM", "사원"),
                CompanyPermissionPreset.VIEWER,
            )
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id, provider, subject, created_at, last_authenticated_at, last_verified_email, last_verified_email_at, updated_at)
            VALUES (?, 'GOOGLE', 'example-google', ?, ?, 'verified@example.com', ?, ?)
            """.trimIndent(),
            member.accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) VALUES (?, 'VERIFIED', ?, ?, ?)",
            number.value,
            companyId,
            NOW,
            NOW,
        )
        val case =
            CompanyRegistrationConflictWriter().createCase(
                tx = dsl,
                businessNumber = number,
                type = CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW,
                verifiedCompanyId = companyId,
                sourceCompanyId = companyId,
                initiatedByAccountId = initiator.accountId,
                initiatorMembershipId = initiator.id,
                decisionDueAt = null,
                now = NOW,
            )

        val reviewer = queries.findCase(initiator.accountId, companyId, case.caseId) as CompanyMergeCaseView.Reviewer
        val approver = queries.findCase(representative.accountId, companyId, case.caseId) as CompanyMergeCaseView.Reviewer

        assertThat(reviewer.facts.actorCaseReviewer).isTrue()
        val visible = reviewer.members.single { it.sourceAccountId == member.accountId }
        assertThat(visible.email).isEqualTo("member@example.com")
        assertThat(visible.googleVerifiedEmail).isEqualTo("verified@example.com")
        assertThat(approver.facts.actorRepresentative).isTrue()
        assertThat(approver.facts.actorCaseReviewer).isFalse()
        val hidden = approver.members.single { it.sourceAccountId == member.accountId }
        assertThat(hidden.email).isNull()
        assertThat(hidden.googleVerifiedEmail).isNull()
    }

    @Test
    fun `사건을 읽은 뒤 통합 확정과 함께 검토 권한을 받아도 이전 구성원 이메일은 보이지 않는다`() {
        val fixture = insertCaseWithEmails()
        val viewerId = insertAccount("new-reviewer@example.com", "새 검토자")
        val viewer =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    viewerId,
                    fixture.targetCompanyId,
                    insertPosition(fixture.targetCompanyId, "CUSTOM", "사원"),
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    NOW,
                    NOW,
                ),
            )

        assertHiddenAfterChange(fixture, viewerId, "company_positions") {
            jdbc.update(
                """
                WITH finalized AS (
                    UPDATE company_merge_cases SET status='FINALIZED', finalized_by_account_id=?,
                        finalized_member_count=1, finalized_at=?, revision=revision+1
                    WHERE id=? RETURNING id
                )
                INSERT INTO company_membership_permissions(membership_id,permission_code,created_at)
                SELECT ?, 'COMPANY_MERGE_REVIEW', ? FROM finalized
                """.trimIndent(),
                fixture.reviewerAccountId,
                NOW,
                fixture.caseId,
                viewer.id,
                NOW,
            )
        }
    }

    @Test
    fun `이메일 조회 직전에 검토 권한이 회수되면 두 주소 모두 숨긴다`() {
        val fixture = insertCaseWithEmails()
        assertHiddenAfterChange(fixture, fixture.reviewerAccountId, "last_verified_email") {
            jdbc.update(
                """
                DELETE FROM company_membership_permissions
                WHERE membership_id = (SELECT id FROM company_memberships WHERE account_id=? AND company_id=?)
                  AND permission_code='COMPANY_MERGE_REVIEW'
                """.trimIndent(),
                fixture.reviewerAccountId,
                fixture.targetCompanyId,
            )
        }
    }

    @Test
    fun `이메일 조회 직전에 검토 개시 근거가 사라지면 두 주소 모두 숨긴다`() {
        val fixture = insertCaseWithEmails()
        assertHiddenAfterChange(fixture, fixture.reviewerAccountId, "last_verified_email") {
            jdbc.update(
                """
                UPDATE company_merge_cases SET review_requested_by_account_id=NULL, review_requested_by_membership_id=NULL,
                    review_requested_at=NULL, review_request_message=NULL WHERE id=?
                """.trimIndent(),
                fixture.caseId,
            )
        }
    }

    @Test
    fun `저장된 거절 사유를 사건 읽기 모델에 그대로 담는다`() {
        val fixture = insertCase(sourceMemberCount = 1)
        jdbc.update(
            """
            UPDATE company_merge_cases
            SET status = 'REJECTED', rejected_by_account_id = ?, rejection_reason = ?, rejected_at = ?,
                appeal_due_at = ?, rejection_origin = 'TARGET_REVIEW_REJECTED'
            WHERE id = ?
            """.trimIndent(),
            fixture.reviewerAccountId,
            "제출 자료가 부족합니다",
            NOW,
            NOW.plusDays(3),
            fixture.caseId,
        )

        val view = queries.findCase(fixture.firstSourceAccountId, fixture.sourceCompanyId, fixture.caseId)

        assertThat(view?.case?.rejectionReason).isEqualTo("제출 자료가 부족합니다")
        val reviewer = queries.findCurrentCase(fixture.reviewerAccountId, fixture.targetCompanyId) as CompanyMergeCaseView.Reviewer
        assertThat(reviewer.members.single().email).isNull()
        assertThat(reviewer.members.single().googleVerifiedEmail).isNull()
    }

    @Test
    fun `reviewer 상세의 select 수는 구성원 수가 늘어도 증가하지 않는다`() {
        val oneMemberFixture = insertCase(sourceMemberCount = 1)
        val oneMemberSelects = countReviewerSelects(oneMemberFixture, 1)
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        val fiveMemberFixture = insertCase(sourceMemberCount = 5)
        val fiveMemberSelects = countReviewerSelects(fiveMemberFixture, 5)

        assertThat(fiveMemberSelects).isEqualTo(oneMemberSelects)
        assertThat(fiveMemberSelects).isLessThanOrEqualTo(14)
    }

    @Test
    fun `검토 개시 전 target은 source 상세 SQL을 실행하지 않고 비어 있는 상세만 반환한다`() {
        val fixture = insertCase(sourceMemberCount = 2)
        jdbc.update(
            "UPDATE company_merge_cases SET review_requested_by_account_id=NULL,review_requested_by_membership_id=NULL,review_requested_at=NULL,review_request_message=NULL WHERE id=?",
            fixture.caseId,
        )
        val statements = mutableListOf<String>()
        val countingDsl =
            DSL.using(
                dsl.configuration().derive(
                    DefaultExecuteListenerProvider(
                        object : DefaultExecuteListener() {
                            override fun executeStart(ctx: ExecuteContext) {
                                ctx.query()?.sql?.let(statements::add)
                            }
                        },
                    ),
                ),
            )
        val query = CompanyMergeQueryPersistenceAdapter(countingDsl, CompanyMembershipPersistenceAdapter(countingDsl))
        val view = query.findCase(fixture.reviewerAccountId, fixture.targetCompanyId, fixture.caseId) as CompanyMergeCaseView.Reviewer
        assertThat(view.members).isEmpty()
        assertThat(view.manualSettings).isNull()
        assertThat(view.case.reviewOpening).isNull()
        assertThat(statements).noneMatch {
            (it.contains("company_merge_member_decisions") && it.contains("source_account_id")) ||
                it.contains("company_merge_manual") ||
                it.contains("company_documents")
        }
    }

    private fun assertHiddenAfterChange(
        fixture: Fixture,
        actorAccountId: Long,
        beforeStatementContaining: String,
        change: () -> Int,
    ) {
        var changed = false
        val listener =
            object : DefaultExecuteListener() {
                override fun executeStart(ctx: ExecuteContext) {
                    if (!changed && ctx.query()?.sql?.contains(beforeStatementContaining) == true) {
                        assertThat(change()).isEqualTo(1)
                        changed = true
                    }
                }
            }
        val changingDsl = DSL.using(dsl.configuration().derive(DefaultExecuteListenerProvider(listener)))
        val query = CompanyMergeQueryPersistenceAdapter(changingDsl, CompanyMembershipPersistenceAdapter(changingDsl))
        val view = query.findCase(actorAccountId, fixture.targetCompanyId, fixture.caseId) as CompanyMergeCaseView.Reviewer

        assertThat(changed).isTrue()
        assertThat(view.members).hasSize(2)
        assertThat(view.members).allSatisfy { member ->
            assertThat(member.email).isNull()
            assertThat(member.googleVerifiedEmail).isNull()
        }
    }

    private fun insertCaseWithEmails(): Fixture {
        val fixture = insertCase(sourceMemberCount = 2)
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id, provider, subject, created_at, last_authenticated_at, last_verified_email, last_verified_email_at, updated_at)
            VALUES (?, 'GOOGLE', 'example-google', ?, ?, 'verified@example.com', ?, ?),
                   (?, 'NAVER', 'example-naver', ?, ?, 'naver@example.com', ?, ?)
            """.trimIndent(),
            fixture.firstSourceAccountId,
            NOW,
            NOW,
            NOW,
            NOW,
            fixture.secondSourceAccountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        return fixture
    }

    private fun countReviewerSelects(
        fixture: Fixture,
        expectedMemberCount: Int,
    ): Int {
        val selects = AtomicInteger()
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
                                selects.incrementAndGet()
                            }
                        }
                    },
                ),
            )
        val countingDsl = DSL.using(configuration)
        val countingQuery = CompanyMergeQueryPersistenceAdapter(countingDsl, CompanyMembershipPersistenceAdapter(countingDsl))

        val view = countingQuery.findCase(fixture.reviewerAccountId, fixture.targetCompanyId, fixture.caseId)

        assertThat(view).isInstanceOf(CompanyMergeCaseView.Reviewer::class.java)
        assertThat((view as CompanyMergeCaseView.Reviewer).members).hasSize(expectedMemberCount)
        assertThat(view.facts.confirmedActiveAdminCount).isEqualTo(1)
        return selects.get()
    }

    private fun insertCase(sourceMemberCount: Int): Fixture {
        val targetCompanyId = insertCompany("4100000001", "LEGACY", "기준 회사")
        val sourceCompanyId = insertCompany("4100000001", "UNVERIFIED", "검토 회사")
        val targetPosition = insertPosition(targetCompanyId, "CUSTOM", "관리자")
        val sourcePosition = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val reviewerAccountId = insertAccount("reviewer@example.com", "검토자")
        val reviewer =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    reviewerAccountId,
                    targetCompanyId,
                    targetPosition,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    NOW,
                    NOW,
                ),
            )
        val sources =
            (1..sourceMemberCount).map { index ->
                val accountId = insertAccount("source-$index@example.com", "source $index")
                val membership =
                    memberships.insert(
                        CompanyMembershipInsertCommand(
                            accountId,
                            sourceCompanyId,
                            sourcePosition,
                            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                            NOW,
                            NOW,
                        ),
                    )
                accountId to membership.id
            }
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES ('4100000001','VERIFIED',?,?,?,?)",
            targetCompanyId,
            sourceCompanyId,
            NOW,
            NOW,
        )
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,decision_due_at,review_requested_by_account_id,
                        review_requested_by_membership_id,review_request_message,review_requested_at,manual_settings_decision,
                        created_at,updated_at
                    ) VALUES ('4100000001','CROSS_COMPANY','REVIEW_PENDING',?,?,?,?,1,?,?,?,?,?,'SKIP',?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetCompanyId,
                    sourceCompanyId,
                    reviewerAccountId,
                    reviewer.id,
                    NOW.plusDays(7),
                    sources.first().first,
                    sources.first().second,
                    "합쳐 주세요",
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        sources.forEach { (accountId, membershipId) ->
            jdbc.update(
                """
                INSERT INTO company_merge_member_decisions(
                    case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,
                    source_position_id,source_position_type,source_position_name,decision,target_representative,
                    target_position_name,permission_preset,created_at,updated_at
                ) VALUES (?,?,?,?,?,?, 'CUSTOM','사원','PENDING',FALSE,'사원','VIEWER',?,?)
                """.trimIndent(),
                caseId,
                targetCompanyId,
                sourceCompanyId,
                membershipId,
                accountId,
                sourcePosition,
                NOW,
                NOW,
            )
        }
        return Fixture(
            caseId,
            targetCompanyId,
            sourceCompanyId,
            reviewerAccountId,
            sources.first().first,
            sources.getOrNull(1)?.first,
        )
    }

    private fun insertCompany(
        businessNumber: String,
        verificationStatus: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(
                    type, company_name, business_number, representative_name, verification_status
                ) VALUES ('CONSTRUCTION',?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
                "대표자".takeUnless { verificationStatus == "UNVERIFIED" },
                verificationStatus,
            ),
        )

    private fun insertPosition(
        companyId: Long,
        type: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                companyId,
                type,
                name,
            ),
        )

    private fun insertAccount(
        email: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,name,status) VALUES (?,?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
                name,
            ),
        )

    private data class Fixture(
        val caseId: Long,
        val targetCompanyId: Long,
        val sourceCompanyId: Long,
        val reviewerAccountId: Long,
        val firstSourceAccountId: Long,
        val secondSourceAccountId: Long?,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
