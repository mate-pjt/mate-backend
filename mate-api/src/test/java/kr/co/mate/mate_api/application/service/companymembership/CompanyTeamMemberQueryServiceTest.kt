package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.out.account.AccountProfilePhotoUrlPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.LocalDate
import java.time.OffsetDateTime

class CompanyTeamMemberQueryServiceTest {
    private val authorization = mock(CompanyAuthorizationUseCase::class.java)
    private val actors = mock(CompanyMembershipActorLoader::class.java)
    private val queries = mock(CompanyTeamMemberQueryPort::class.java)
    private val memberships = mock(CompanyMembershipTransactionPort::class.java)
    private val membershipQueries = mock(CompanyMembershipQueryPort::class.java)
    private val photoUrls = mock(AccountProfilePhotoUrlPort::class.java)
    private val service = CompanyTeamMemberQueryService(authorization, actors, queries, memberships, photoUrls, membershipQueries)

    @Test
    fun `page returns contact profile Google login and actor capabilities without exposing identity email`() {
        `when`(
            actors.loadActiveForRead(ACTOR_ACCOUNT_ID, COMPANY_ID),
        ).thenReturn(CompanyMembershipReadActor(actor(), CompanyMergeAccessState.NORMAL, mayLeave = true))
        `when`(memberships.countActiveAdmins(COMPANY_ID)).thenReturn(2)
        `when`(queries.findPage(CompanyTeamMemberPageReadQuery(COMPANY_ID, 0, 20)))
            .thenReturn(CompanyTeamMemberPageReadModel(listOf(member()), 1L))

        val result = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20))

        assertThat(result.capabilities.canInvite).isTrue()
        assertThat(result.capabilities.canReviewRequests).isTrue()
        assertThat(result.capabilities.canManagePositions).isTrue()
        val member = result.content.single()
        assertThat(member.contactEmail).isEqualTo("contact@example.com")
        assertThat(member.lastLoginAt).isEqualTo(LAST_GOOGLE_LOGIN)
        assertThat(member.capabilities.canChangePermissions).isTrue()
        assertThat(member.capabilities.canChangePosition).isTrue()
        assertThat(member.capabilities.canRemove).isTrue()
        assertThat(member.capabilities.canRequestPermissionChange).isTrue()
        assertThat(member.capabilities.canRequestPositionChange).isTrue()
        assertThat(member.capabilities.canRequestRemoval).isFalse()
    }

    @Test
    fun `팀원 목록과 상세에서 조회자가 아닌 사진 소유자의 표시 주소를 사용한다`() {
        val stored = member().copy(profileImageUrl = "managed-key")
        `when`(actors.loadActiveForRead(ACTOR_ACCOUNT_ID, COMPANY_ID))
            .thenReturn(CompanyMembershipReadActor(actor(), CompanyMergeAccessState.NORMAL, mayLeave = true))
        `when`(queries.findPage(CompanyTeamMemberPageReadQuery(COMPANY_ID, 0, 20)))
            .thenReturn(CompanyTeamMemberPageReadModel(listOf(stored), 1L))
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(stored)
        `when`(photoUrls.resolve(stored.accountId, "managed-key")).thenReturn("https://example.com/photo")

        val page = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20)).content.single()
        val detail = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
        assertThat(page.profileImageUrl).isEqualTo("https://example.com/photo")
        assertThat(detail.profileImageUrl).isEqualTo(page.profileImageUrl)
        assertThat(detail.toString()).doesNotContain("https://example.com/photo")
    }

    @ParameterizedTest
    @CsvSource("1992-02-29,01000000000", "1992-02-29,NULL", "NULL,01000000000", "NULL,NULL", nullValues = ["NULL"])
    fun `page and detail preserve independent optional account values`(
        date: String?,
        phone: String?,
    ) {
        val birthDate = date?.let(LocalDate::parse)
        val stored = member().copy(birthDate = birthDate, mobilePhone = phone)
        `when`(actors.loadActiveForRead(ACTOR_ACCOUNT_ID, COMPANY_ID))
            .thenReturn(CompanyMembershipReadActor(actor(), CompanyMergeAccessState.NORMAL, mayLeave = true))
        `when`(queries.findPage(CompanyTeamMemberPageReadQuery(COMPANY_ID, 0, 20)))
            .thenReturn(CompanyTeamMemberPageReadModel(listOf(stored), 1L))
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(stored)

        val page = service.findPage(CompanyTeamMemberPageQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, 0, 20)).content.single()
        val detail = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
        assertThat(page.birthDate).isEqualTo(birthDate)
        assertThat(page.mobilePhone).isEqualTo(phone)
        assertThat(detail).isEqualTo(page)
        assertThat(stored.toString()).contains("profile=[REDACTED]").doesNotContain("1992-02-29", "01000000000")
        assertThat(detail.toString()).contains("profile=[REDACTED]").doesNotContain("1992-02-29", "01000000000")
    }

    @Test
    fun `detail rejects a membership outside the requested active company`() {
        `when`(
            actors.loadActiveForRead(ACTOR_ACCOUNT_ID, COMPANY_ID),
        ).thenReturn(CompanyMembershipReadActor(actor(), CompanyMergeAccessState.NORMAL, mayLeave = true))
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(null)

        val error =
            assertThrows<MateException> {
                service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
    }

    @Test
    fun `last ADMIN can appoint self and last representative can release while retaining ADMIN`() {
        `when`(
            actors.loadActiveForRead(ACTOR_ACCOUNT_ID, COMPANY_ID),
        ).thenReturn(CompanyMembershipReadActor(actor(), CompanyMergeAccessState.NORMAL, mayLeave = true))
        `when`(memberships.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        val self = member().copy(accountId = ACTOR_ACCOUNT_ID, permissions = actor().permissions)
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(self)
        `when`(membershipQueries.countActiveRepresentatives(COMPANY_ID)).thenReturn(0)
        val ordinary = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID)).capabilities
        assertThat(ordinary.canAppointSelfRepresentative).isTrue()
        assertThat(ordinary.canSelfDemote).isFalse()
        assertThat(ordinary.canRequestPositionChange).isFalse()
        `when`(membershipQueries.countActiveRepresentatives(COMPANY_ID)).thenReturn(1)
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(self.copy(positionType = CompanyPositionType.REPRESENTATIVE))
        val representative = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID)).capabilities
        assertThat(representative.canAppointSelfRepresentative).isFalse()
        assertThat(representative.canSelfDemote).isTrue()
        assertThat(representative.canLeave).isFalse()
    }

    @ParameterizedTest
    @CsvSource(
        "AGENT,VIEWER,CUSTOM,true,false,false",
        "AGENT,AGENT,CUSTOM,false,true,false",
        "AGENT,ADMIN,CUSTOM,false,false,false",
        "AGENT,ADMIN,REPRESENTATIVE,false,false,false",
        "ADMIN,ADMIN,CUSTOM,false,true,false",
        "ADMIN,ADMIN,REPRESENTATIVE,false,true,false",
        "ADMIN,VIEWER,CUSTOM,true,true,false",
        "AGENT,VIEWER,CUSTOM,false,false,true",
    )
    fun `permission edit preserves rank action leaf and approval boundaries`(
        actorPreset: CompanyPermissionPreset,
        targetPreset: CompanyPermissionPreset,
        positionType: CompanyPositionType,
        direct: Boolean,
        request: Boolean,
        removeActionLeaf: Boolean,
    ) {
        val actorLeaves =
            CompanyPermissionPresetRegistry.permissionsFor(actorPreset).toSet() + CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE
        val actorPermissions =
            CompanyPermissionSet.of(
                if (removeActionLeaf) actorLeaves - CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE else actorLeaves,
            )
        `when`(actors.loadActiveForRead(ACTOR_ACCOUNT_ID, COMPANY_ID))
            .thenReturn(
                CompanyMembershipReadActor(actor().copy(permissions = actorPermissions), CompanyMergeAccessState.NORMAL, mayLeave = true),
            )
        `when`(queries.findById(COMPANY_ID, MEMBERSHIP_ID)).thenReturn(
            member().copy(
                permissions = CompanyPermissionPresetRegistry.permissionsFor(targetPreset),
                positionType = positionType,
            ),
        )
        val capabilities = service.get(CompanyTeamMemberDetailQuery(ACTOR_ACCOUNT_ID, COMPANY_ID, MEMBERSHIP_ID)).capabilities
        assertThat(capabilities.canChangePermissions).isEqualTo(direct)
        assertThat(capabilities.canRequestPermissionChange).isEqualTo(request)
        assertThat(capabilities.canSelfDemote).isFalse()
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
