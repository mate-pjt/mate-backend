package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.LocalDate
import java.time.OffsetDateTime

class CompanyTeamMemberReadAccessTest {
    private val accounts = mock(AccountPort::class.java)
    private val membershipQueries = mock(CompanyMembershipQueryPort::class.java)
    private val mergeAccess = mock(CompanyMergeAccessQueryPort::class.java)
    private val authorization = CompanyAuthorizationService(accounts, membershipQueries, mergeAccess)
    private val actors = CompanyMembershipActorLoader(accounts, membershipQueries, mergeAccess)
    private val queries = mock(CompanyTeamMemberQueryPort::class.java)
    private val memberships = mock(CompanyMembershipTransactionPort::class.java)
    private val photoUrls = mock(AccountProfilePhotoUrlPort::class.java)
    private val service = CompanyTeamMemberQueryService(authorization, actors, queries, memberships, photoUrls, membershipQueries)

    @BeforeEach
    fun setUp() {
        `when`(accounts.findById(ACTOR_ACCOUNT_ID)).thenReturn(
            AccountRecord(
                ACTOR_ACCOUNT_ID,
                Email.of("reader@example.com"),
                "조회자",
                null,
                null,
                NOW,
                false,
                AccountStatus.ACTIVE,
                NOW,
                NOW,
                null,
            ),
        )
        `when`(membershipQueries.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(actor())
        `when`(mergeAccess.findAccessState(ACTOR_ACCOUNT_ID, COMPANY_ID)).thenReturn(CompanyMergeAccessState.READ_ONLY_MEMBER)
        `when`(memberships.countActiveAdmins(COMPANY_ID)).thenReturn(2)
        `when`(queries.findPage(CompanyTeamMemberPageReadQuery(COMPANY_ID, 0, 20)))
            .thenReturn(CompanyTeamMemberPageReadModel(listOf(member()), 1L))
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(member())
    }

    @ParameterizedTest
    @CsvSource("NORMAL", "READ_ONLY_MEMBER")
    fun `viewer can read optional account values in both company read states`(state: CompanyMergeAccessState) {
        val viewer = actor().copy(permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER))
        `when`(membershipQueries.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(viewer)
        `when`(mergeAccess.findAccessState(ACTOR_ACCOUNT_ID, COMPANY_ID)).thenReturn(state)

        val page = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20)).content.single()
        val detail = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
        assertThat(page.birthDate).isEqualTo(LocalDate.parse("1992-02-29"))
        assertThat(page.mobilePhone).isEqualTo("01000000000")
        assertThat(detail).isEqualTo(page)
    }

    @Test
    fun `real authorization and actor loader allow read only member page`() {
        val result = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20))
        assertThat(result.content.single().membershipId).isEqualTo(MEMBERSHIP_ID)
        assertThat(result.capabilities)
            .extracting("canInvite", "canReviewRequests", "canManagePositions")
            .containsExactly(false, false, false)
    }

    @Test
    fun `real authorization and actor loader allow read only member detail`() {
        val result = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
        assertThat(result.contactEmail).isEqualTo("contact@example.com")
        assertThat(result.capabilities)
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

    @ParameterizedTest
    @CsvSource("true,CUSTOM", "false,CUSTOM", "true,REPRESENTATIVE", "false,REPRESENTATIVE")
    fun `read only masks all actions for self peer admin and representative`(
        self: Boolean,
        position: CompanyPositionType,
    ) {
        val target =
            member().copy(
                accountId = if (self) ACTOR_ACCOUNT_ID else 200L,
                permissions = actor().permissions,
                positionType = position,
            )
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(target)
        `when`(queries.findPage(CompanyTeamMemberPageReadQuery(COMPANY_ID, 0, 20)))
            .thenReturn(CompanyTeamMemberPageReadModel(listOf(target), 1L))
        val detail = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
        val page = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20))
        listOf(detail, page.content.single()).forEach {
            assertThat(it.capabilities)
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
    }

    @ParameterizedTest
    @EnumSource(value = CompanyMergeAccessState::class, names = ["NORMAL", "INITIATOR"])
    fun `unrestricted states retain direct request and self capabilities`(state: CompanyMergeAccessState) {
        `when`(mergeAccess.findAccessState(ACTOR_ACCOUNT_ID, COMPANY_ID)).thenReturn(state)
        val page = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20))
        assertThat(page.capabilities).extracting("canInvite", "canReviewRequests", "canManagePositions").containsOnly(true)
        assertThat(page.content.single().capabilities)
            .extracting(
                "canChangePermissions",
                "canChangePosition",
                "canRemove",
                "canRequestPermissionChange",
                "canRequestPositionChange",
            ).containsOnly(true)
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID))
            .thenReturn(member().copy(accountId = ACTOR_ACCOUNT_ID, permissions = actor().permissions))
        val self = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
        assertThat(self.capabilities).extracting("canSelfDemote", "canAppointSelfRepresentative").containsOnly(true)
        // 구성원 검토를 끝낼 수 있는 최초 인증자만 나가기를 막는다.
        assertThat(self.capabilities.canLeave).isEqualTo(state == CompanyMergeAccessState.NORMAL)
        assertThat(actors.loadActive(ACTOR_ACCOUNT_ID)).isEqualTo(actor())
    }

    @Test
    fun `restriction release is reflected by the next read and mutation loader`() {
        assertThat(service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20)).capabilities.canInvite).isFalse()
        assertThat(assertThrows<MateException> { actors.loadActive(ACTOR_ACCOUNT_ID) }.errorCode)
            .isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        `when`(mergeAccess.findAccessState(ACTOR_ACCOUNT_ID, COMPANY_ID)).thenReturn(CompanyMergeAccessState.NORMAL)
        assertThat(service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20)).capabilities.canInvite).isTrue()
        assertThat(actors.loadActive(ACTOR_ACCOUNT_ID)).isEqualTo(actor())
    }

    @Test
    fun `another company inactive membership and missing view permission deny both reads`() {
        listOf(null, actor().copy(companyId = COMPANY_ID + 1), actor().copy(permissions = mock(CompanyPermissionSet::class.java)))
            .forEach { membership ->
                `when`(membershipQueries.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(membership)
                assertBothReadsDenied(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            }
        verifyNoInteractions(queries)
    }

    @Test
    fun `missing and inactive account deny both reads before team data`() {
        `when`(accounts.findById(ACTOR_ACCOUNT_ID)).thenReturn(null)
        assertBothReadsDenied(AccountErrorCode.ACCOUNT_NOT_FOUND)
        `when`(accounts.findById(ACTOR_ACCOUNT_ID)).thenReturn(
            AccountRecord(
                ACTOR_ACCOUNT_ID,
                Email.of("reader@example.com"),
                "조회자",
                null,
                null,
                NOW,
                false,
                AccountStatus.SUSPENDED,
                NOW,
                NOW,
                null,
            ),
        )
        assertBothReadsDenied(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        verifyNoInteractions(queries)
    }

    @Test
    fun `read loader rejects a changed company after successful authorization`() {
        `when`(membershipQueries.findActiveByAccountId(ACTOR_ACCOUNT_ID))
            .thenReturn(actor(), actor().copy(companyId = COMPANY_ID + 1))
        assertThat(
            assertThrows<MateException> {
                service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20))
            }.errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        verifyNoInteractions(queries)
    }

    private fun assertBothReadsDenied(expected: kr.co.mate.mate_api.global.exception.ErrorCode) {
        assertThat(
            assertThrows<MateException> {
                service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20))
            }.errorCode,
        ).isEqualTo(expected)
        assertThat(
            assertThrows<MateException> {
                service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
            }.errorCode,
        ).isEqualTo(expected)
    }

    private fun actor() =
        CompanyMembershipRecord(
            id = 1L,
            accountId = ACTOR_ACCOUNT_ID,
            companyId = COMPANY_ID,
            positionId = 10L,
            positionName = "관리자",
            positionType = CompanyPositionType.CUSTOM,
            permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
            version = 1L,
            status = CompanyMembershipStatus.ACTIVE,
            joinedAt = NOW.minusYears(1),
            endedAt = null,
            endedByAccountId = null,
            createdAt = NOW.minusYears(1),
            updatedAt = NOW.minusYears(1),
        )

    private fun member() =
        CompanyTeamMemberReadModel(
            membershipId = MEMBERSHIP_ID,
            accountId = 200L,
            displayName = "팀원",
            contactEmail = "contact@example.com",
            profileImageUrl = "https://example.com/profile.png",
            birthDate = LocalDate.parse("1992-02-29"),
            mobilePhone = "01000000000",
            positionId = 11L,
            positionName = "사원",
            positionType = CompanyPositionType.CUSTOM,
            permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
            joinedAt = NOW.minusDays(10),
            lastLoginAt = LAST_GOOGLE_LOGIN,
            version = 3L,
        )

    private companion object {
        const val ACTOR_ACCOUNT_ID = 100L
        const val COMPANY_ID = 20L
        const val MEMBERSHIP_ID = 30L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val LAST_GOOGLE_LOGIN: OffsetDateTime = NOW.minusHours(2)
    }
}
