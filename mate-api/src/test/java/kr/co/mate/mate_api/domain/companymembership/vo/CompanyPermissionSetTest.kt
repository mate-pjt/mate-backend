package kr.co.mate.mate_api.domain.companymembership.vo

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CompanyPermissionSetTest {
    @Test
    @DisplayName("VIEWER와 AGENT preset은 합의한 최소 권한만 포함하고 ADMIN은 모든 현재 leaf를 포함한다")
    fun presets_containApprovedPermissions() {
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet()
        val agent = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT).toSet()
        val admin = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN).toSet()

        assertThat(viewer).containsExactlyInAnyOrderElementsOf(CompanyPermissionPresetRegistry.viewerPermissions)
        assertThat(agent).containsExactlyInAnyOrderElementsOf(CompanyPermissionPresetRegistry.agentPermissions)
        assertThat(admin).containsExactlyInAnyOrderElementsOf(CompanyPermission.entries)
        assertThat(agent).containsAll(viewer)
        assertThat(admin).containsAll(agent)
    }

    @Test
    @DisplayName("raw code를 알려진 leaf 권한의 불변 집합으로 변환한다")
    fun fromCodes_knownPermissions_returnsValidatedSet() {
        val result =
            CompanyPermissionSet.fromCodes(
                listOf("COMPANY_INFORMATION_VIEW", "COMPANY_MEMBER_LIST_VIEW"),
            )
        val samePermissions = CompanyPermissionSet.of(CompanyPermissionPresetRegistry.viewerPermissions)

        assertThat(result.toSet())
            .containsExactlyInAnyOrderElementsOf(CompanyPermissionPresetRegistry.viewerPermissions)
        assertThat(result.hashCode()).isEqualTo(samePermissions.hashCode())
        assertThat(result.toString()).isEqualTo("CompanyPermissionSet(size=2)")
    }

    @Test
    @DisplayName("unknown, duplicate, 빈 집합과 VIEWER 최소 누락은 입력 오류로 거부한다")
    fun create_invalidPermissionSets_throwsInvalidInput() {
        val invalidActions =
            listOf<() -> Unit>(
                { CompanyPermissionSet.fromCodes(listOf("UNKNOWN")) },
                {
                    CompanyPermissionSet.fromCodes(
                        listOf("COMPANY_INFORMATION_VIEW", "COMPANY_INFORMATION_VIEW"),
                    )
                },
                { CompanyPermissionSet.of(emptyList()) },
                { CompanyPermissionSet.of(listOf(CompanyPermission.COMPANY_INFORMATION_VIEW)) },
            )

        invalidActions.forEach { action ->
            assertThatThrownBy(action)
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    @Test
    @DisplayName("enum 권한 입력도 중복을 보존해 검증한다")
    fun of_duplicateEnumPermissions_throwsInvalidInput() {
        assertThatThrownBy {
            CompanyPermissionSet.of(
                listOf(
                    CompanyPermission.COMPANY_INFORMATION_VIEW,
                    CompanyPermission.COMPANY_MEMBER_LIST_VIEW,
                    CompanyPermission.COMPANY_MEMBER_LIST_VIEW,
                ),
            )
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
    }
}
