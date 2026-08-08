package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCreateCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRoleChangeCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private typealias PersistenceRoleChangeCommand =
    kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand

class CompanyMembershipServiceTest {
    private lateinit var accountPort: AccountPort
    private lateinit var membershipPort: CompanyMembershipPort
    private lateinit var clock: CountingClock
    private lateinit var service: CompanyMembershipService

    @BeforeEach
    fun setUp() {
        accountPort = mock(AccountPort::class.java)
        membershipPort = mock(CompanyMembershipPort::class.java)
        clock = CountingClock(NOW.toInstant(), ZoneOffset.UTC)
        service = CompanyMembershipService(accountPort, membershipPort, clock)
    }

    @Test
    @DisplayName("create는 잠금과 활성 소속 확인 후 Clock을 한 번 호출해 같은 시각으로 저장한다")
    fun create_validCommand_locksThenUsesOneTimestamp() {
        val command = createCommand()
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(membershipPort.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(null)
        `when`(membershipPort.insert(anyInsertCommand())).thenAnswer { invocation ->
            val saved = invocation.getArgument<CompanyMembershipInsertCommand>(0)
            membership(role = saved.role, jobTitle = saved.jobTitle, department = saved.department, createdAt = saved.createdAt)
                .copy(joinedAt = saved.joinedAt, updatedAt = saved.createdAt)
        }
        clock.beforeInstant = {
            verify(accountPort).findByIdForUpdate(ACCOUNT_ID)
            verify(membershipPort).lockCompany(COMPANY_ID)
            verify(membershipPort).findActiveByAccountId(ACCOUNT_ID)
            verify(membershipPort, never()).insert(anyInsertCommand())
        }

        val result = service.create(command)

        val captor = ArgumentCaptor.forClass(CompanyMembershipInsertCommand::class.java)
        verify(membershipPort).insert(captureInsert(captor))
        assertThat(captor.value.joinedAt).isEqualTo(NOW)
        assertThat(captor.value.createdAt).isEqualTo(NOW)
        assertThat(captor.value.jobTitle).isEqualTo("팀장")
        assertThat(captor.value.department).isEqualTo("영업팀")
        assertThat(result.joinedAt).isEqualTo(NOW)
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("create는 Account, Company, 기존 활성 소속 실패를 각각 계약 오류로 반환한다")
    fun create_invalidState_returnsContractErrorsWithoutClock() {
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(null)
        assertError(AccountErrorCode.ACCOUNT_NOT_FOUND) { service.create(createCommand()) }

        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))
        assertError(AccountErrorCode.ACCOUNT_NOT_ACTIVE) { service.create(createCommand()) }

        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(membershipPort.lockCompany(COMPANY_ID)).thenReturn(false)
        assertError(CompanyErrorCode.COMPANY_NOT_FOUND) { service.create(createCommand()) }

        `when`(membershipPort.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership())
        assertError(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS) { service.create(createCommand()) }

        assertThat(clock.instantCalls).isZero()
        verify(membershipPort, never()).insert(anyInsertCommand())
    }

    @Test
    @DisplayName("create의 DB 활성 소속 충돌은 CM004로 변환하고 cause를 보존한다")
    fun create_uniqueConflict_preservesCause() {
        stubCreateReady()
        val technical = ActiveCompanyMembershipConflictException(ACCOUNT_ID, IllegalStateException("unique"))
        `when`(membershipPort.insert(anyInsertCommand())).thenThrow(technical)

        val exception =
            assertError(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS) {
                service.create(createCommand())
            }

        assertThat(exception.cause).isSameAs(technical)
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("변경 대상 잠금은 hint, 회사, membership 순서이며 재검증 실패를 구분한다")
    fun changeRole_targetLockFailures_returnContractErrorsInOrder() {
        `when`(membershipPort.findById(MEMBERSHIP_ID)).thenReturn(null)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND) { service.changeRole(roleCommand()) }

        val target = membership(role = CompanyRole.AGENT)
        `when`(membershipPort.findById(MEMBERSHIP_ID)).thenReturn(target)
        `when`(membershipPort.lockCompany(COMPANY_ID)).thenReturn(false)
        assertError(CompanyErrorCode.COMPANY_NOT_FOUND) { service.changeRole(roleCommand()) }

        `when`(membershipPort.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(membershipPort.findByIdForUpdate(MEMBERSHIP_ID)).thenReturn(null)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) { service.changeRole(roleCommand()) }

        `when`(membershipPort.findByIdForUpdate(MEMBERSHIP_ID)).thenReturn(target.copy(companyId = COMPANY_ID + 1))
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) { service.changeRole(roleCommand()) }

        val ordered = inOrder(membershipPort)
        ordered.verify(membershipPort, org.mockito.Mockito.atLeastOnce()).findById(MEMBERSHIP_ID)
        ordered.verify(membershipPort, org.mockito.Mockito.atLeastOnce()).lockCompany(COMPANY_ID)
        ordered.verify(membershipPort, org.mockito.Mockito.atLeastOnce()).findByIdForUpdate(MEMBERSHIP_ID)
        assertThat(clock.instantCalls).isZero()
    }

    @Test
    @DisplayName("changeRole은 ACTIVE ADMIN 권한을 확인한 뒤 실제 변경에만 Clock과 update를 사용한다")
    fun changeRole_authorizedChange_updatesWithOneTimestamp() {
        val target = membership(accountId = TARGET_ACCOUNT_ID, role = CompanyRole.AGENT)
        stubLockedTarget(target)
        stubAdminActor()
        `when`(membershipPort.changeRole(anyRoleChangeCommand())).thenReturn(true)

        val result = service.changeRole(roleCommand(nextRole = CompanyRole.VIEWER))

        val captor =
            ArgumentCaptor.forClass(
                PersistenceRoleChangeCommand::class.java,
            )
        verify(membershipPort).changeRole(captureRoleChange(captor))
        assertThat(captor.value.expectedRole).isEqualTo(CompanyRole.AGENT)
        assertThat(captor.value.nextRole).isEqualTo(CompanyRole.VIEWER)
        assertThat(captor.value.updatedAt).isEqualTo(NOW)
        assertThat(result.role).isEqualTo(CompanyRole.VIEWER)
        assertThat(result.updatedAt).isEqualTo(NOW)
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("같은 역할은 권한 확인 후 Clock과 update 없이 기존 결과를 반환한다")
    fun changeRole_sameRole_isAuthorizedNoOp() {
        val target = membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.ADMIN)
        stubLockedTarget(target)
        stubAdminActor(target)

        val result = service.changeRole(roleCommand(nextRole = CompanyRole.ADMIN))

        assertThat(result.updatedAt).isEqualTo(UPDATED_AT)
        assertThat(clock.instantCalls).isZero()
        verify(accountPort).findById(ACTOR_ACCOUNT_ID)
        verify(membershipPort).findActiveByAccountId(ACTOR_ACCOUNT_ID)
        verify(membershipPort, never()).countActiveAdmins(COMPANY_ID)
        verify(membershipPort, never()).changeRole(anyRoleChangeCommand())
    }

    @Test
    @DisplayName("changeRole은 actor Account와 같은 회사 ADMIN 권한을 요구한다")
    fun changeRole_invalidActor_rejectsBeforeClock() {
        val target = membership(accountId = TARGET_ACCOUNT_ID, role = CompanyRole.AGENT)
        stubLockedTarget(target)

        `when`(accountPort.findById(ACTOR_ACCOUNT_ID)).thenReturn(null)
        assertError(AccountErrorCode.ACCOUNT_NOT_FOUND) { service.changeRole(roleCommand()) }

        `when`(accountPort.findById(ACTOR_ACCOUNT_ID)).thenReturn(account(AccountStatus.WITHDRAWN, ACTOR_ACCOUNT_ID))
        assertError(AccountErrorCode.ACCOUNT_NOT_ACTIVE) { service.changeRole(roleCommand()) }

        `when`(accountPort.findById(ACTOR_ACCOUNT_ID)).thenReturn(account(id = ACTOR_ACCOUNT_ID))
        `when`(membershipPort.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(null)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) { service.changeRole(roleCommand()) }

        `when`(membershipPort.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(
            membership(accountId = ACTOR_ACCOUNT_ID, companyId = COMPANY_ID + 1, role = CompanyRole.ADMIN),
        )
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) { service.changeRole(roleCommand()) }

        `when`(membershipPort.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(
            membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.AGENT),
        )
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) { service.changeRole(roleCommand()) }
        assertThat(clock.instantCalls).isZero()
    }

    @Test
    @DisplayName("마지막 ADMIN 강등은 차단하고 두 명이면 허용한다")
    fun changeRole_adminDemotion_protectsLastAdmin() {
        val target = membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.ADMIN)
        stubLockedTarget(target)
        stubAdminActor(target)
        `when`(membershipPort.countActiveAdmins(COMPANY_ID)).thenReturn(1)

        assertError(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED) {
            service.changeRole(roleCommand(nextRole = CompanyRole.VIEWER))
        }
        assertThat(clock.instantCalls).isZero()

        `when`(membershipPort.countActiveAdmins(COMPANY_ID)).thenReturn(2)
        `when`(membershipPort.changeRole(anyRoleChangeCommand())).thenReturn(true)
        assertThat(service.changeRole(roleCommand(nextRole = CompanyRole.VIEWER)).role).isEqualTo(CompanyRole.VIEWER)
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("종료 소속 역할 변경과 조건부 update 실패는 상태 충돌로 처리한다")
    fun changeRole_endedOrConditionalFailure_rejects() {
        val ended = membership(accountId = TARGET_ACCOUNT_ID, role = CompanyRole.AGENT, status = CompanyMembershipStatus.LEFT)
        stubLockedTarget(ended)
        stubAdminActor()
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE) { service.changeRole(roleCommand()) }
        assertThat(clock.instantCalls).isZero()

        val active = membership(accountId = TARGET_ACCOUNT_ID, role = CompanyRole.AGENT)
        stubLockedTarget(active)
        `when`(membershipPort.changeRole(anyRoleChangeCommand())).thenReturn(false)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) { service.changeRole(roleCommand()) }
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("leave는 자기 ACTIVE 소속만 실제 종료하고 한 시각을 종료·수정 시각에 사용한다")
    fun leave_activeSelf_endsWithOneTimestamp() {
        val target = membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.VIEWER)
        stubLockedTarget(target)
        `when`(accountPort.findById(ACTOR_ACCOUNT_ID)).thenReturn(account(id = ACTOR_ACCOUNT_ID))
        `when`(membershipPort.end(anyEndCommand())).thenReturn(true)

        val result = service.leave(CompanyMembershipLeaveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))

        val captor = ArgumentCaptor.forClass(CompanyMembershipEndCommand::class.java)
        verify(membershipPort).end(captureEnd(captor))
        assertThat(captor.value.targetStatus).isEqualTo(CompanyMembershipStatus.LEFT)
        assertThat(captor.value.endedAt).isEqualTo(NOW)
        assertThat(captor.value.updatedAt).isEqualTo(NOW)
        assertThat(result.status).isEqualTo(CompanyMembershipStatus.LEFT)
        assertThat(result.updatedAt).isEqualTo(NOW)
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("leave의 LEFT 반복은 시각을 보존하고 REMOVED와 타인 대상은 거부한다")
    fun leave_terminalStates_preservesIdempotency() {
        val left = membership(accountId = ACTOR_ACCOUNT_ID, status = CompanyMembershipStatus.LEFT)
        stubLockedTarget(left)
        val result = service.leave(CompanyMembershipLeaveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        assertThat(result.updatedAt).isEqualTo(UPDATED_AT)
        assertThat(result.endedAt).isEqualTo(ENDED_AT)
        assertThat(clock.instantCalls).isZero()
        verifyNoInteractions(accountPort)
        verify(membershipPort, never()).end(anyEndCommand())

        val removed = membership(accountId = ACTOR_ACCOUNT_ID, status = CompanyMembershipStatus.REMOVED)
        stubLockedTarget(removed)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) {
            service.leave(CompanyMembershipLeaveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }

        val other = membership(accountId = TARGET_ACCOUNT_ID)
        stubLockedTarget(other)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.leave(CompanyMembershipLeaveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isZero()
    }

    @Test
    @DisplayName("leave는 마지막 ADMIN과 조건부 종료 실패를 각각 거부한다")
    fun leave_adminAndConditionalFailure_rejects() {
        val target = membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.ADMIN)
        stubLockedTarget(target)
        `when`(accountPort.findById(ACTOR_ACCOUNT_ID)).thenReturn(account(id = ACTOR_ACCOUNT_ID))
        `when`(membershipPort.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        assertError(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED) {
            service.leave(CompanyMembershipLeaveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isZero()

        `when`(membershipPort.countActiveAdmins(COMPANY_ID)).thenReturn(2)
        `when`(membershipPort.end(anyEndCommand())).thenReturn(false)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) {
            service.leave(CompanyMembershipLeaveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("remove는 self remove를 금지하고 ADMIN만 다른 ACTIVE 소속을 종료한다")
    fun remove_authorizedAdmin_enforcesSelfRuleAndEndsTarget() {
        val self = membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.ADMIN)
        stubLockedTarget(self)
        assertError(CompanyMembershipErrorCode.SELF_REMOVE_FORBIDDEN) {
            service.remove(CompanyMembershipRemoveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isZero()

        val target = membership(accountId = TARGET_ACCOUNT_ID, role = CompanyRole.VIEWER)
        stubLockedTarget(target)
        stubAdminActor()
        `when`(membershipPort.end(anyEndCommand())).thenReturn(true)
        val result = service.remove(CompanyMembershipRemoveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))

        assertThat(result.status).isEqualTo(CompanyMembershipStatus.REMOVED)
        assertThat(result.endedByAccountId).isEqualTo(ACTOR_ACCOUNT_ID)
        assertThat(result.updatedAt).isEqualTo(NOW)
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("remove의 REMOVED 반복은 권한 확인 후 시각을 보존하고 LEFT는 충돌한다")
    fun remove_terminalStates_authorizesBeforeIdempotency() {
        val removed = membership(accountId = TARGET_ACCOUNT_ID, status = CompanyMembershipStatus.REMOVED)
        stubLockedTarget(removed)
        stubAdminActor()
        val result = service.remove(CompanyMembershipRemoveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        assertThat(result.updatedAt).isEqualTo(UPDATED_AT)
        assertThat(clock.instantCalls).isZero()
        verify(accountPort).findById(ACTOR_ACCOUNT_ID)
        verify(membershipPort, never()).end(anyEndCommand())

        val left = membership(accountId = TARGET_ACCOUNT_ID, status = CompanyMembershipStatus.LEFT)
        stubLockedTarget(left)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) {
            service.remove(CompanyMembershipRemoveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isZero()
    }

    @Test
    @DisplayName("remove는 마지막 ADMIN과 조건부 종료 실패를 각각 거부한다")
    fun remove_adminAndConditionalFailure_rejects() {
        val target = membership(accountId = TARGET_ACCOUNT_ID, role = CompanyRole.ADMIN)
        stubLockedTarget(target)
        stubAdminActor()
        `when`(membershipPort.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        assertError(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED) {
            service.remove(CompanyMembershipRemoveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isZero()

        `when`(membershipPort.countActiveAdmins(COMPANY_ID)).thenReturn(2)
        `when`(membershipPort.end(anyEndCommand())).thenReturn(false)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) {
            service.remove(CompanyMembershipRemoveCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID))
        }
        assertThat(clock.instantCalls).isOne()
    }

    @Test
    @DisplayName("findActive는 단순 조회하고 requireRole만 Account 상태와 역할 포함 관계를 검증한다")
    fun queries_separateStoredMembershipFromEffectiveAuthorization() {
        val active = membership(role = CompanyRole.AGENT)
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(active)
        assertThat(service.findActive(ACCOUNT_ID)?.id).isEqualTo(MEMBERSHIP_ID)
        verifyNoInteractions(accountPort)

        `when`(accountPort.findById(ACCOUNT_ID)).thenReturn(account(AccountStatus.SUSPENDED))
        assertError(AccountErrorCode.ACCOUNT_NOT_ACTIVE) { service.requireRole(ACCOUNT_ID, CompanyRole.VIEWER) }

        `when`(accountPort.findById(ACCOUNT_ID)).thenReturn(account())
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(null)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.requireRole(ACCOUNT_ID, CompanyRole.VIEWER)
        }

        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(active)
        assertThat(service.requireRole(ACCOUNT_ID, CompanyRole.VIEWER).role).isEqualTo(CompanyRole.AGENT)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.requireRole(ACCOUNT_ID, CompanyRole.ADMIN)
        }
    }

    @Test
    @DisplayName("모든 공개 ID 입력은 포트 호출 전에 양수인지 검사한다")
    fun operations_nonPositiveIds_rejectBeforePorts() {
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.create(createCommand().copy(accountId = 0)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.create(createCommand().copy(companyId = 0)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.changeRole(roleCommand().copy(actorAccountId = 0)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.changeRole(roleCommand().copy(membershipId = 0)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.leave(CompanyMembershipLeaveCommand(0, MEMBERSHIP_ID)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.remove(CompanyMembershipRemoveCommand(0, MEMBERSHIP_ID)) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.findActive(0) }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.requireRole(0, CompanyRole.VIEWER) }
        verifyNoInteractions(accountPort, membershipPort)
        assertThat(clock.instantCalls).isZero()
    }

    private fun stubCreateReady() {
        `when`(accountPort.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account())
        `when`(membershipPort.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(membershipPort.findActiveByAccountId(ACCOUNT_ID)).thenReturn(null)
    }

    private fun stubLockedTarget(target: CompanyMembershipRecord) {
        `when`(membershipPort.findById(MEMBERSHIP_ID)).thenReturn(target)
        `when`(membershipPort.lockCompany(target.companyId)).thenReturn(true)
        `when`(membershipPort.findByIdForUpdate(MEMBERSHIP_ID)).thenReturn(target)
    }

    private fun stubAdminActor(
        actorMembership: CompanyMembershipRecord =
            membership(accountId = ACTOR_ACCOUNT_ID, role = CompanyRole.ADMIN),
    ) {
        `when`(accountPort.findById(ACTOR_ACCOUNT_ID)).thenReturn(account(id = ACTOR_ACCOUNT_ID))
        `when`(membershipPort.findActiveByAccountId(ACTOR_ACCOUNT_ID)).thenReturn(actorMembership)
    }

    private fun createCommand(): CompanyMembershipCreateCommand =
        CompanyMembershipCreateCommand(
            accountId = ACCOUNT_ID,
            companyId = COMPANY_ID,
            role = CompanyRole.ADMIN,
            jobTitle = "  팀장  ",
            department = "  영업팀  ",
        )

    private fun roleCommand(nextRole: CompanyRole = CompanyRole.VIEWER): CompanyMembershipRoleChangeCommand =
        CompanyMembershipRoleChangeCommand(ACTOR_ACCOUNT_ID, MEMBERSHIP_ID, nextRole)

    private fun account(
        status: AccountStatus = AccountStatus.ACTIVE,
        id: Long = ACCOUNT_ID,
    ): AccountRecord =
        AccountRecord(
            id = id,
            email = Email.of("account-$id@example.com"),
            passwordHash = "encoded-hash",
            name = null,
            mobilePhone = null,
            profileImageUrl = null,
            emailVerifiedAt = null,
            twoFactorEnabled = false,
            status = status,
            createdAt = CREATED_AT,
            updatedAt = UPDATED_AT,
            deletedAt = null,
        )

    private fun membership(
        id: Long = MEMBERSHIP_ID,
        accountId: Long = ACCOUNT_ID,
        companyId: Long = COMPANY_ID,
        role: CompanyRole = CompanyRole.VIEWER,
        jobTitle: String? = null,
        department: String? = null,
        status: CompanyMembershipStatus = CompanyMembershipStatus.ACTIVE,
        createdAt: OffsetDateTime = CREATED_AT,
    ): CompanyMembershipRecord =
        CompanyMembershipRecord(
            id = id,
            accountId = accountId,
            companyId = companyId,
            role = role,
            jobTitle = jobTitle,
            department = department,
            status = status,
            joinedAt = JOINED_AT,
            endedAt = if (status == CompanyMembershipStatus.ACTIVE) null else ENDED_AT,
            endedByAccountId = if (status == CompanyMembershipStatus.ACTIVE) null else ACTOR_ACCOUNT_ID,
            createdAt = createdAt,
            updatedAt = UPDATED_AT,
        )

    private fun assertError(
        expected: ErrorCode,
        block: () -> Unit,
    ): MateException {
        val exception = assertThrows<MateException>(block)
        assertThat(exception.errorCode).isEqualTo(expected)
        return exception
    }

    private fun anyInsertCommand(): CompanyMembershipInsertCommand {
        ArgumentMatchers.any<CompanyMembershipInsertCommand>()
        return CompanyMembershipInsertCommand(
            accountId = 1,
            companyId = 1,
            role = CompanyRole.VIEWER,
            jobTitle = null,
            department = null,
            joinedAt = NOW,
            createdAt = NOW,
        )
    }

    private fun anyRoleChangeCommand(): PersistenceRoleChangeCommand {
        ArgumentMatchers.any<PersistenceRoleChangeCommand>()
        return PersistenceRoleChangeCommand(
            membershipId = 1,
            expectedRole = CompanyRole.VIEWER,
            nextRole = CompanyRole.AGENT,
            updatedAt = NOW,
        )
    }

    private fun anyEndCommand(): CompanyMembershipEndCommand {
        ArgumentMatchers.any<CompanyMembershipEndCommand>()
        return CompanyMembershipEndCommand(
            membershipId = 1,
            joinedAt = JOINED_AT,
            targetStatus = CompanyMembershipStatus.LEFT,
            endedAt = NOW,
            endedByAccountId = 1,
            updatedAt = NOW,
        )
    }

    private fun captureInsert(captor: ArgumentCaptor<CompanyMembershipInsertCommand>): CompanyMembershipInsertCommand {
        captor.capture()
        return anyInsertCommandFallback()
    }

    private fun captureRoleChange(captor: ArgumentCaptor<PersistenceRoleChangeCommand>): PersistenceRoleChangeCommand {
        captor.capture()
        return anyRoleChangeCommandFallback()
    }

    private fun captureEnd(captor: ArgumentCaptor<CompanyMembershipEndCommand>): CompanyMembershipEndCommand {
        captor.capture()
        return anyEndCommandFallback()
    }

    private fun anyInsertCommandFallback(): CompanyMembershipInsertCommand =
        CompanyMembershipInsertCommand(1, 1, CompanyRole.VIEWER, null, null, NOW, NOW)

    private fun anyRoleChangeCommandFallback() =
        PersistenceRoleChangeCommand(
            membershipId = 1,
            expectedRole = CompanyRole.VIEWER,
            nextRole = CompanyRole.AGENT,
            updatedAt = NOW,
        )

    private fun anyEndCommandFallback(): CompanyMembershipEndCommand =
        CompanyMembershipEndCommand(1, JOINED_AT, CompanyMembershipStatus.LEFT, NOW, 1, NOW)

    private class CountingClock(
        private val fixedInstant: Instant,
        private val fixedZone: ZoneId,
    ) : Clock() {
        var instantCalls: Int = 0
            private set
        var beforeInstant: (() -> Unit)? = null

        override fun getZone(): ZoneId = fixedZone

        override fun withZone(zone: ZoneId): Clock = CountingClock(fixedInstant, zone)

        override fun instant(): Instant {
            beforeInstant?.invoke()
            instantCalls += 1
            return fixedInstant
        }
    }

    companion object {
        private const val ACCOUNT_ID = 11L
        private const val ACTOR_ACCOUNT_ID = 12L
        private const val TARGET_ACCOUNT_ID = 13L
        private const val COMPANY_ID = 21L
        private const val MEMBERSHIP_ID = 31L
        private val JOINED_AT = OffsetDateTime.parse("2026-08-08T08:00:00Z")
        private val CREATED_AT = OffsetDateTime.parse("2026-08-08T08:30:00Z")
        private val UPDATED_AT = OffsetDateTime.parse("2026-08-08T09:00:00Z")
        private val ENDED_AT = OffsetDateTime.parse("2026-08-08T09:30:00Z")
        private val NOW = OffsetDateTime.parse("2026-08-08T10:00:00Z")
    }
}
