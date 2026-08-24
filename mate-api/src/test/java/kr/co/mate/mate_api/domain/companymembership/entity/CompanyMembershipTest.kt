package kr.co.mate.mate_api.domain.companymembership.entity

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime

class CompanyMembershipTest {
    @Test
    fun `representative requires the complete admin permission set`() {
        val exception =
            assertThrows<MateException> {
                membership(CompanyPositionType.REPRESENTATIVE, CompanyPermissionPreset.AGENT)
            }

        assertThat(exception.errorCode).isEqualTo(CompanyMembershipErrorCode.REPRESENTATIVE_PERMISSION_CONFLICT)
    }

    @Test
    fun `membership identifiers must be positive`() {
        val exception =
            assertThrows<MateException> {
                CompanyMembership(
                    accountId = 0L,
                    companyId = 2L,
                    positionId = 4L,
                    positionType = CompanyPositionType.CUSTOM,
                    permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER),
                    version = 1L,
                    joinedAt = JOINED_AT,
                )
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    @Test
    fun `active membership can end once and preserves lifecycle metadata`() {
        val membership = membership()

        assertThat(membership.end(CompanyMembershipStatus.LEFT, ENDED_AT, 3L)).isTrue()
        assertThat(membership.status).isEqualTo(CompanyMembershipStatus.LEFT)
        assertThat(membership.endedAt).isEqualTo(ENDED_AT)
        assertThat(membership.endedByAccountId).isEqualTo(3L)
    }

    @Test
    fun `ended membership cannot transition to another terminal state`() {
        val membership = membership()
        membership.end(CompanyMembershipStatus.LEFT, ENDED_AT, 3L)

        val exception = assertThrows<MateException> { membership.end(CompanyMembershipStatus.REMOVED, ENDED_AT, 3L) }

        assertThat(exception.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
    }

    private fun membership(
        positionType: CompanyPositionType = CompanyPositionType.CUSTOM,
        preset: CompanyPermissionPreset = CompanyPermissionPreset.VIEWER,
    ) = CompanyMembership(
        accountId = 1L,
        companyId = 2L,
        positionId = 4L,
        positionType = positionType,
        permissions = CompanyPermissionPresetRegistry.permissionsFor(preset),
        version = 1L,
        joinedAt = JOINED_AT,
    )

    private companion object {
        val JOINED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-24T00:00:00Z")
        val ENDED_AT: OffsetDateTime = JOINED_AT.plusDays(1)
    }
}
