package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPermissionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyTeamMemberEditCapabilityIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var team: CompanyTeamMemberQueryUseCase

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase
    private lateinit var fixture: MembershipChangeContractFixture

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts,companies RESTART IDENTITY CASCADE")
        fixture = MembershipChangeContractFixture(jdbc)
    }

    @Test
    fun `direct edit opens for removable outside leaf but final grant still requires actor subset`() {
        val company = fixture.company()
        fixture.member(company)
        val actor = fixture.member(company, fixture.agent + CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE)
        val target = fixture.member(company, fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE)
        val query = CompanyTeamMemberDetailQuery(actor.account, company, target.membership)
        val capability = team.get(query).capabilities
        assertThat(capability.canChangePermissions).isTrue()
        assertThat(capability.canRequestPermissionChange).isFalse()
        val before = fixture.snapshot(target)
        listOf(
            fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE,
            fixture.viewer + CompanyPermission.COMPANY_MEMBER_REMOVE,
        ).forEach { denied ->
            assertThat(
                assertThrows<MateException> {
                    mutations.changePermissions(
                        CompanyMembershipPermissionChangeCommand(actor.account, target.membership, 1, denied.map { it.name }),
                    )
                }.errorCode,
            ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            assertThat(fixture.snapshot(target)).isEqualTo(before)
            assertThat(team.get(query).permissions).containsExactlyInAnyOrderElementsOf(
                fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE,
            )
        }
        mutations.changePermissions(
            CompanyMembershipPermissionChangeCommand(actor.account, target.membership, 1, fixture.viewer.map { it.name }),
        )
        assertThat(team.get(query).permissions).containsExactlyInAnyOrderElementsOf(fixture.viewer)
        assertThat(fixture.snapshot(target)["version"]).isEqualTo(2L)
    }

    @ParameterizedTest
    @ValueSource(strings = ["AGENT", "VIEWER_EXTRA"])
    fun `nonadmin self edit opens for real reduction and rejects added or missing minimum leaves`(kind: String) {
        val company = fixture.company()
        fixture.member(company)
        val permissions = if (kind == "AGENT") fixture.agent else fixture.viewer + CompanyPermission.COMPANY_MEMBER_INVITE
        val self = fixture.member(company, permissions)
        val query = CompanyTeamMemberDetailQuery(self.account, company, self.membership)
        assertThat(team.get(query).capabilities.canSelfDemote).isTrue()
        val before = fixture.snapshot(self)
        assertThat(
            assertThrows<MateException> {
                mutations.selfDemote(
                    CompanyMembershipSelfDemotionCommand(
                        self.account,
                        self.membership,
                        1,
                        (permissions + CompanyPermission.COMPANY_MEMBER_REMOVE).map { it.name },
                    ),
                )
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(
            assertThrows<MateException> {
                mutations.selfDemote(CompanyMembershipSelfDemotionCommand(self.account, self.membership, 1, emptyList()))
            }.errorCode,
        ).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThat(fixture.snapshot(self)).isEqualTo(before)
        mutations.selfDemote(CompanyMembershipSelfDemotionCommand(self.account, self.membership, 1, fixture.viewer.map { it.name }))
        val after = team.get(query)
        assertThat(after.permissions).containsExactlyInAnyOrderElementsOf(fixture.viewer)
        assertThat(after.version).isEqualTo(2L)
        assertThat(after.capabilities.canSelfDemote).isFalse()
        assertThat(after.capabilities.canChangePermissions).isFalse()
    }
}
