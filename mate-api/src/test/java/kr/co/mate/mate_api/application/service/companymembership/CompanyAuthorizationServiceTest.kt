package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

class CompanyAuthorizationServiceTest {
    private lateinit var accounts: AccountPort
    private lateinit var memberships: CompanyMembershipQueryPort
    private lateinit var mergeAccess: CompanyMergeAccessQueryPort
    private lateinit var service: CompanyAuthorizationService

    @BeforeEach
    fun setUp() {
        accounts = mock(AccountPort::class.java)
        memberships = mock(CompanyMembershipQueryPort::class.java)
        mergeAccess = mock(CompanyMergeAccessQueryPort::class.java)
        `when`(mergeAccess.findAccessState(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong()))
            .thenReturn(CompanyMergeAccessState.NORMAL)
        service = CompanyAuthorizationService(accounts, memberships, mergeAccess)
    }

    @Test
    fun `현재 leaf와 전체 permission 집합을 각각 검증하고 최소 context만 반환한다`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership(admin()))

        assertThat(
            service.requirePermission(
                ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_INFORMATION_VIEW,
            ),
        ).extracting("membershipId", "accountId", "companyId")
            .containsExactly(MEMBERSHIP_ID, ACCOUNT_ID, COMPANY_ID)
        assertThat(service.requireFullPermissionSet(ACCOUNT_ID, COMPANY_ID).membershipId).isEqualTo(MEMBERSHIP_ID)
    }

    @Test
    fun `invalid ID와 missing inactive account는 membership 조회 전에 거부한다`() {
        listOf(0L, -1L).forEach { invalidId ->
            assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
                service.requirePermission(invalidId, COMPANY_ID, CompanyPermission.COMPANY_INFORMATION_VIEW)
            }
            assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
                service.requirePermission(ACCOUNT_ID, invalidId, CompanyPermission.COMPANY_INFORMATION_VIEW)
            }
        }
        verify(memberships, never()).findActiveByAccountId(ACCOUNT_ID)

        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(null, account(AccountStatus.SUSPENDED))
        assertError(AccountErrorCode.ACCOUNT_NOT_FOUND) {
            service.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_INFORMATION_VIEW)
        }
        assertError(AccountErrorCode.ACCOUNT_NOT_ACTIVE) {
            service.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_INFORMATION_VIEW)
        }
        verify(memberships, never()).findActiveByAccountId(ACCOUNT_ID)
    }

    @Test
    fun `membership 부재 타회사 leaf 부재 partial full-set은 같은 회사 권한 오류다`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(
            null,
            membership(viewer(), companyId = COMPANY_ID + 1),
            membership(viewer()),
            membership(agent()),
        )

        repeat(3) {
            assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
                service.requirePermission(
                    ACCOUNT_ID,
                    COMPANY_ID,
                    CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
                )
            }
        }
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.requireFullPermissionSet(ACCOUNT_ID, COMPANY_ID)
        }
    }

    @Test
    fun `permission 회수 commit 뒤 다음 요청은 표시 role과 무관하게 즉시 거부한다`() {
        val granted = CompanyPermissionSet.of(agent().toSet() + CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE)
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership(granted), membership(agent()))

        service.requirePermission(
            ACCOUNT_ID,
            COMPANY_ID,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
        )
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.requirePermission(
                ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
            )
        }
    }

    @Test
    fun `검토 대상 기존 구성원은 조회 권한은 유지하지만 변경과 full permission 경로는 잠긴다`() {
        `when`(accounts.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership(admin()))
        `when`(mergeAccess.findAccessState(ACCOUNT_ID, COMPANY_ID)).thenReturn(CompanyMergeAccessState.READ_ONLY_MEMBER)

        assertThat(
            service.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_INFORMATION_VIEW).membershipId,
        ).isEqualTo(MEMBERSHIP_ID)
        assertError(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED) {
            service.requirePermission(ACCOUNT_ID, COMPANY_ID, CompanyPermission.COMPANY_INFORMATION_EDIT)
        }
        assertError(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED) {
            service.requireFullPermissionSet(ACCOUNT_ID, COMPANY_ID)
        }
    }

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        AccountRecord(
            ACCOUNT_ID,
            Email.of("authorization@example.com"),
            "권한 사용자",
            null,
            null,
            NOW,
            false,
            status,
            NOW,
            NOW,
            null,
        )

    private fun membership(
        permissions: CompanyPermissionSet,
        companyId: Long = COMPANY_ID,
    ) = CompanyMembershipRecord(
        MEMBERSHIP_ID,
        ACCOUNT_ID,
        companyId,
        3L,
        "사원",
        CompanyPositionType.CUSTOM,
        permissions,
        1L,
        CompanyMembershipStatus.ACTIVE,
        NOW,
        null,
        null,
        NOW,
        NOW,
    )

    private fun viewer() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)

    private fun agent() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT)

    private fun admin() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)

    private fun assertError(
        expected: Any,
        action: () -> Unit,
    ) {
        val error = assertThrows<MateException> { action() }
        assertThat(error.errorCode).isEqualTo(expected)
    }

    private companion object {
        const val ACCOUNT_ID = 41L
        const val COMPANY_ID = 77L
        const val MEMBERSHIP_ID = 91L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-25T10:00:00+09:00")
    }
}
