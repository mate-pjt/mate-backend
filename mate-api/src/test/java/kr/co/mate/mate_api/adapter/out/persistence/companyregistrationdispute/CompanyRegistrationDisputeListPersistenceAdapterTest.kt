package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyRegistrationDisputeListPersistenceAdapterTest {
    @Autowired private lateinit var queryPort: CompanyRegistrationDisputeListQueryPort

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `처리 필요 목록은 접수와 기한 순으로 정렬하고 요청 없는 만료 사건을 제외한다`() {
        val appeal = insertAppealFixture(1, NOW.minusDays(3))
        val firstOverdue = insertReviewPendingFixture(2, NOW.minusDays(2), requested = true)
        val secondOverdue = insertReviewPendingFixture(3, NOW.minusDays(2), requested = true)
        insertReviewPendingFixture(4, NOW.minusDays(4), requested = false)

        val page = find(CompanyRegistrationDisputeListScope.ACTION_REQUIRED, page = 0, size = 2)

        assertThat(page.totalElements).isEqualTo(3)
        assertThat(page.items.map { it.caseId }).containsExactly(appeal, firstOverdue)
        assertThat(page.items.map { it.actionRequiredAt?.toInstant() })
            .containsExactly(NOW.minusDays(3).toInstant(), NOW.minusDays(2).toInstant())
        assertThat(find(CompanyRegistrationDisputeListScope.ACTION_REQUIRED, page = 1, size = 2).items.map { it.caseId })
            .containsExactly(secondOverdue)
    }

    @Test
    fun `응답 기한은 직전에는 제외하고 정확히 같은 시각부터 reason filter에 포함한다`() {
        val caseId = insertReviewPendingFixture(1, NOW, requested = true)

        assertThat(
            find(
                CompanyRegistrationDisputeListScope.ACTION_REQUIRED,
                asOf = NOW.minusNanos(1_000),
                reason = CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
            ).items,
        ).isEmpty()
        assertThat(
            find(
                CompanyRegistrationDisputeListScope.ACTION_REQUIRED,
                asOf = NOW,
                reason = CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
            ).items.map { it.caseId },
        ).containsExactly(caseId)
    }

    @Test
    fun `완료 목록은 최신 KEEP terminal만 포함하고 REQUIRE와 terminal 불일치를 제외한다`() {
        val kept = insertCleanupFixture(1, "CLEANUP_PENDING")
        insertDecision(kept, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY, 1, 2, NOW.minusHours(3))

        val reviewRequired = insertReviewPendingFixture(2, NOW.plusDays(7), requested = true, revision = 3)
        insertDecision(reviewRequired, CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY, 1, 2, NOW.minusHours(4))
        insertDecision(reviewRequired, CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW, 2, 3, NOW.minusHours(2))

        val nonTerminalCancel = insertAppealFixture(3, NOW.minusDays(1), revision = 2)
        insertDecision(
            nonTerminalCancel,
            CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE,
            1,
            2,
            NOW.minusHours(1),
        )

        val completed = find(CompanyRegistrationDisputeListScope.COMPLETED)

        assertThat(completed.items.map { it.caseId }).containsExactly(kept)
        assertThat(completed.items.single().latestDecision).isEqualTo(CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY)
        assertThat(completed.items.single().actionRequiredAt).isNull()
    }

    @Test
    fun `최신 REQUIRE 판정은 새 기한 전 두 목록에서 제외되고 기한에 응답 지연으로 재노출된다`() {
        val newDueAt = NOW.plusDays(7)
        val caseId = insertReviewPendingFixture(1, newDueAt, requested = true, revision = 3)
        insertDecision(
            caseId,
            CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW,
            expectedRevision = 2,
            resultRevision = 3,
            decidedAt = NOW,
        )

        assertThat(find(CompanyRegistrationDisputeListScope.ACTION_REQUIRED, asOf = newDueAt.minusNanos(1_000)).items).isEmpty()
        assertThat(find(CompanyRegistrationDisputeListScope.COMPLETED, asOf = newDueAt.minusNanos(1_000)).items).isEmpty()

        val reopened = find(CompanyRegistrationDisputeListScope.ACTION_REQUIRED, asOf = newDueAt)
        assertThat(reopened.items.map { it.caseId }).containsExactly(caseId)
        assertThat(reopened.items.single().reviewReason)
            .isEqualTo(CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE)
        assertThat(reopened.items.single().actionRequiredAt).isEqualTo(newDueAt)
        assertThat(find(CompanyRegistrationDisputeListScope.COMPLETED, asOf = newDueAt).items).isEmpty()
    }

    @Test
    fun `늦은 제안의 응답 대기는 초기 기한이 지나도 운영 지연이 아니며 개시 후에는 원래 기한을 사용한다`() {
        val id = insertReviewPendingFixture(1, NOW.minusDays(1), requested = false)
        jdbc.update(
            "UPDATE company_merge_cases SET proposed_by_account_id=initiated_by_account_id,proposed_by_membership_id=initiator_membership_id,proposed_at=?,proposal_response_due_at=? WHERE id=?",
            NOW.minusDays(2),
            NOW.plusDays(5),
            id,
        )
        val waiting = find(CompanyRegistrationDisputeListScope.ACTION_REQUIRED)
        assertThat(waiting.items).isEmpty()
        assertThat(waiting.totalElements).isZero()
        jdbc.update(
            "UPDATE company_merge_cases SET review_open_origin='TARGET_PROPOSAL_TIMEOUT',review_opened_at=proposal_response_due_at WHERE id=?",
            id,
        )
        val opened = find(CompanyRegistrationDisputeListScope.ACTION_REQUIRED, asOf = NOW.plusDays(5))
        assertThat(opened.items.map { it.caseId }).containsExactly(id)
        assertThat(opened.totalElements).isEqualTo(1L)
        assertThat(
            opened.items
                .single()
                .actionRequiredAt
                ?.toInstant(),
        ).isEqualTo(NOW.minusDays(1).toInstant())
    }

    private fun find(
        scope: CompanyRegistrationDisputeListScope,
        page: Int = 0,
        size: Int = 20,
        asOf: OffsetDateTime = NOW,
        reason: CompanyRegistrationDisputeReviewReason? = null,
    ) = queryPort.findPage(CompanyRegistrationDisputePageQuery(scope, reason, page, size, asOf))

    private fun insertAppealFixture(
        seed: Int,
        appealedAt: OffsetDateTime,
        revision: Long = 1,
    ): Long {
        val fixture = baseFixture(seed)
        return insertCase(
            fixture,
            status = "APPEAL_SUBMITTED",
            revision = revision,
            decisionDueAt = NOW.minusDays(7),
            reviewRequestedAt = NOW.minusDays(6),
            rejectedAt = NOW.minusDays(4),
            appealDueAt = NOW.plusDays(1),
            appealSubmittedAt = appealedAt,
        )
    }

    private fun insertReviewPendingFixture(
        seed: Int,
        decisionDueAt: OffsetDateTime,
        requested: Boolean,
        revision: Long = 1,
    ): Long {
        val fixture = baseFixture(seed)
        return insertCase(
            fixture,
            status = "REVIEW_PENDING",
            revision = revision,
            decisionDueAt = decisionDueAt,
            reviewRequestedAt = NOW.minusDays(3).takeIf { requested },
        )
    }

    private fun insertCleanupFixture(
        seed: Int,
        status: String,
    ): Long {
        val fixture = baseFixture(seed)
        return insertCase(
            fixture,
            status = status,
            revision = 2,
            decisionDueAt = NOW.minusDays(7),
            cleanupStartedAt = NOW.minusHours(4),
            cleanupCompletedAt = NOW.minusHours(3).takeIf { status == "CLEANUP_COMPLETED" },
        )
    }

    private fun insertCase(
        fixture: Fixture,
        status: String,
        revision: Long,
        decisionDueAt: OffsetDateTime,
        reviewRequestedAt: OffsetDateTime? = null,
        rejectedAt: OffsetDateTime? = null,
        appealDueAt: OffsetDateTime? = null,
        appealSubmittedAt: OffsetDateTime? = null,
        cleanupStartedAt: OffsetDateTime? = null,
        cleanupCompletedAt: OffsetDateTime? = null,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_merge_cases(
                    business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                    initiator_membership_id,revision,decision_due_at,
                    review_requested_by_account_id,review_requested_by_membership_id,review_request_message,review_requested_at,
                    manual_settings_decision,rejected_by_account_id,rejection_reason,rejected_at,appeal_due_at,
                    appeal_submitted_by_account_id,appeal_submitted_at,cleanup_started_at,cleanup_completed_at,created_at,updated_at
                ) VALUES (
                    ?,'CROSS_COMPANY',?,?,?,?,?,?,?,
                    ?,?,?,?, 'SKIP', ?,?,?,?, ?,?,?,?, ?,?
                ) RETURNING id
                """.trimIndent(),
                Long::class.java,
                fixture.businessNumber,
                status,
                fixture.verifiedCompanyId,
                fixture.sourceCompanyId,
                fixture.initiatorAccountId,
                fixture.initiatorMembershipId,
                revision,
                decisionDueAt,
                fixture.sourceAccountId.takeIf { reviewRequestedAt != null },
                fixture.sourceMembershipId.takeIf { reviewRequestedAt != null },
                "검토 요청".takeIf { reviewRequestedAt != null },
                reviewRequestedAt,
                fixture.initiatorAccountId.takeIf { rejectedAt != null },
                "거절 사유".takeIf { rejectedAt != null },
                rejectedAt,
                appealDueAt,
                fixture.sourceAccountId.takeIf { appealSubmittedAt != null },
                appealSubmittedAt,
                cleanupStartedAt,
                cleanupCompletedAt,
                NOW.minusDays(10),
                NOW.minusHours(1),
            ),
        )

    private fun insertDecision(
        caseId: Long,
        decision: CompanyRegistrationDisputeDecision,
        expectedRevision: Long,
        resultRevision: Long,
        decidedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_registration_dispute_decisions(
                case_id,review_reason,decision,expected_revision,result_revision,idempotency_key,request_digest,
                actor_principal,decision_reason,user_response,decided_at
            ) VALUES (?, 'APPEAL_SUBMITTED', ?, ?, ?, ?, ?, ?, '운영 판정 사유', '사용자 답변', ?)
            """.trimIndent(),
            caseId,
            decision.name,
            expectedRevision,
            resultRevision,
            UUID.randomUUID(),
            "a".repeat(64),
            "operator-$caseId-$resultRevision",
            decidedAt,
        )
    }

    private fun baseFixture(seed: Int): Fixture {
        val businessNumber = (100_000_0000L + seed).toString()
        val verifiedCompanyId = insertCompany(businessNumber, "LEGACY", "인증 회사 $seed")
        val sourceCompanyId = insertCompany(businessNumber, "UNVERIFIED", "원본 회사 $seed")
        val verifiedPositionId = insertPosition(verifiedCompanyId, "REPRESENTATIVE", "대표자")
        val sourcePositionId = insertPosition(sourceCompanyId, "CUSTOM", "사원")
        val initiatorAccountId = insertAccount("initiator-$seed@example.com", "등록자 $seed")
        val sourceAccountId = insertAccount("source-$seed@example.com", "원본 $seed")
        val initiatorMembership = insertMembership(initiatorAccountId, verifiedCompanyId, verifiedPositionId)
        val sourceMembership = insertMembership(sourceAccountId, sourceCompanyId, sourcePositionId)
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,?,?,?)",
            businessNumber,
            verifiedCompanyId,
            sourceCompanyId,
            NOW.minusDays(10),
            NOW.minusDays(10),
        )
        return Fixture(
            businessNumber,
            verifiedCompanyId,
            sourceCompanyId,
            initiatorAccountId,
            initiatorMembership.id,
            sourceAccountId,
            sourceMembership.id,
        )
    }

    private fun insertCompany(
        businessNumber: String,
        verificationStatus: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION',?,?,'대표자',?) RETURNING id",
                Long::class.java,
                name,
                businessNumber,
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

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        positionId: Long,
    ) = memberships.insert(
        CompanyMembershipInsertCommand(
            accountId,
            companyId,
            positionId,
            CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
            NOW.minusDays(10),
            NOW.minusDays(10),
        ),
    )

    private data class Fixture(
        val businessNumber: String,
        val verifiedCompanyId: Long,
        val sourceCompanyId: Long,
        val initiatorAccountId: Long,
        val initiatorMembershipId: Long,
        val sourceAccountId: Long,
        val sourceMembershipId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
    }
}
