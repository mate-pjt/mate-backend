package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.web.companymerge.CompanyMergeController
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeManualSettingsCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FinalizeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPermissionReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalExceptionHandler
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeAdminRetentionIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var queries: GetCompanyMergeCaseUseCase

    @Autowired private lateinit var team: CompanyTeamMemberQueryUseCase

    @Autowired private lateinit var persistence: CompanyMergeCommandPersistencePort

    @Autowired private lateinit var controller: CompanyMergeController

    @Autowired private lateinit var handler: GlobalExceptionHandler
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @ParameterizedTest
    @ValueSource(strings = ["PENDING", "APPROVED", "REJECTED"])
    fun `정상 검토 중 유일한 관리자 축소는 결정 초안과 무관하게 저장 전에 차단한다`(decision: String) {
        val f = fixtures.create()
        if (decision != "PENDING") fixtures.decide(f, CompanyPermissionPreset.ADMIN.takeIf { decision == "APPROVED" })
        assertThat(AopUtils.isAopProxy(mutations)).isTrue()
        assertThat(AopUtils.isAopProxy(persistence)).isTrue()
        val before = fixtures.snapshot()
        assertCm006 { mutations.selfDemote(f.demotion()) }
        assertThat(fixtures.snapshot()).isEqualTo(before)
        val capabilities = team.get(CompanyTeamMemberDetailQuery(f.reviewer.accountId, f.target, f.reviewer.id)).capabilities
        assertThat(capabilities.canSelfDemote).isFalse()
        assertThat(capabilities.canLeave).isFalse()
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(strings = ["ADMIN", "VIEWER", "AGENT", "REJECTED", "VIEWER_ALL"])
    fun `정상 최종화는 승인 후 실제 권한 집합에 따라 관리자를 반영한다`(choice: String) {
        val f = fixtures.create()
        val extras =
            if (choice ==
                "VIEWER_ALL"
            ) {
                CompanyPermissionPresetRegistry.adminPermissions - CompanyPermissionPresetRegistry.viewerPermissions
            } else {
                emptySet()
            }
        val preset =
            when (choice) {
                "REJECTED" -> null
                "VIEWER_ALL" -> CompanyPermissionPreset.VIEWER
                else -> CompanyPermissionPreset.valueOf(choice)
            }
        fixtures.decide(f, preset, extras)
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
        val command = f.finalization(fixtures.revision(f))
        val result = review.finalize(command)
        val adminAdded = choice == "ADMIN" || choice == "VIEWER_ALL"
        assertThat(result.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(result.actions.canFinalize).isFalse()
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(if (adminAdded) 2 else 1)
        assertThat(memberships.findById(f.sources.last().id)?.status).isEqualTo(CompanyMembershipStatus.REMOVED)
        if (adminAdded) {
            mutations.selfDemote(f.demotion())
            assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
        } else {
            assertCm006 { mutations.selfDemote(f.demotion()) }
        }
        val beforeReplay = fixtures.snapshot()
        assertThat(review.finalize(command).revision).isEqualTo(result.revision)
        assertThat(fixtures.snapshot()).isEqualTo(beforeReplay)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `구성원 검토 중 기존 구성원이 나가면 검토 대상에서 빠지고 남은 검토를 끝낼 수 있다`(decided: Boolean) {
        val f = fixtures.create()
        if (decided) fixtures.decide(f, CompanyPermissionPreset.ADMIN, setOf())
        val leaver = f.sources.first()
        val staying = f.sources.last()
        val revision = fixtures.revision(f)
        assertThat(team.get(CompanyTeamMemberDetailQuery(leaver.accountId, f.target, leaver.id)).capabilities.canLeave).isTrue()
        assertThat(team.get(CompanyTeamMemberDetailQuery(leaver.accountId, f.target, staying.id)).capabilities.canLeave).isFalse()

        val left = mutations.leave(CompanyMembershipLeaveCommand(leaver.accountId, leaver.id, 1L))

        assertThat(left.status).isEqualTo(CompanyMembershipStatus.LEFT)
        assertThat(fixtures.revision(f)).isGreaterThan(revision)
        if (!decided) {
            review.decideMember(
                DecideCompanyMergeMemberCommand(
                    f.reviewer.accountId,
                    f.target,
                    f.caseId,
                    staying.id,
                    fixtures.revision(f),
                    CompanyMergeMemberReviewDecision.REJECT,
                    null,
                ),
            )
        }
        assertThat(review.finalize(f.finalization(fixtures.revision(f))).status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(memberships.findById(leaver.id)?.status).isEqualTo(CompanyMembershipStatus.LEFT)
        assertThat(memberships.findById(staying.id)?.status).isEqualTo(CompanyMembershipStatus.REMOVED)
    }

    @Test
    fun `구성원 검토 중 최초 인증자가 내보낸 구성원도 검토 대상에서 빠지고 남은 검토를 끝낼 수 있다`() {
        val f = fixtures.create()
        val removed = f.sources.first()
        val staying = f.sources.last()
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        // 관리자를 내보내려면 상대의 승인이 필요하므로 바로 내보낼 수 있는 일반 구성원으로 바꾼다.
        memberships.replacePermissions(CompanyMembershipPermissionReplaceCommand(removed.id, 1L, viewer, OffsetDateTime.now()))
        val revision = fixtures.revision(f)

        val result = mutations.remove(CompanyMembershipRemoveCommand(f.reviewer.accountId, removed.id, 2L))

        assertThat(result.status).isEqualTo(CompanyMembershipStatus.REMOVED)
        assertThat(fixtures.revision(f)).isGreaterThan(revision)
        review.decideMember(
            DecideCompanyMergeMemberCommand(
                f.reviewer.accountId,
                f.target,
                f.caseId,
                staying.id,
                fixtures.revision(f),
                CompanyMergeMemberReviewDecision.REJECT,
                null,
            ),
        )
        assertThat(review.finalize(f.finalization(fixtures.revision(f))).status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
    }

    @Test
    fun `검토 중 새로 가입한 관리자가 마지막 관리자이면 나갈 수 없다고 표시하고 실제 요청도 거절한다`() {
        val f = fixtures.create()
        val joined = fixtures.addAdmin(f)
        val query = CompanyTeamMemberDetailQuery(joined.accountId, f.target, joined.id)
        assertThat(team.get(query).capabilities.canLeave).isTrue()

        mutations.selfDemote(f.demotion())

        assertThat(team.get(query).capabilities.canLeave).isFalse()
        assertCm006 { mutations.leave(CompanyMembershipLeaveCommand(joined.accountId, joined.id, 1L)) }
    }

    @Test
    fun `구성원 검토 중에도 기존 구성원의 다른 회사 변경은 계속 막는다`() {
        val f = fixtures.create()
        val member = f.sources.first()
        val before = fixtures.snapshot()

        val error =
            assertThrows<MateException> {
                mutations.selfDemote(
                    CompanyMembershipSelfDemotionCommand(
                        member.accountId,
                        member.id,
                        1L,
                        CompanyPermissionPresetRegistry.viewerPermissions.map { it.name },
                    ),
                )
            }

        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        assertThat(fixtures.snapshot()).isEqualTo(before)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `최초 인증자는 다른 관리자가 있든 없든 구성원 검토를 끝내기 전에는 나갈 수 없다`(hasOtherAdmin: Boolean) {
        val f = fixtures.create()
        if (hasOtherAdmin) fixtures.addAdmin(f)
        val query = CompanyTeamMemberDetailQuery(f.reviewer.accountId, f.target, f.reviewer.id)
        val before = fixtures.snapshot()

        val error =
            assertThrows<MateException> {
                mutations.leave(CompanyMembershipLeaveCommand(f.reviewer.accountId, f.reviewer.id, 1L))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        assertThat(fixtures.snapshot()).isEqualTo(before)
        assertThat(team.get(query).capabilities.canLeave).isFalse()

        fixtures.decide(f, CompanyPermissionPreset.ADMIN)
        review.finalize(f.finalization(fixtures.revision(f)))

        assertThat(team.get(query).capabilities.canLeave).isTrue()
    }

    @Test
    fun `snapshot 밖 정상 가입 관리자가 있으면 검토 중에도 자기 축소를 허용한다`() {
        val f = fixtures.create()
        fixtures.addAdmin(f)
        val capabilities = team.get(CompanyTeamMemberDetailQuery(f.reviewer.accountId, f.target, f.reviewer.id)).capabilities
        assertThat(capabilities.canSelfDemote).isTrue()
        mutations.selfDemote(f.demotion())
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
    }

    @ParameterizedTest
    @CsvSource(
        "false,VIEWER",
        "true,VIEWER",
        "false,AGENT",
        "true,AGENT",
        "false,REJECTED",
        "true,REJECTED",
        "false,VIEWER_NEAR",
        "true,VIEWER_NEAR",
    )
    fun `이미 손상된 관리자 상태의 최종화는 CM006으로 전체 변경을 rollback한다`(
        cross: Boolean,
        choice: String,
    ) {
        val f = fixtures.create(cross)
        val preset =
            when (choice) {
                "REJECTED" -> null
                "VIEWER_NEAR" -> CompanyPermissionPreset.VIEWER
                else -> CompanyPermissionPreset.valueOf(choice)
            }
        // 최소 조회 권한을 유지하면서 비조회 leaf 하나만 빼 전체 집합의 바로 아래 경계를 만든다.
        val extras =
            if (choice == "VIEWER_NEAR") {
                CompanyPermissionPresetRegistry.adminPermissions - CompanyPermissionPresetRegistry.viewerPermissions -
                    CompanyPermission.COMPANY_APPEAL_SUBMIT
            } else {
                emptySet()
            }
        if (choice == "VIEWER_NEAR") {
            assertThat(CompanyPermissionPresetRegistry.viewerPermissions + extras)
                .containsExactlyInAnyOrderElementsOf(CompanyPermission.entries.toSet() - CompanyPermission.COMPANY_APPEAL_SUBMIT)
        }
        fixtures.decide(f, preset, extras)
        if (cross) fixtures.prepareCrossSideEffects(f)
        assertThat(queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId)).actions.canFinalize).isTrue()
        // 정상 API로는 불가능해진 과거 손상 상태만 SQL로 구성한다. 검토 초안은 ADMIN일 때 실제 use case로 저장했다.
        fixtures.damageReviewerPermissions(f)
        assertThat(queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId)).actions.canFinalize).isFalse()
        val before = fixtures.snapshot()
        assertCm006 { review.finalize(f.finalization(fixtures.revision(f))) }
        assertThat(fixtures.snapshot()).isEqualTo(before)
        assertThat(memberships.countActiveAdmins(f.target)).isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_positions WHERE name='승인 새 직급'", Int::class.java)).isZero()
    }

    @ParameterizedTest
    @CsvSource("false,ADMIN", "true,ADMIN", "false,VIEWER", "true,VIEWER")
    fun `이미 손상된 시작자라도 사전 저장한 유효 ADMIN 승인안으로 최종화할 수 있다`(
        cross: Boolean,
        preset: CompanyPermissionPreset,
    ) {
        val f = fixtures.create(cross)
        val extras = CompanyPermissionPresetRegistry.adminPermissions - CompanyPermissionPresetRegistry.permissionsFor(preset).toSet()
        fixtures.decide(f, preset, extras)
        fixtures.damageReviewerPermissions(f)
        assertThat(memberships.countActiveAdmins(f.target)).isZero()
        assertThat(queries.get(GetCompanyMergeCaseQuery(f.reviewer.accountId, f.target, f.caseId)).actions.canFinalize).isTrue()
        val result = review.finalize(f.finalization(fixtures.revision(f)))
        assertThat(result.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
        if (cross) {
            assertThat(memberships.countActiveAdmins(f.source)).isZero()
            assertThat(
                jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM companies WHERE id=?", Boolean::class.java, f.source),
            ).isTrue()
        }
    }

    @Test
    fun `stale 최종화 revision은 변경 없이 충돌하고 최신 revision은 완료된다`() {
        val f = fixtures.create()
        fixtures.decide(f, CompanyPermissionPreset.ADMIN)
        val before = fixtures.snapshot()
        val error = assertThrows<MateException> { review.finalize(f.finalization(1L)) }
        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.REVISION_CONFLICT)
        assertThat(fixtures.snapshot()).isEqualTo(before)
        assertThat(review.finalize(f.finalization(fixtures.revision(f))).status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
    }

    @Test
    fun `실제 controller와 use case의 최종화 CM006은 HTTP 409이며 DB도 rollback된다`() {
        val f = fixtures.create()
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        fixtures.damageReviewerPermissions(f)
        val before = fixtures.snapshot()
        // 인증 필터 검증이 아니라 실제 MVC binding·controller·handler와 use case transaction을 연결한다.
        val mvc =
            MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(handler)
                .setCustomArgumentResolvers(AuthenticationPrincipalArgumentResolver())
                .build()
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(
                AccountPrincipal(f.reviewer.accountId, UUID.randomUUID()),
                null,
                emptyList(),
            )
        try {
            mvc
                .perform(
                    post("/api/v1/companies/${f.target}/merge-cases/${f.caseId}/finalization")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""{"expectedRevision":${fixtures.revision(f)}}"""),
                ).andExpect(status().isConflict)
                .andExpect(jsonPath("$.code").value("CM006"))
        } finally {
            SecurityContextHolder.clearContext()
        }
        assertThat(fixtures.snapshot()).isEqualTo(before)
    }

    private fun assertCm006(action: () -> Unit) {
        val error = assertThrows<MateException>(action)
        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(error.errorCode.httpStatus.value()).isEqualTo(409)
    }
}

/** 실제 행동 전 초기 DB 상태만 만들며 결정·최종화·축소는 호출자가 Spring use case로 실행한다. */
internal class AdminRetentionFixtures(
    private val jdbc: JdbcTemplate,
    private val memberships: CompanyMembershipPort,
    private val review: ReviewCompanyMergeUseCase,
) {
    fun create(cross: Boolean = false): AdminRetentionFixture {
        val target = company("LEGACY")
        val source = if (cross) company("UNVERIFIED") else target
        position(target, "REPRESENTATIVE", "대표자")
        val targetPosition = position(target, "CUSTOM", "인증 관리자")
        val sourcePosition = position(source, "CUSTOM", "기존 직급")
        val reviewer = member(target, targetPosition, "reviewer@example.com")
        val sources = (1..2).map { member(source, sourcePosition, "source-$it@example.com") }
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) " +
                "VALUES ('4900000001','VERIFIED',?,?,?,?)",
            target,
            source.takeIf { cross },
            NOW,
            NOW,
        )
        val requester = if (cross) sources.first() else reviewer
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id," +
                        "initiated_by_account_id,initiator_membership_id,decision_due_at,review_requested_by_account_id," +
                        "review_requested_by_membership_id,review_requested_at,manual_settings_decision,created_at,updated_at) " +
                        "VALUES ('4900000001',?,'REVIEW_PENDING',?,?,?,?,?,?,?,?,?,?,?) RETURNING id",
                    Long::class.java,
                    if (cross) "CROSS_COMPANY" else "IN_PLACE_MEMBER_REVIEW",
                    target,
                    source,
                    reviewer.accountId,
                    reviewer.id,
                    NOW.plusDays(30).takeIf { cross },
                    requester.accountId,
                    requester.id,
                    NOW,
                    if (cross) "SKIP" else "NOT_APPLICABLE",
                    NOW,
                    NOW,
                ),
            )
        sources.forEach {
            jdbc.update(
                "INSERT INTO company_merge_member_decisions(case_id,verified_company_id,source_company_id,source_membership_id," +
                    "source_account_id,source_position_id,source_position_type,source_position_name,decision,created_at,updated_at) " +
                    "VALUES (?,?,?,?,?,?,'CUSTOM','기존 직급','PENDING',?,?)",
                caseId,
                target,
                source,
                it.id,
                it.accountId,
                sourcePosition,
                NOW,
                NOW,
            )
        }
        return AdminRetentionFixture(caseId, target, source, targetPosition, reviewer, sources)
    }

    fun decide(
        f: AdminRetentionFixture,
        preset: CompanyPermissionPreset?,
        extras: Set<CompanyPermission> = emptySet(),
    ) {
        f.sources.forEachIndexed { index, source ->
            val approve = index == 0 && preset != null
            review.decideMember(
                DecideCompanyMergeMemberCommand(
                    f.reviewer.accountId,
                    f.target,
                    f.caseId,
                    source.id,
                    revision(f),
                    if (approve) CompanyMergeMemberReviewDecision.APPROVE else CompanyMergeMemberReviewDecision.REJECT,
                    if (approve) CompanyMergeMemberDraftCommand(false, null, "승인 새 직급", preset, extras.map { it.name }) else null,
                ),
            )
        }
    }

    fun revision(f: AdminRetentionFixture): Long =
        requireNotNull(jdbc.queryForObject("SELECT revision FROM company_merge_cases WHERE id=?", Long::class.java, f.caseId))

    fun addAdmin(f: AdminRetentionFixture): CompanyMembershipRecord = member(f.target, f.targetPosition, "joined-admin@example.com")

    fun damageReviewerPermissions(f: AdminRetentionFixture) {
        jdbc.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=? AND permission_code NOT IN (?,?,?)",
            f.reviewer.id,
            "COMPANY_INFORMATION_VIEW",
            "COMPANY_MEMBER_LIST_VIEW",
            "COMPANY_MERGE_REVIEW",
        )
    }

    fun prepareCrossSideEffects(f: AdminRetentionFixture) {
        review.decideManualSettings(
            DecideCompanyMergeManualSettingsCommand(
                f.reviewer.accountId,
                f.target,
                f.caseId,
                revision(f),
                CompanyMergeManualSettingsDecision.TRANSFER,
            ),
        )
        jdbc.update("UPDATE companies SET preferred_bid_notice_amount_range='ANY' WHERE id=?", f.source)
        jdbc.update(
            "INSERT INTO company_membership_invitations(company_id,invited_email,invitee_display_name,invited_by_account_id," +
                "representative,requested_position_id,status,token_digest,expires_at,created_at,updated_at) " +
                "VALUES (?,'invitee@example.com','초대 대상',?,FALSE,?,'PENDING',?,?,?,?)",
            f.source,
            f.sources.first().accountId,
            f.sources.first().positionId,
            "a".repeat(64),
            NOW.plusDays(30),
            NOW,
            NOW,
        )
    }

    /** 변경 대상 행의 모든 column을 비교한다. PostgreSQL sequence 값은 rollback 대상이 아니므로 포함하지 않는다. */
    fun snapshot(): Map<String, List<String>> =
        listOf(
            "companies",
            "business_identities",
            "company_positions",
            "company_memberships",
            "company_membership_permissions",
            "company_merge_cases",
            "company_merge_member_decisions",
            "company_merge_member_decision_extra_permissions",
            "company_membership_invitations",
            "company_industries",
            "company_construction_capability_entries",
            "company_public_certification_values",
            "account_notifications",
        ).associateWith { table -> jdbc.queryForList("SELECT row_to_json(t)::text FROM $table t ORDER BY 1", String::class.java) }

    private fun company(status: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION','회사','4900000001',?,?) RETURNING id",
                Long::class.java,
                "대표".takeUnless { status == "UNVERIFIED" },
                status,
            ),
        )

    private fun position(
        company: Long,
        type: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                company,
                type,
                name,
            ),
        )

    private fun member(
        company: Long,
        position: Long,
        email: String,
    ): CompanyMembershipRecord {
        val account =
            requireNotNull(
                jdbc.queryForObject("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", Long::class.java, email),
            )
        return memberships.insert(
            CompanyMembershipInsertCommand(
                account,
                company,
                position,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                NOW,
                NOW,
            ),
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}

internal data class AdminRetentionFixture(
    val caseId: Long,
    val target: Long,
    val source: Long,
    val targetPosition: Long,
    val reviewer: CompanyMembershipRecord,
    val sources: List<CompanyMembershipRecord>,
) {
    fun demotion() =
        CompanyMembershipSelfDemotionCommand(
            reviewer.accountId,
            reviewer.id,
            1L,
            (CompanyPermissionPresetRegistry.viewerPermissions + CompanyPermission.COMPANY_MERGE_REVIEW).map { it.name },
        )

    fun finalization(revision: Long) = FinalizeCompanyMergeCommand(reviewer.accountId, target, caseId, revision)
}
