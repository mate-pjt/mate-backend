package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPermissionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationManagementUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CreateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeTeamReadIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var reads: CompanyTeamMemberQueryUseCase

    @Autowired private lateinit var permissions: CurrentCompanyPermissionQueryUseCase

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var invitations: CompanyMembershipInvitationManagementUseCase
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @Test
    fun `source admin reads own team while real mutations remain locked and database unchanged`() {
        val f = fixtures.create(cross = true)
        val actor = f.sources.first()
        val target = f.sources.last()
        val before = fixtures.snapshot()
        val effective = permissions.getCurrentPermissions(CurrentCompanyPermissionQuery(actor.accountId, f.source))
        assertThat(effective.permissions).contains(CompanyPermission.COMPANY_MEMBER_LIST_VIEW)
        val page = reads.findPage(CompanyTeamMemberPageQuery(actor.accountId, f.source, 0, 20))
        assertThat(page.content.map { it.membershipId }).containsExactlyInAnyOrderElementsOf(f.sources.map { it.id })
        assertThat(page.capabilities).extracting("canInvite", "canReviewRequests", "canManagePositions").containsOnly(false)
        page.content.forEach { row ->
            val detail = reads.get(CompanyTeamMemberDetailQuery(actor.accountId, f.source, row.membershipId))
            assertThat(detail).isEqualTo(row)
            assertThat(detail.capabilities)
                .extracting(
                    "canChangePermissions",
                    "canChangePosition",
                    "canRemove",
                    "canSelfDemote",
                    "canLeave",
                    "canRequestPermissionChange",
                    "canRequestPositionChange",
                    "canRequestRemoval",
                    "canAppointSelfRepresentative",
                ).containsOnly(false)
        }
        assertThat(fixtures.snapshot()).isEqualTo(before)
        val attempts: List<() -> Any> =
            listOf(
                {
                    mutations
                        .changePermissions(
                            CompanyMembershipPermissionChangeCommand(
                                actor.accountId,
                                target.id,
                                target.version,
                                target.permissions
                                    .toSet()
                                    .map {
                                        it.name
                                    },
                            ),
                        )
                },
                {
                    mutations.changePosition(
                        CompanyMembershipPositionChangeCommand(actor.accountId, target.id, target.version, target.positionId),
                    )
                },
                { mutations.remove(CompanyMembershipRemoveCommand(actor.accountId, target.id, target.version)) },
                { mutations.leave(CompanyMembershipLeaveCommand(actor.accountId, actor.id, actor.version)) },
                {
                    invitations.create(
                        CreateCompanyMembershipInvitationCommand(
                            actor.accountId,
                            f.source,
                            "new-member@example.com",
                            "초대할 구성원",
                            false,
                            actor.positionId,
                            null,
                            CompanyPermissionPreset.VIEWER,
                            emptyList(),
                            null,
                        ),
                    )
                },
            )
        attempts.forEach { attempt ->
            assertThat(assertThrows<MateException> { attempt() }.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
            assertThat(fixtures.snapshot()).isEqualTo(before)
        }
        assertThat(
            assertThrows<MateException> {
                reads.findPage(CompanyTeamMemberPageQuery(actor.accountId, f.target, 0, 20))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(
            assertThrows<MateException> {
                reads.get(CompanyTeamMemberDetailQuery(actor.accountId, f.source, f.reviewer.id))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        assertThat(reads.findPage(CompanyTeamMemberPageQuery(f.reviewer.accountId, f.target, 0, 20)).capabilities.canInvite).isTrue()
        assertThat(fixtures.snapshot()).isEqualTo(before)
    }

    @Test
    fun `finalization releases restriction and next query uses the new active company`() {
        val f = fixtures.create(cross = true)
        val actor = f.sources.first()
        assertThat(reads.findPage(CompanyTeamMemberPageQuery(actor.accountId, f.source, 0, 20)).capabilities.canInvite).isFalse()
        fixtures.decide(f, CompanyPermissionPreset.ADMIN)
        review.finalize(f.finalization(fixtures.revision(f)))
        val page = reads.findPage(CompanyTeamMemberPageQuery(actor.accountId, f.target, 0, 20))
        assertThat(page.capabilities.canInvite).isTrue()
        val self = page.content.single { it.accountId == actor.accountId }
        assertThat(self.membershipId).isNotEqualTo(actor.id)
        assertThat(self.capabilities.canLeave).isTrue()
        assertThat(reads.get(CompanyTeamMemberDetailQuery(actor.accountId, f.target, self.membershipId))).isEqualTo(self)
        assertThat(
            assertThrows<MateException> {
                reads.findPage(CompanyTeamMemberPageQuery(actor.accountId, f.source, 0, 20))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
    }
}
