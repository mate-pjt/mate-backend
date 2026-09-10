package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ApproveCompanyMergeRepresentativesCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeRepresentativeApprovalState
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeRepresentativeEligibilityIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var queries: GetCompanyMergeCaseUseCase

    @Autowired private lateinit var reads: CompanyMergeQueryPort

    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var issuer: AccessTokenIssuerPort

    @Autowired private lateinit var sessions: AccountLoginSessionPort

    @Autowired private lateinit var clock: Clock

    @Autowired private lateinit var permissions: CurrentCompanyPermissionQueryUseCase
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @ParameterizedTest
    @CsvSource("PENDING,0", "APPROVED,0", "REJECTED,0", "PENDING,1", "APPROVED,1", "REJECTED,1")
    @DisplayName("같은 사업자번호의 다른 source 대표자는 모든 초안 상태에서 target 수와 승인 권한에 포함되지 않는다")
    fun approve_sourceRepresentativeDraft_doesNotAcquireTargetMembership(
        state: String,
        targetRepresentatives: Int,
    ) {
        val f = sourceRepresentativeCase()
        val approver = if (targetRepresentatives == 1) targetRepresentative(f) else null
        // 두 번째 source 후보로 실제 target 동의 기록도 마련해 source가 기존 기록을 덮어쓰지 못함을 확인한다.
        decide(f, f.sources.last().id, "APPROVED")
        if (state != "PENDING") decide(f, f.sources.first().id, state)
        if (approver != null) {
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(approver.accountId, f.target, f.caseId, fixtures.revision(f)),
            )
        }
        val facts = reviewerView(f).facts
        assertThat(facts.existingRepresentativeCount).isEqualTo(targetRepresentatives)
        assertThat(facts.actorRepresentative).isFalse()
        if (state == "APPROVED") {
            assertThat(facts.selectedRepresentativeMembershipIds).contains(f.sources.first().id)
        } else {
            assertThat(facts.selectedRepresentativeMembershipIds).doesNotContain(f.sources.first().id)
        }
        val source = f.sources.first()
        val own = queries.get(GetCompanyMergeCaseQuery(source.accountId, f.source, f.caseId))
        assertThat(own.actions.canApproveRepresentatives).isNotEqualTo(true)
        assertThat(own.actions.canReview).isNotEqualTo(true)
        assertThat(reads.findCase(source.accountId, f.target, f.caseId)).isNull()
        assertSourceOnly(f)
        val before = fixtures.snapshot()
        val approvalsBefore = approvalSnapshot()
        assertSourceApprovalForbiddenHttp(f)
        assertThat(fixtures.snapshot()).isEqualTo(before)
        assertThat(approvalSnapshot()).isEqualTo(approvalsBefore)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    @DisplayName("실제 target 대표자가 없거나 탈퇴했으면 source 과거 대표자의 추가 동의 없이 최종화한다")
    fun finalize_noActiveTargetRepresentative_acquiresMembershipAndAuthorityOnlyAfterFinalization(departed: Boolean) {
        val f = sourceRepresentativeCase()
        if (departed) {
            val former = targetRepresentative(f)
            mutations.leave(CompanyMembershipLeaveCommand(former.accountId, former.id, 1L))
            assertThat(memberships.findById(former.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT)
            val before = fixtures.snapshot()
            val error =
                assertThrows<MateException> {
                    review.approveRepresentatives(
                        ApproveCompanyMergeRepresentativesCommand(former.accountId, f.target, f.caseId, fixtures.revision(f)),
                    )
                }
            assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.REVIEW_FORBIDDEN)
            assertThat(fixtures.snapshot()).isEqualTo(before)
            assertThat(approvalSnapshot()).isEmpty()
        }
        decide(f, f.sources.first().id, "APPROVED")
        decide(f, f.sources.last().id, "REJECTED")
        assertSourceOnly(f)
        assertThat(reviewerView(f).facts.existingRepresentativeCount).isZero()
        val ready = queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId))
        assertThat(ready.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.NOT_REQUIRED)
        assertThat(ready.actions.canFinalize).isTrue()
        assertThat(approvalSnapshot()).isEmpty()
        val result = review.finalize(f.finalization(ready.revision))
        assertThat(result.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        f.sources.forEach { assertThat(memberships.findById(it.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT) }
        val joined = requireNotNull(memberships.findActiveByAccountId(f.sources.first().accountId))
        assertThat(joined.id).isNotEqualTo(f.sources.first().id)
        assertThat(joined.companyId).isEqualTo(f.target)
        assertThat(joined.positionType).isEqualTo(CompanyPositionType.REPRESENTATIVE)
        assertThat(joined.permissions.toSet()).isEqualTo(CompanyPermissionPresetRegistry.adminPermissions)
        val effective = permissions.getCurrentPermissions(CurrentCompanyPermissionQuery(joined.accountId, f.target))
        assertThat(effective.membershipId).isEqualTo(joined.id)
        assertThat(effective.permissions.toSet()).isEqualTo(CompanyPermissionPresetRegistry.adminPermissions)
        assertThat(memberships.findActiveByAccountId(f.sources.last().accountId)).isNull()
        val finalized = queries.get(GetCompanyMergeCaseQuery(joined.accountId, f.target, f.caseId))
        assertThat(reviewerView(f).facts.existingRepresentativeCount).isEqualTo(1)
        assertThat(finalized.actions.canApproveRepresentatives).isFalse()
        assertThat(finalized.actions.canReview).isFalse()
        // 완료된 사건은 다시 승인할 수 없다. 새 사건에서는 실제 가입된 대표자로서 승인한다.
        val next = nextCase(f)
        val pending = queries.get(GetCompanyMergeCaseQuery(joined.accountId, f.target, next.caseId))
        assertThat(pending.actions.canApproveRepresentatives).isTrue()
        val approved =
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(joined.accountId, f.target, next.caseId, pending.revision),
            )
        assertThat(approved.actions.representativeApprovalState).isEqualTo(CompanyMergeRepresentativeApprovalState.APPROVED)
        assertThat(
            jdbc.queryForObject(
                "SELECT approver_membership_id FROM company_merge_representative_approvals WHERE case_id=?",
                Long::class.java,
                next.caseId,
            ),
        ).isEqualTo(joined.id)
    }

    @Test
    fun `실제 target 대표자는 source의 과거 대표자도 새 후보로 승인해야 최종화할 수 있다`() {
        val f = sourceRepresentativeCase()
        val approver = targetRepresentative(f)
        decide(f, f.sources.first().id, "APPROVED")
        decide(f, f.sources.last().id, "REJECTED")
        val ready = queries.get(GetCompanyMergeCaseQuery(approver.accountId, f.target, f.caseId))
        assertThat(ready.actions.canApproveRepresentatives).isTrue()
        assertThat(ready.actions.canFinalize).isFalse()
        val before = fixtures.snapshot()
        val error = assertThrows<MateException> { review.finalize(f.finalization(ready.revision)) }
        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED)
        assertThat(fixtures.snapshot()).isEqualTo(before)
        val approved =
            review.approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(approver.accountId, f.target, f.caseId, ready.revision),
            )
        assertThat(review.finalize(f.finalization(approved.revision)).status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(reviewerView(f).facts.existingRepresentativeCount).isEqualTo(2)
    }

    private fun sourceRepresentativeCase(): AdminRetentionFixture {
        val f = fixtures.create(cross = true)
        // 문서 상세 파기 후에도 인증 이력이 남는 유효한 인증 회사 초기 상태다.
        jdbc.update(
            "UPDATE companies SET verification_status='VERIFIED',opening_date=DATE '2020-01-01'," +
                "verified_at=created_at,verification_evidence_purged_at=created_at WHERE id=?",
            f.target,
        )
        jdbc.update(
            "UPDATE business_identities SET verified_at=created_at,verification_evidence_purged_at=created_at WHERE " +
                "verified_company_id=?",
            f.target,
        )
        jdbc.update(
            "UPDATE company_merge_cases SET review_opened_at=review_requested_at, review_open_origin='SOURCE_REQUEST' WHERE id=?",
            f.caseId,
        )
        assertThat(f.source).isNotEqualTo(f.target)
        assertThat(
            jdbc.queryForList("SELECT DISTINCT business_number FROM companies WHERE id IN (?,?)", String::class.java, f.source, f.target),
        ).containsExactly("4900000001")
        jdbc.update("UPDATE company_positions SET type='REPRESENTATIVE', name='대표자' WHERE id=?", f.sources.first().positionId)
        jdbc.update(
            "UPDATE company_merge_member_decisions SET source_position_type='REPRESENTATIVE', source_position_name='대표자' WHERE case_id=?",
            f.caseId,
        )
        assertThat(memberships.findById(f.sources.first().id)?.positionType).isEqualTo(CompanyPositionType.REPRESENTATIVE)
        assertThat(
            memberships.findById(f.sources.first().id)?.permissions?.toSet(),
        ).isEqualTo(CompanyPermissionPresetRegistry.adminPermissions)
        return f
    }

    private fun targetRepresentative(f: AdminRetentionFixture) =
        fixtures.addAdmin(f).also {
            jdbc.update(
                "UPDATE company_memberships SET position_id=(SELECT id FROM company_positions WHERE company_id=? AND " +
                    "type='REPRESENTATIVE') WHERE id=?",
                f.target,
                it.id,
            )
        }

    private fun decide(
        f: AdminRetentionFixture,
        membershipId: Long,
        state: String,
    ) = review.decideMember(
        DecideCompanyMergeMemberCommand(
            f.reviewer.accountId,
            f.target,
            f.caseId,
            membershipId,
            fixtures.revision(f),
            if (state == "APPROVED") CompanyMergeMemberReviewDecision.APPROVE else CompanyMergeMemberReviewDecision.REJECT,
            if (state == "APPROVED") CompanyMergeMemberDraftCommand(true, null, null, CompanyPermissionPreset.ADMIN, emptyList()) else null,
        ),
    )

    private fun reviewerView(f: AdminRetentionFixture) =
        reads.findCase(f.reviewer.accountId, f.target, f.caseId) as CompanyMergeCaseView.Reviewer

    private fun assertSourceOnly(f: AdminRetentionFixture) {
        val source = requireNotNull(memberships.findActiveByAccountId(f.sources.first().accountId))
        assertThat(source.companyId).isEqualTo(f.source)
        val denied =
            assertThrows<MateException> {
                permissions.getCurrentPermissions(CurrentCompanyPermissionQuery(source.accountId, f.target))
            }
        assertThat(denied.errorCode.code).isEqualTo("CM005")
        assertThat(source.positionType).isEqualTo(CompanyPositionType.REPRESENTATIVE)
        assertThat(source.permissions.toSet()).isEqualTo(CompanyPermissionPresetRegistry.adminPermissions)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE account_id=? AND company_id=?",
                Int::class.java,
                source.accountId,
                f.target,
            ),
        ).isZero()
    }

    private fun approvalSnapshot() =
        jdbc.queryForList("SELECT row_to_json(t)::text FROM company_merge_representative_approvals t ORDER BY case_id", String::class.java)

    private fun assertSourceApprovalForbiddenHttp(f: AdminRetentionFixture) {
        val accessToken = token(f.sources.first().accountId)
        mvc
            .perform(
                post("/api/v1/companies/${f.target}/merge-cases/${f.caseId}/representative-approval")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedRevision":${fixtures.revision(f)}}"""),
            ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value(CompanyMergeErrorCode.REVIEW_FORBIDDEN.code))
    }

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

    /**
     * 최종화된 회사에 다음 미인증 회사가 신청한 사건을 마련한다.
     * 준비 시각은 실제 서비스에 주입된 Clock에서 한 번 얻어 공유하며 DB와의 시각 차이로 순서가 뒤집히지 않게 한다.
     * PostgreSQL 저장 시 미래로 반올림되지 않도록 마이크로초 아래 정밀도는 버린다.
     * 검토자의 새 회사 구성원 편입 승인은 실제 use case로 처리해 새 사건의 대표자 승인 흐름을 검증할 수 있게 한다.
     *
     * @param f 최종화된 대상 회사와 검토자 정보를 가진 기존 사건의 테스트 데이터
     * @return 새 원본 회사와 구성원이 연결되고 해당 구성원의 편입이 승인된 다음 사건의 테스트 데이터
     */
    private fun nextCase(f: AdminRetentionFixture): AdminRetentionFixture {
        val now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)
        val source =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,verification_status) VALUES " +
                        "('CONSTRUCTION','다음 원본','4900000001','UNVERIFIED') RETURNING id",
                    Long::class.java,
                ),
            )
        jdbc.update("UPDATE business_identities SET unverified_company_id=? WHERE verified_company_id=?", source, f.target)
        val position =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','직원') RETURNING id",
                    Long::class.java,
                    source,
                ),
            )
        val account =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES ('next-source@example.com','ACTIVE') RETURNING id",
                    Long::class.java,
                ),
            )
        val membership =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    account,
                    source,
                    position,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    now,
                    now,
                ),
            )
        val case =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO " +
                        "company_merge_cases(business_number,type,status,verified_company_id,source_company_id," +
                        "initiated_by_account_id,initiator_membership_id," +
                        "review_requested_by_account_id,review_requested_by_membership_id,review_requested_at," +
                        "manual_settings_decision,created_at,updated_at,decision_due_at) " +
                        "VALUES " +
                        "('4900000001','CROSS_COMPANY','REVIEW_PENDING',?,?,?,?,?,?,?,'SKIP'," +
                        "?,?,?) RETURNING id",
                    Long::class.java,
                    f.target,
                    source,
                    f.reviewer.accountId,
                    f.reviewer.id,
                    account,
                    membership.id,
                    now,
                    now,
                    now,
                    now.plusDays(30),
                ),
            )
        jdbc.update(
            "INSERT INTO " +
                "company_merge_member_decisions(case_id,verified_company_id,source_company_id,source_membership_id," +
                "source_account_id,source_position_id,source_position_type,source_position_name,decision,created_at,updated_at) " +
                "VALUES (?,?,?,?,?,?,'CUSTOM','직원','PENDING',?,?)",
            case,
            f.target,
            source,
            membership.id,
            account,
            position,
            now,
            now,
        )
        jdbc.update(
            "UPDATE company_merge_cases SET review_opened_at=review_requested_at, review_open_origin='SOURCE_REQUEST' WHERE id=?",
            case,
        )
        val next = f.copy(caseId = case, source = source, sources = listOf(membership))
        decide(next, membership.id, "APPROVED")
        return next
    }
}
