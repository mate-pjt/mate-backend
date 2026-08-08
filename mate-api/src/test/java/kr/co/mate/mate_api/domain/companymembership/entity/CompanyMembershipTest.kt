package kr.co.mate.mate_api.domain.companymembership.entity

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.OffsetDateTime

class CompanyMembershipTest {
    @Test
    @DisplayName("CompanyMembership는 회사와 계정 ID로 ACTIVE 소속을 생성한다")
    fun create_defaultValues_createsActiveMembership() {
        val membership = membership()

        assertThat(membership.accountId).isEqualTo(1L)
        assertThat(membership.companyId).isEqualTo(2L)
        assertThat(membership.role).isEqualTo(CompanyRole.VIEWER)
        assertThat(membership.jobTitle).isNull()
        assertThat(membership.department).isNull()
        assertThat(membership.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
        assertThat(membership.endedAt).isNull()
        assertThat(membership.endedByAccountId).isNull()
    }

    @Test
    @DisplayName("jobTitle과 department는 trim한 1자 이상 30자 이하 값으로 보존한다")
    fun create_optionalTexts_normalizesValues() {
        val membership = membership(jobTitle = "  팀장  ", department = "  개발팀  ")

        assertThat(membership.jobTitle).isEqualTo("팀장")
        assertThat(membership.department).isEqualTo("개발팀")
    }

    @Test
    @DisplayName("소속 ID는 양수여야 한다")
    fun create_nonPositiveIds_throwsInvalidInput() {
        listOf<() -> Unit>(
            { membership(accountId = 0L) },
            { membership(accountId = -1L) },
            { membership(companyId = 0L) },
            { membership(companyId = -1L) },
        ).forEach(::assertInvalidInput)
    }

    @Test
    @DisplayName("jobTitle과 department는 blank이거나 30자를 초과하면 거부한다")
    fun create_invalidOptionalTexts_throwsInvalidInput() {
        listOf<() -> Unit>(
            { membership(jobTitle = "   ") },
            { membership(jobTitle = "가".repeat(31)) },
            { membership(department = "   ") },
            { membership(department = "가".repeat(31)) },
        ).forEach(::assertInvalidInput)
    }

    @Test
    @DisplayName("LEFT와 REMOVED 종료 이력은 종료 시각과 처리 계정을 함께 가진다")
    fun create_endedMemberships_preservesLifecycle() {
        listOf(CompanyMembershipStatus.LEFT, CompanyMembershipStatus.REMOVED).forEach { status ->
            val membership =
                membership(
                    status = status,
                    endedAt = endedAt,
                    endedByAccountId = 3L,
                )

            assertThat(membership.status).isEqualTo(status)
            assertThat(membership.endedAt).isEqualTo(endedAt)
            assertThat(membership.endedByAccountId).isEqualTo(3L)
        }
    }

    @Test
    @DisplayName("ACTIVE에 종료 정보가 있으면 CM002로 거부한다")
    fun create_activeWithEndValues_throwsStateConflict() {
        listOf<() -> Unit>(
            { membership(endedAt = endedAt) },
            { membership(endedByAccountId = 3L) },
            { membership(endedAt = endedAt, endedByAccountId = 3L) },
        ).forEach(::assertStateConflict)
    }

    @Test
    @DisplayName("종료 상태에 종료 정보가 모두 없으면 CM002로 거부한다")
    fun create_endedWithoutRequiredValues_throwsStateConflict() {
        listOf(CompanyMembershipStatus.LEFT, CompanyMembershipStatus.REMOVED).forEach { status ->
            listOf<() -> Unit>(
                { membership(status = status) },
                { membership(status = status, endedAt = endedAt) },
                { membership(status = status, endedByAccountId = 3L) },
            ).forEach(::assertStateConflict)
        }
    }

    @Test
    @DisplayName("종료 처리 계정 ID와 종료 시각 형식 오류는 INVALID_INPUT_VALUE다")
    fun create_invalidEndFields_throwsInvalidInput() {
        listOf<() -> Unit>(
            {
                membership(
                    status = CompanyMembershipStatus.LEFT,
                    endedAt = endedAt,
                    endedByAccountId = 0L,
                )
            },
            {
                membership(
                    status = CompanyMembershipStatus.LEFT,
                    endedAt = joinedAt.minusNanos(1),
                    endedByAccountId = 3L,
                )
            },
        ).forEach(::assertInvalidInput)
    }

    @Test
    @DisplayName("가입과 종료가 같은 실제 시각이면 허용한다")
    fun create_endedAtJoinedAt_allowsSameInstant() {
        val sameInstantWithDifferentOffset = joinedAt.withOffsetSameInstant(java.time.ZoneOffset.UTC)

        val membership =
            membership(
                status = CompanyMembershipStatus.LEFT,
                endedAt = sameInstantWithDifferentOffset,
                endedByAccountId = 3L,
            )

        assertThat(membership.endedAt).isEqualTo(sameInstantWithDifferentOffset)
    }

    @Test
    @DisplayName("ACTIVE 소속의 다른 역할 변경은 true이고 같은 역할은 false다")
    fun changeRole_activeMembership_returnsActualChange() {
        CompanyRole.entries.forEach { currentRole ->
            val sameRoleMembership = membership(role = currentRole)
            assertThat(sameRoleMembership.changeRole(currentRole)).isFalse()
            assertThat(sameRoleMembership.role).isEqualTo(currentRole)

            CompanyRole.entries.filterNot { it == currentRole }.forEach { nextRole ->
                val membership = membership(role = currentRole)
                assertThat(membership.changeRole(nextRole)).isTrue()
                assertThat(membership.role).isEqualTo(nextRole)
            }
        }
    }

    @Test
    @DisplayName("종료된 소속의 역할 변경은 CM001이고 기존 역할을 보존한다")
    fun changeRole_endedMembership_throwsNotActiveAndPreservesRole() {
        listOf(CompanyMembershipStatus.LEFT, CompanyMembershipStatus.REMOVED).forEach { status ->
            val membership =
                membership(
                    role = CompanyRole.ADMIN,
                    status = status,
                    endedAt = endedAt,
                    endedByAccountId = 3L,
                )

            assertThatThrownBy { membership.changeRole(CompanyRole.VIEWER) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE)
                }
            assertThat(membership.role).isEqualTo(CompanyRole.ADMIN)
        }
    }

    @Test
    @DisplayName("직책과 부서는 역할 포함 관계에 영향을 주지 않는다")
    fun rolePolicy_differentJobInformation_hasSameResult() {
        val representative = membership(role = CompanyRole.AGENT, jobTitle = "대표", department = "경영")
        val staff = membership(role = CompanyRole.AGENT, jobTitle = "사원", department = "개발")

        CompanyRole.entries.forEach { requiredRole ->
            assertThat(representative.role.includes(requiredRole))
                .isEqualTo(staff.role.includes(requiredRole))
        }
    }

    @Test
    @DisplayName("ACTIVE 소속은 LEFT 또는 REMOVED로 종료되고 종료 정보를 저장한다")
    fun end_activeMembership_changesLifecycle() {
        listOf(CompanyMembershipStatus.LEFT, CompanyMembershipStatus.REMOVED).forEach { targetStatus ->
            val membership = membership()

            val changed = membership.end(targetStatus, endedAt, 3L)

            assertThat(changed).isTrue()
            assertThat(membership.status).isEqualTo(targetStatus)
            assertThat(membership.endedAt).isEqualTo(endedAt)
            assertThat(membership.endedByAccountId).isEqualTo(3L)
        }
    }

    @Test
    @DisplayName("같은 종료 상태 반복은 false이고 기존 종료 정보를 보존한다")
    fun end_sameStatus_returnsFalseAndPreservesExistingValues() {
        listOf(CompanyMembershipStatus.LEFT, CompanyMembershipStatus.REMOVED).forEach { status ->
            val membership =
                membership(
                    status = status,
                    endedAt = endedAt,
                    endedByAccountId = 3L,
                )

            val changed = membership.end(status, endedAt.plusDays(1), 4L)

            assertThat(changed).isFalse()
            assertThat(membership.endedAt).isEqualTo(endedAt)
            assertThat(membership.endedByAccountId).isEqualTo(3L)
        }
    }

    @Test
    @DisplayName("다른 종료 상태 요청은 CM002이고 기존 lifecycle을 보존한다")
    fun end_differentEndedStatus_throwsStateConflictAndPreservesLifecycle() {
        val cases =
            listOf(
                CompanyMembershipStatus.LEFT to CompanyMembershipStatus.REMOVED,
                CompanyMembershipStatus.REMOVED to CompanyMembershipStatus.LEFT,
            )

        cases.forEach { (current, target) ->
            val membership =
                membership(
                    status = current,
                    endedAt = endedAt,
                    endedByAccountId = 3L,
                )

            assertStateConflict { membership.end(target, endedAt.plusDays(1), 4L) }
            assertThat(membership.status).isEqualTo(current)
            assertThat(membership.endedAt).isEqualTo(endedAt)
            assertThat(membership.endedByAccountId).isEqualTo(3L)
        }
    }

    @Test
    @DisplayName("ACTIVE 목표 종료는 CM002이고 기존 lifecycle을 보존한다")
    fun end_targetActive_throwsStateConflictAndPreservesLifecycle() {
        val membership = membership()

        assertStateConflict { membership.end(CompanyMembershipStatus.ACTIVE, endedAt, 3L) }
        assertThat(membership.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
        assertThat(membership.endedAt).isNull()
        assertThat(membership.endedByAccountId).isNull()
    }

    @Test
    @DisplayName("종료 입력 형식 오류는 기존 lifecycle을 변경하지 않는다")
    fun end_invalidFields_throwsInvalidInputAndPreservesLifecycle() {
        val invalidActions =
            listOf<(CompanyMembership) -> Unit>(
                { membership -> membership.end(CompanyMembershipStatus.LEFT, endedAt, 0L) },
                { membership -> membership.end(CompanyMembershipStatus.LEFT, joinedAt.minusNanos(1), 3L) },
            )

        invalidActions.forEach { action ->
            val membership = membership()
            assertInvalidInput { action(membership) }
            assertThat(membership.status).isEqualTo(CompanyMembershipStatus.ACTIVE)
            assertThat(membership.endedAt).isNull()
            assertThat(membership.endedByAccountId).isNull()
        }
    }

    @Test
    @DisplayName("CM001과 CM002는 확정된 409 충돌 계약을 제공한다")
    fun errorCodes_haveExpectedContracts() {
        assertThat(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE.httpStatus).isEqualTo(HttpStatus.CONFLICT)
        assertThat(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE.code).isEqualTo("CM001")
        assertThat(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE.message)
            .isEqualTo("활성 상태의 회사 소속만 변경할 수 있습니다.")
        assertThat(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT.httpStatus).isEqualTo(HttpStatus.CONFLICT)
        assertThat(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT.code).isEqualTo("CM002")
        assertThat(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT.message)
            .isEqualTo("회사 소속 상태가 요청과 충돌합니다.")
    }

    private fun membership(
        accountId: Long = 1L,
        companyId: Long = 2L,
        role: CompanyRole = CompanyRole.VIEWER,
        jobTitle: String? = null,
        department: String? = null,
        status: CompanyMembershipStatus = CompanyMembershipStatus.ACTIVE,
        endedAt: OffsetDateTime? = null,
        endedByAccountId: Long? = null,
    ): CompanyMembership =
        CompanyMembership(
            accountId = accountId,
            companyId = companyId,
            role = role,
            joinedAt = joinedAt,
            jobTitle = jobTitle,
            department = department,
            status = status,
            endedAt = endedAt,
            endedByAccountId = endedByAccountId,
        )

    private fun assertInvalidInput(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private fun assertStateConflict(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
            }
    }

    companion object {
        private val joinedAt = OffsetDateTime.parse("2026-08-08T09:00:00+09:00")
        private val endedAt = OffsetDateTime.parse("2026-08-08T10:00:00+09:00")
    }
}
