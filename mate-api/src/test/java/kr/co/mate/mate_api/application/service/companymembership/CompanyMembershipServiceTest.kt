package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPermissionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPermissionReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDeparturePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPositionChangeCommand as PersistencePositionChangeCommand

class CompanyMembershipServiceTest {
    private lateinit var queries: CompanyMembershipQueryPort
    private lateinit var transactions: CompanyMembershipTransactionPort
    private lateinit var positions: CompanyPositionPort
    private lateinit var actors: CompanyMembershipActorLoader
    private lateinit var service: CompanyMembershipMutationService

    @BeforeEach
    fun setUp() {
        queries = mock(CompanyMembershipQueryPort::class.java)
        transactions = mock(CompanyMembershipTransactionPort::class.java)
        positions = mock(CompanyPositionPort::class.java)
        actors = mock(CompanyMembershipActorLoader::class.java)
        val departure = mock(CompanyMergeMemberDeparturePort::class.java)
        service = CompanyMembershipMutationService(queries, transactions, positions, actors, departure, CLOCK)
    }

    @Test
    fun `lower-rank permission change writes the validated final set`() {
        val target = membership(2L, 20L, viewer())
        val actor = membership(1L, 10L, admin())
        val updated = target.copy(permissions = agent(), version = 2L)
        stubLock(target)
        `when`(actors.loadActive(10L)).thenReturn(actor)
        `when`(transactions.replacePermissions(anyPermissionReplace())).thenReturn(true)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        `when`(queries.findById(target.id)).thenReturn(target, updated)

        val result = service.changePermissions(permissionCommand(actor.accountId, target, agent()))

        assertThat(result.version).isEqualTo(2L)
        assertThat(result.permissions).isEqualTo(agent().toSet())
        verify(transactions).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `cross-company actor and inactive actor are rejected before persistence`() {
        val target = membership(2L, 20L, viewer())
        stubLock(target)
        `when`(actors.loadActive(10L)).thenReturn(membership(1L, 10L, admin(), OTHER_COMPANY_ID))

        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePermissions(permissionCommand(10L, target, agent()))
        }
        verify(transactions, never()).replacePermissions(anyPermissionReplace())

        val inactiveTarget = target.copy(id = 3L)
        stubLock(inactiveTarget)
        `when`(actors.loadActive(11L)).thenThrow(MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE))

        assertError(AccountErrorCode.ACCOUNT_NOT_ACTIVE) {
            service.changePermissions(permissionCommand(11L, inactiveTarget, agent()))
        }
        verify(transactions, never()).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `ended target cannot be changed even when actor has permission`() {
        val target = membership(2L, 20L, viewer(), status = CompanyMembershipStatus.LEFT)
        stubLock(target)

        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE) {
            service.changePermissions(permissionCommand(10L, target, agent()))
        }
        verify(actors, never()).loadActive(10L)
        verify(transactions, never()).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `unknown and duplicate permission codes are rejected without write`() {
        val target = membership(2L, 20L, viewer())
        stubLock(target)
        `when`(actors.loadActive(10L)).thenReturn(membership(1L, 10L, admin()))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            service.changePermissions(
                CompanyMembershipPermissionChangeCommand(10L, target.id, target.version, codes(viewer()) + "UNKNOWN"),
            )
        }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            service.changePermissions(
                CompanyMembershipPermissionChangeCommand(
                    10L,
                    target.id,
                    target.version,
                    codes(viewer()) + CompanyPermission.COMPANY_INFORMATION_VIEW.name,
                ),
            )
        }
        verify(transactions, never()).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `same-rank higher-rank representative and admin promotion all stop before write`() {
        val sameRankActor =
            membership(
                1L,
                10L,
                CompanyPermissionSet.of(
                    agent().toSet() +
                        setOf(
                            CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE,
                            CompanyPermission.COMPANY_MERGE_REQUEST,
                        ),
                ),
            )
        val sameRank = membership(2L, 20L, agent())
        stubLock(sameRank)
        `when`(actors.loadActive(sameRankActor.accountId)).thenReturn(sameRankActor)
        val anotherAgent = plus(agent(), CompanyPermission.COMPANY_MERGE_REQUEST)
        assertError(CompanyMembershipErrorCode.TARGET_APPROVAL_REQUIRED) {
            service.changePermissions(permissionCommand(sameRankActor.accountId, sameRank, anotherAgent))
        }

        val higherRank = membership(3L, 30L, admin())
        val delegatedAgent = membership(4L, 40L, plus(agent(), CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE))
        stubLock(higherRank)
        `when`(actors.loadActive(delegatedAgent.accountId)).thenReturn(delegatedAgent)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePermissions(permissionCommand(delegatedAgent.accountId, higherRank, viewer()))
        }

        val adminActor = membership(7L, 70L, admin())
        val representative = representative(5L, 50L)
        stubLock(representative)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePermissions(permissionCommand(delegatedAgent.accountId, representative, viewer()))
        }
        `when`(actors.loadActive(adminActor.accountId)).thenReturn(adminActor)
        assertError(CompanyMembershipErrorCode.TARGET_APPROVAL_REQUIRED) {
            service.changePermissions(permissionCommand(adminActor.accountId, representative, viewer()))
        }

        val promote = membership(6L, 60L, viewer())
        stubLock(promote)
        assertError(CompanyMembershipErrorCode.TARGET_APPROVAL_REQUIRED) {
            service.changePermissions(permissionCommand(adminActor.accountId, promote, admin()))
        }
        verify(transactions, never()).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `same final permission is a no-op and does not increment version`() {
        val target = membership(2L, 20L, viewer())
        stubLock(target)
        `when`(actors.loadActive(10L)).thenReturn(membership(1L, 10L, admin()))

        val result = service.changePermissions(permissionCommand(10L, target, viewer()))

        assertThat(result.version).isEqualTo(target.version)
        verify(transactions, never()).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `structural policy is enforced before same-value permission and position no-op`() {
        val delegated =
            membership(
                1L,
                10L,
                CompanyPermissionSet.of(
                    agent().toSet() +
                        setOf(
                            CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE,
                            CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT,
                        ),
                ),
            )
        val peer = membership(2L, 20L, agent())
        stubLock(peer)
        `when`(actors.loadActive(delegated.accountId)).thenReturn(delegated)
        assertThat(
            service.changePermissions(permissionCommand(delegated.accountId, peer, peer.permissions)).version,
        ).isEqualTo(peer.version)
        assertThat(service.changePosition(positionCommand(delegated.accountId, peer, peer.positionId)).version).isEqualTo(peer.version)

        val representative = representative(3L, 30L)
        stubLock(representative)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePermissions(permissionCommand(delegated.accountId, representative, representative.permissions))
        }
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePosition(positionCommand(delegated.accountId, representative, representative.positionId))
        }

        val adminActor = membership(4L, 40L, admin())
        `when`(actors.loadActive(adminActor.accountId)).thenReturn(adminActor)
        assertThat(
            service.changePermissions(permissionCommand(adminActor.accountId, representative, representative.permissions)).version,
        ).isEqualTo(representative.version)
        assertThat(
            service.changePosition(positionCommand(adminActor.accountId, representative, representative.positionId)).version,
        ).isEqualTo(representative.version)

        verify(transactions, never()).replacePermissions(anyPermissionReplace())
        verify(transactions, never()).changePosition(anyPositionChange())
    }

    @Test
    fun `position change validates leaf company scope and representative policy`() {
        val target = membership(2L, 20L, viewer())
        val noLeafActor = membership(1L, 10L, viewer())
        stubLock(target)
        `when`(actors.loadActive(noLeafActor.accountId)).thenReturn(noLeafActor)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePosition(positionCommand(noLeafActor.accountId, target, 9L))
        }

        val adminActor = membership(3L, 30L, admin())
        `when`(actors.loadActive(adminActor.accountId)).thenReturn(adminActor)
        `when`(positions.findActiveById(COMPANY_ID, 9L)).thenReturn(null)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND) {
            service.changePosition(positionCommand(adminActor.accountId, target, 9L))
        }

        `when`(positions.findActiveById(COMPANY_ID, 10L)).thenReturn(position(10L, "대표자", CompanyPositionType.REPRESENTATIVE))
        val delegatedAgent = membership(5L, 50L, plus(agent(), CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT))
        `when`(actors.loadActive(delegatedAgent.accountId)).thenReturn(delegatedAgent)
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePosition(positionCommand(delegatedAgent.accountId, target, 10L))
        }
        assertError(CompanyMembershipErrorCode.TARGET_APPROVAL_REQUIRED) {
            service.changePosition(positionCommand(adminActor.accountId, target, 10L))
        }

        val representative = representative(4L, 40L)
        stubLock(representative)
        `when`(positions.findActiveById(COMPANY_ID, 11L)).thenReturn(position(11L, "사원"))
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePosition(positionCommand(delegatedAgent.accountId, representative, 11L))
        }
        assertError(CompanyMembershipErrorCode.TARGET_APPROVAL_REQUIRED) {
            service.changePosition(positionCommand(adminActor.accountId, representative, 11L))
        }
        verify(transactions, never()).changePosition(anyPositionChange())
    }

    @Test
    fun `lower-rank position change writes once while same position is no-op`() {
        val actor = membership(1L, 10L, admin())
        val target = membership(2L, 20L, viewer())
        val next = position(9L, "대리")
        val updated = target.copy(positionId = next.id, positionName = next.name, version = 2L)
        stubLock(target)
        `when`(actors.loadActive(actor.accountId)).thenReturn(actor)
        `when`(positions.findActiveById(COMPANY_ID, next.id)).thenReturn(next)
        `when`(transactions.changePosition(anyPositionChange())).thenReturn(true)
        `when`(queries.findById(target.id)).thenReturn(target, updated)

        assertThat(service.changePosition(positionCommand(actor.accountId, target, next.id)).positionId).isEqualTo(next.id)
        verify(transactions).changePosition(anyPositionChange())

        val noOp = target.copy(id = 3L)
        stubLock(noOp)
        val result = service.changePosition(positionCommand(actor.accountId, noOp, noOp.positionId))
        assertThat(result.version).isEqualTo(noOp.version)
        verify(transactions, times(1)).changePosition(anyPositionChange())
    }

    @Test
    fun `self-demotion can only remove current permissions`() {
        val target = membership(2L, 20L, agent())
        stubLock(target)
        `when`(actors.loadActive(target.accountId)).thenReturn(target)
        val escalated = plus(agent(), CompanyPermission.COMPANY_POSITION_MANAGE)

        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.selfDemote(selfCommand(target, escalated))
        }
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            service.selfDemote(selfCommand(target, viewer(), positionId = 9L))
        }
        verify(transactions, never()).replaceState(anyStateReplace())
    }

    @Test
    fun `self-demotion writes reduced state and last admin cannot self-demote`() {
        val target = membership(2L, 20L, admin())
        val updated = target.copy(permissions = agent(), version = 2L)
        stubLock(target)
        `when`(actors.loadActive(target.accountId)).thenReturn(target)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(2, 1)
        `when`(transactions.replaceState(anyStateReplace())).thenReturn(true)
        `when`(queries.findById(target.id)).thenReturn(target, updated)

        assertThat(service.selfDemote(selfCommand(target, agent())).role.name).isEqualTo("AGENT")
        verify(transactions).replaceState(anyStateReplace())

        val lastAdmin = target.copy(id = 3L)
        stubLock(lastAdmin)
        `when`(actors.loadActive(lastAdmin.accountId)).thenReturn(lastAdmin)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        assertError(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED) {
            service.selfDemote(selfCommand(lastAdmin, viewer()))
        }
    }

    @Test
    fun `representative self-demotion requires custom position and another admin`() {
        val target = representative(2L, 20L)
        stubLock(target)
        `when`(actors.loadActive(target.accountId)).thenReturn(target)

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            service.selfDemote(selfCommand(target, viewer()))
        }

        `when`(positions.findActiveById(COMPANY_ID, 9L)).thenReturn(position(9L, "사원"))
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        assertError(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED) {
            service.selfDemote(selfCommand(target, viewer(), positionId = 9L))
        }
        verify(transactions, never()).replaceState(anyStateReplace())
    }

    @Test
    fun `last admin cannot leave and LEFT replay ignores a later unrelated membership`() {
        val active = membership(2L, 20L, admin())
        stubLock(active)
        `when`(actors.loadActive(active.accountId)).thenReturn(active)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        assertError(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED) {
            service.leave(CompanyMembershipLeaveCommand(active.accountId, active.id, active.version))
        }
        verify(transactions, never()).end(anyEnd())

        val left = active.copy(id = 3L, status = CompanyMembershipStatus.LEFT, version = 2L, endedAt = NOW)
        stubLock(left)
        `when`(actors.loadActive(left.accountId)).thenThrow(MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN))

        assertThat(service.leave(CompanyMembershipLeaveCommand(left.accountId, left.id, left.version)).status)
            .isEqualTo(CompanyMembershipStatus.LEFT)
        verify(transactions, never()).end(anyEnd())
    }

    @Test
    fun `active non-admin can leave and authorized higher-rank actor can remove lower target`() {
        val leaver = membership(2L, 20L, viewer())
        val left = leaver.copy(status = CompanyMembershipStatus.LEFT, version = 2L, endedAt = NOW)
        stubLock(leaver)
        `when`(actors.loadActive(leaver.accountId)).thenReturn(leaver)
        `when`(transactions.end(anyEnd())).thenReturn(true)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        `when`(queries.findById(leaver.id)).thenReturn(leaver, left)

        assertThat(service.leave(CompanyMembershipLeaveCommand(leaver.accountId, leaver.id, leaver.version)).status)
            .isEqualTo(CompanyMembershipStatus.LEFT)

        val target = membership(3L, 30L, viewer())
        val removed = target.copy(status = CompanyMembershipStatus.REMOVED, version = 2L, endedAt = NOW)
        val actor = membership(4L, 40L, admin())
        stubLock(target)
        `when`(actors.loadActive(actor.accountId)).thenReturn(actor)
        `when`(queries.findById(target.id)).thenReturn(target, removed)

        assertThat(service.remove(CompanyMembershipRemoveCommand(actor.accountId, target.id, target.version)).status)
            .isEqualTo(CompanyMembershipStatus.REMOVED)
        verify(transactions, times(2)).end(anyEnd())
    }

    @Test
    fun `remove replay keeps authorization and lifecycle conflicts are stable`() {
        val removed = membership(2L, 20L, viewer(), status = CompanyMembershipStatus.REMOVED).copy(version = 2L, endedAt = NOW)
        val actor = membership(1L, 10L, admin())
        stubLock(removed)
        `when`(actors.loadActive(actor.accountId)).thenReturn(actor)

        assertThat(service.remove(CompanyMembershipRemoveCommand(actor.accountId, removed.id, removed.version)).status)
            .isEqualTo(CompanyMembershipStatus.REMOVED)
        verify(transactions, never()).end(anyEnd())

        val revokedReplay = removed.copy(id = 3L)
        stubLock(revokedReplay)
        `when`(actors.loadActive(11L)).thenReturn(membership(4L, 11L, viewer()))
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.remove(CompanyMembershipRemoveCommand(11L, revokedReplay.id, revokedReplay.version))
        }

        val left = removed.copy(id = 5L, status = CompanyMembershipStatus.LEFT)
        stubLock(left)
        assertError(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT) {
            service.remove(CompanyMembershipRemoveCommand(actor.accountId, left.id, left.version))
        }
        verify(transactions, never()).end(anyEnd())
    }

    @Test
    fun `delegated remover cannot remove a higher-rank sole admin`() {
        val target = membership(2L, 20L, admin())
        val actor = membership(1L, 10L, plus(agent(), CompanyPermission.COMPANY_MEMBER_REMOVE))
        stubLock(target)
        `when`(actors.loadActive(actor.accountId)).thenReturn(actor)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)

        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.remove(CompanyMembershipRemoveCommand(actor.accountId, target.id, target.version))
        }
        verify(transactions, never()).end(anyEnd())
    }

    @Test
    fun `stale version is rejected before policy and no-op handling`() {
        val target = membership(2L, 20L, viewer())
        `when`(queries.findById(target.id)).thenReturn(target)
        `when`(transactions.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(transactions.findByIdForUpdate(target.id)).thenReturn(target)

        assertError(CompanyMembershipErrorCode.STALE_MEMBERSHIP_VERSION) {
            service.changePermissions(permissionCommand(10L, target, viewer()).copy(expectedVersion = 99L))
        }
        verify(actors, never()).loadActive(10L)
    }

    @Test
    fun `identical permissions do not bypass self ban or missing action leaf`() {
        val target = membership(2L, 20L, viewer())
        stubLock(target)
        assertError(CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN) {
            service.changePermissions(permissionCommand(target.accountId, target, target.permissions))
        }
        `when`(actors.loadActive(10L)).thenReturn(membership(1L, 10L, viewer()))
        assertError(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            service.changePermissions(permissionCommand(10L, target, target.permissions))
        }
        verify(transactions, never()).replacePermissions(anyPermissionReplace())
    }

    @Test
    fun `last representative can release position and retain ADMIN`() {
        val target = representative(2L, 20L)
        val updated = target.copy(positionId = 9L, positionName = "사원", positionType = CompanyPositionType.CUSTOM, version = 2L)
        stubLock(target)
        `when`(actors.loadActive(target.accountId)).thenReturn(target)
        `when`(positions.findActiveById(COMPANY_ID, 9L)).thenReturn(position(9L, "사원"))
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        `when`(transactions.replaceState(anyStateReplace())).thenReturn(true)
        `when`(queries.findById(target.id)).thenReturn(target, updated)

        val result = service.selfDemote(selfCommand(target, admin(), 9L))
        assertThat(result.version).isEqualTo(2)
        assertThat(result.permissions).isEqualTo(admin().toSet())
        verify(transactions).replaceState(anyStateReplace())
    }

    @Test
    fun `ADMIN identical self demotion is no-op but ordinary self position editing remains forbidden`() {
        val target = membership(2L, 20L, admin())
        stubLock(target)
        `when`(actors.loadActive(target.accountId)).thenReturn(target)
        assertThat(service.selfDemote(selfCommand(target, admin())).version).isEqualTo(1)
        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) { service.selfDemote(selfCommand(target, admin(), target.positionId)) }
        verify(transactions, never()).replaceState(anyStateReplace())
    }

    @Test
    fun `self representative appointment requires no representative and latest repeat writes nothing`() {
        val target = membership(2L, 20L, admin())
        val rep = position(3L, "대표자", CompanyPositionType.REPRESENTATIVE)
        val updated = target.copy(positionId = rep.id, positionName = rep.name, positionType = rep.type, version = 2L)
        stubLock(target)
        `when`(actors.loadActive(target.accountId)).thenReturn(target)
        `when`(positions.findActiveById(COMPANY_ID, rep.id)).thenReturn(rep)
        `when`(queries.countActiveRepresentatives(COMPANY_ID)).thenReturn(1)
        assertError(CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN) {
            service.changePosition(positionCommand(target.accountId, target, rep.id))
        }
        `when`(queries.countActiveRepresentatives(COMPANY_ID)).thenReturn(0)
        `when`(transactions.changePosition(anyPositionChange())).thenReturn(true)
        `when`(queries.findById(target.id)).thenReturn(target, updated)
        assertThat(service.changePosition(positionCommand(target.accountId, target, rep.id)).version).isEqualTo(2)
        stubLock(updated)
        `when`(actors.loadActive(target.accountId)).thenReturn(updated)
        `when`(queries.countActiveRepresentatives(COMPANY_ID)).thenReturn(1)
        assertThat(service.changePosition(positionCommand(updated.accountId, updated, rep.id)).version).isEqualTo(2)
        verify(transactions, times(1)).changePosition(anyPositionChange())
    }

    @ParameterizedTest(name = "{0} end time: {1}")
    @CsvSource(
        "LEFT,clock",
        "REMOVED,clock",
        "LEFT,equality",
        "REMOVED,equality",
        "LEFT,joined",
        "REMOVED,joined",
        "LEFT,created",
        "REMOVED,created",
        "LEFT,updated",
        "REMOVED,updated",
        "LEFT,offset-clock",
        "REMOVED,offset-clock",
        "LEFT,offset-stored",
        "REMOVED,offset-stored",
        "LEFT,clock-micros",
        "REMOVED,clock-micros",
        "LEFT,next-stored-micro",
        "REMOVED,next-stored-micro",
    )
    fun `lifecycle end persists exact ordered command and replay never rewrites it`(
        status: CompanyMembershipStatus,
        scenario: String,
    ) {
        // 요청 시각, 잠긴 가입·생성·수정 시각, 기대 시각을 각각 명시한다. 저장 값은 마이크로초 단위다.
        val future = NOW.plusSeconds(1)
        val east = ZoneOffset.ofHours(9)
        val west = ZoneOffset.ofHours(-9)
        val (requested, joinedAt, createdAt, updatedAt, expected) =
            when (scenario) {
                "clock" -> listOf(future, NOW, NOW, NOW, future)
                "equality" -> listOf(NOW, NOW, NOW, NOW, NOW)
                "joined" -> listOf(NOW, future, NOW, NOW, future)
                "created" -> listOf(NOW, NOW, future, NOW, future)
                "updated" -> listOf(NOW, NOW, NOW, future, future)
                "offset-clock" ->
                    listOf(
                        future.withOffsetSameInstant(west),
                        NOW.withOffsetSameInstant(east),
                        NOW,
                        NOW,
                        future.withOffsetSameInstant(west),
                    )
                "offset-stored" ->
                    listOf(
                        NOW.withOffsetSameInstant(east),
                        NOW,
                        NOW,
                        future.withOffsetSameInstant(west),
                        future.withOffsetSameInstant(west),
                    )
                "clock-micros" -> listOf(NOW.plusNanos(1_999), NOW, NOW, NOW, NOW.plusNanos(1_000))
                "next-stored-micro" -> listOf(NOW.plusNanos(1_999), NOW, NOW, NOW.plusNanos(2_000), NOW.plusNanos(2_000))
                else -> error("Unknown time scenario")
            }
        service =
            CompanyMembershipMutationService(
                queries,
                transactions,
                positions,
                actors,
                mock(CompanyMergeMemberDeparturePort::class.java),
                Clock.fixed(requested.toInstant(), requested.offset),
            )
        val target = membership(2L, 20L, viewer()).copy(joinedAt = joinedAt, createdAt = createdAt, updatedAt = updatedAt)
        val actor = if (status == CompanyMembershipStatus.LEFT) target else membership(1L, 10L, admin())
        val ended =
            target.copy(
                status = status,
                version = target.version + 1,
                endedAt = expected,
                updatedAt = expected,
                endedByAccountId = actor.accountId,
            )
        stubLock(target)
        `when`(actors.loadActive(actor.accountId)).thenReturn(actor)
        `when`(transactions.end(anyEnd())).thenReturn(true)
        `when`(transactions.countActiveAdmins(COMPANY_ID)).thenReturn(1)
        `when`(queries.findById(target.id)).thenReturn(target, ended)

        val result =
            if (status == CompanyMembershipStatus.LEFT) {
                service.leave(CompanyMembershipLeaveCommand(actor.accountId, target.id, target.version))
            } else {
                service.remove(CompanyMembershipRemoveCommand(actor.accountId, target.id, target.version))
            }

        verify(transactions).end(CompanyMembershipEndCommand(target.id, target.version, status, expected, actor.accountId, expected))
        assertThat(result.status).isEqualTo(status)
        assertThat(result.version).isEqualTo(target.version + 1)
        // 종료 기록이 현재 시계보다 앞선 경우도 최신 version의 재요청은 시각을 낮추거나 다시 쓰지 않는다.
        stubLock(ended)
        val replay =
            if (status == CompanyMembershipStatus.LEFT) {
                service.leave(CompanyMembershipLeaveCommand(actor.accountId, ended.id, ended.version))
            } else {
                service.remove(CompanyMembershipRemoveCommand(actor.accountId, ended.id, ended.version))
            }
        assertThat(replay).isEqualTo(result)
        verify(transactions, times(1)).end(anyEnd())
    }

    private fun stubLock(target: CompanyMembershipRecord) {
        `when`(queries.findById(target.id)).thenReturn(target)
        `when`(transactions.lockCompany(target.companyId)).thenReturn(true)
        `when`(transactions.findByIdForUpdate(target.id)).thenReturn(target)
        `when`(
            positions.findActiveById(target.companyId, target.positionId),
        ).thenReturn(position(target.positionId, target.positionName, target.positionType))
    }

    private fun permissionCommand(
        actorId: Long,
        target: CompanyMembershipRecord,
        requested: CompanyPermissionSet,
    ) = CompanyMembershipPermissionChangeCommand(actorId, target.id, target.version, codes(requested))

    private fun positionCommand(
        actorId: Long,
        target: CompanyMembershipRecord,
        positionId: Long,
    ) = CompanyMembershipPositionChangeCommand(actorId, target.id, target.version, positionId)

    private fun selfCommand(
        target: CompanyMembershipRecord,
        requested: CompanyPermissionSet,
        positionId: Long? = null,
    ) = CompanyMembershipSelfDemotionCommand(target.accountId, target.id, target.version, codes(requested), positionId)

    private fun membership(
        id: Long,
        accountId: Long,
        permissions: CompanyPermissionSet,
        companyId: Long = COMPANY_ID,
        status: CompanyMembershipStatus = CompanyMembershipStatus.ACTIVE,
    ) = CompanyMembershipRecord(
        id = id,
        accountId = accountId,
        companyId = companyId,
        positionId = 4L,
        positionName = "사원",
        positionType = CompanyPositionType.CUSTOM,
        permissions = permissions,
        version = 1L,
        status = status,
        joinedAt = NOW,
        endedAt = null,
        endedByAccountId = null,
        createdAt = NOW,
        updatedAt = NOW,
    )

    private fun representative(
        id: Long,
        accountId: Long,
    ) = membership(id, accountId, admin()).copy(
        positionId = 3L,
        positionName = "대표자",
        positionType = CompanyPositionType.REPRESENTATIVE,
    )

    private fun position(
        id: Long,
        name: String,
        type: CompanyPositionType = CompanyPositionType.CUSTOM,
    ) = CompanyPositionRecord(id, COMPANY_ID, type, name, 1L, NOW, NOW, null)

    private fun viewer() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)

    private fun agent() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.AGENT)

    private fun admin() = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)

    private fun plus(
        base: CompanyPermissionSet,
        permission: CompanyPermission,
    ) = CompanyPermissionSet.of(base.toSet() + permission)

    private fun codes(permissions: CompanyPermissionSet): List<String> = permissions.toSet().map { it.name }

    private fun assertError(
        expected: kr.co.mate.mate_api.global.exception.ErrorCode,
        block: () -> Unit,
    ) {
        val exception = assertThrows<MateException> { block() }
        assertThat(exception.errorCode).isEqualTo(expected)
        if (expected == CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) {
            assertThat(exception.errorCode.message).isEqualTo("요청한 회사 권한이 없습니다.")
        }
    }

    private fun anyPermissionReplace(): CompanyMembershipPermissionReplaceCommand {
        any(CompanyMembershipPermissionReplaceCommand::class.java)
        return CompanyMembershipPermissionReplaceCommand(1L, 1L, viewer(), NOW)
    }

    private fun anyPositionChange(): PersistencePositionChangeCommand {
        any(PersistencePositionChangeCommand::class.java)
        return PersistencePositionChangeCommand(1L, 1L, 1L, NOW)
    }

    private fun anyStateReplace(): CompanyMembershipStateReplaceCommand {
        any(CompanyMembershipStateReplaceCommand::class.java)
        return CompanyMembershipStateReplaceCommand(1L, 1L, 1L, viewer(), NOW)
    }

    private fun anyEnd(): CompanyMembershipEndCommand {
        any(CompanyMembershipEndCommand::class.java)
        return CompanyMembershipEndCommand(1L, 1L, CompanyMembershipStatus.LEFT, NOW, 1L, NOW)
    }

    private companion object {
        const val COMPANY_ID = 30L
        const val OTHER_COMPANY_ID = 31L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T00:00:00Z")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC)
    }
}
