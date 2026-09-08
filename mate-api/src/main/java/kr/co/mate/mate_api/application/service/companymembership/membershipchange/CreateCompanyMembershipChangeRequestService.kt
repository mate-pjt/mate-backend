package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeCreateOutcome
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestCompleteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestViewPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeViewer
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.application.service.companymembership.toResult
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestPolicy
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** transaction 완료 후 결과를 공개하는 생성 경계다. */
@Service
class CreateCompanyMembershipChangeRequestService(
    private val transaction: CreateCompanyMembershipChangeRequestTransaction,
) : CreateCompanyMembershipChangeRequestUseCase {
    override fun create(command: CreateCompanyMembershipChangeRequestCommand): CreateCompanyMembershipChangeRequestResult =
        transaction.create(command).committedResult()
}

/** 회사→기존 요청→대상 순서로 잠그고 고정 제안·명령 key·대상 알림을 함께 저장한다. */
@Service
class CreateCompanyMembershipChangeRequestTransaction(
    private val memberships: CompanyMembershipQueryPort,
    private val mutations: CompanyMembershipTransactionPort,
    private val requests: CompanyMembershipChangeRequestPort,
    private val commands: CompanyMembershipChangeCommandPort,
    private val views: CompanyMembershipChangeRequestViewPort,
    private val access: CompanyMembershipChangeAccess,
    private val proposals: CompanyMembershipChangeProposalFactory,
    private val presenter: CompanyMembershipChangeRequestPresenter,
    private val notifications: AccountNotificationPort,
    private val clock: Clock,
) {
    private val policy = CompanyMembershipChangeRequestPolicy()

    /**
     * @param command 승인된 종류별 제출 내용과 동일 명령 key
     * @return commit할 생성·재사용·no-op 결과. DB 오류는 throw하여 전체 rollback한다
     * @throws MateException 현재 자격·입력·version·기존 유효 제안이 충돌한 경우
     */
    @Transactional
    fun create(
        command: CreateCompanyMembershipChangeRequestCommand,
    ): CompanyMembershipChangeMutationOutcome<CreateCompanyMembershipChangeRequestResult> {
        val fingerprint = CompanyMembershipChangeCommandIdentity.create(command)
        // 대상의 회사 힌트를 읽고 회사 잠금 안에서 현재 담당자 자격을 확인한다.
        val hint =
            memberships.findById(command.membershipId) ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        if (!mutations.lockCompany(hint.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val actor = access.mutationActor(command.actorAccountId, hint.companyId)
        if (!actor.permissions.containsAll(policy.requiredPermissions(command.kind))) forbidden()
        val viewer = CompanyMembershipChangeViewer(actor.accountId, actor.id, actor.companyId, actor.version, actor.permissions)

        // 현재 담당자 자격을 먼저 확인하고 과거 key가 있으면 대상 version을 새 생성처럼 다시 소비하지 않는다.
        val previous = commands.find(hint.companyId, actor.accountId, command.requestKey)
        if (previous != null) {
            if (previous.operation != CompanyMembershipChangeOperation.CREATE || previous.fingerprint != fingerprint) keyConflict()
            val view = views.findVisible(previous.requestId, viewer)
            if (view == null || !view.canManage) forbidden()
            return success(
                CreateCompanyMembershipChangeRequestResult(CompanyMembershipChangeCreateOutcome.REUSED, presenter.present(view, viewer)),
            )
        }

        // 대기 요청 다음 원 소속을 잠그고 identity·version·대상 변경 가능 여부를 다시 확인한다.
        val pending = requests.findPendingByTarget(hint.id)?.let { requests.findByIdForUpdate(it.id) }
        val target = mutations.findByIdForUpdate(hint.id) ?: throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        if (target.companyId != hint.companyId ||
            target.accountId != hint.accountId
        ) {
            throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        }
        if (target.version != command.expectedMembershipVersion) throw MateException(CompanyMembershipErrorCode.STALE_MEMBERSHIP_VERSION)
        if (target.status != CompanyMembershipStatus.ACTIVE) throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE)
        if (target.accountId == actor.accountId) {
            throw MateException(
                if (command.kind == CompanyMembershipChangeKind.REMOVE) {
                    CompanyMembershipErrorCode.SELF_REMOVE_FORBIDDEN
                } else {
                    CompanyMembershipErrorCode.SELF_PERMISSION_CHANGE_FORBIDDEN
                },
            )
        }
        access.viewer(target.accountId)
        access.requireTargetMutable(target)
        val proposal = proposals.create(command, target, actor)
        val decision = policy.classify(actor.permissions, proposal)
        if (decision == CompanyMembershipChangeDecision.FORBIDDEN) forbidden()
        val noChange = policy.isUnchanged(proposal)
        if (noChange) {
            return success(
                CreateCompanyMembershipChangeRequestResult(CompanyMembershipChangeCreateOutcome.NO_CHANGE, membership = target.toResult()),
            )
        }
        if (decision ==
            CompanyMembershipChangeDecision.DIRECT
        ) {
            throw MateException(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_REQUIRED)
        }
        if (policy.removesLastAdmin(
                proposal,
                mutations.countActiveAdmins(target.companyId),
            )
        ) {
            throw MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }

        val now = OffsetDateTime.now(clock)
        // 현재 전제가 달라진 대기 행만 무효로 닫고 유효한 다른 제안을 자동 대체하지 않는다.
        var reusable = pending
        if (pending != null) {
            val current = requireNotNull(views.findCurrent(pending.id))
            if (current.effectiveInvalidationReason != null) {
                if (!requests.complete(
                        CompanyMembershipChangeRequestCompleteCommand(
                            pending.id,
                            pending.version,
                            CompanyMembershipChangeRequestStatus.INVALIDATED,
                            now,
                            actor.accountId,
                            invalidationReason = current.effectiveInvalidationReason,
                        ),
                    )
                ) {
                    throw MateException(CompanyMembershipChangeRequestErrorCode.STALE_CHANGE_REQUEST_VERSION)
                }
                reusable = null
            } else if (pending.expectedMembershipVersion != target.version ||
                pending.proposal.copy(issuerPermissions = proposal.issuerPermissions) != proposal
            ) {
                throw MateException(CompanyMembershipChangeRequestErrorCode.PENDING_CHANGE_REQUEST_CONFLICT)
            }
        }
        // 새 제안 또는 재사용 결과와 명령 key를 함께 기록하고 신규 제안에만 내부 알림을 저장한다.
        val stored =
            reusable ?: requests.insert(
                CompanyMembershipChangeRequestInsertCommand(
                    target.companyId,
                    target.id,
                    target.accountId,
                    actor.id,
                    actor.accountId,
                    target.version,
                    proposal,
                    now,
                ),
            )
        commands.insert(
            CompanyMembershipChangeCommandRecord(
                target.companyId,
                actor.accountId,
                CompanyMembershipChangeOperation.CREATE,
                command.requestKey,
                fingerprint,
                stored.id,
                stored.status,
                stored.version,
                null,
                now,
            ),
        )
        if (reusable == null) {
            notifications.insert(
                AccountNotificationInsertCommand(
                    setOf(target.accountId),
                    AccountNotificationType.COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED,
                    stored.id,
                    now,
                    titleSnapshot = "구성원 변경 요청",
                    bodySnapshot = "회사에서 보낸 변경 내용을 확인하고 수락 또는 거절해 주세요.",
                    actionPathSnapshot = "/my/team/change-requests/${stored.id}",
                ),
            )
        }
        return success(
            CreateCompanyMembershipChangeRequestResult(
                if (reusable ==
                    null
                ) {
                    CompanyMembershipChangeCreateOutcome.CREATED
                } else {
                    CompanyMembershipChangeCreateOutcome.REUSED
                },
                presenter.present(requireNotNull(views.findVisible(stored.id, viewer)), viewer),
            ),
        )
    }

    private fun success(result: CreateCompanyMembershipChangeRequestResult) = CompanyMembershipChangeMutationOutcome.Success(result)

    private fun forbidden(): Nothing = throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)

    private fun keyConflict(): Nothing = throw MateException(CompanyMembershipChangeRequestErrorCode.REQUEST_KEY_CONFLICT)
}
