package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestCompleteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestViewPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeViewer
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 무효 확정이 commit된 다음 충돌 응답으로 바꾸는 취소 입력 경계다. */
@Service
class CancelCompanyMembershipChangeRequestService(
    private val transaction: CancelCompanyMembershipChangeRequestTransaction,
) : CancelCompanyMembershipChangeRequestUseCase {
    override fun cancel(command: CancelCompanyMembershipChangeRequestCommand): CompanyMembershipChangeRequestResult =
        transaction.cancel(command).committedResult()
}

/** 현재 담당자만 회사→요청→대상을 잠그고 취소한다. 원 발행자 전용 취소 권한은 두지 않는다. */
@Service
class CancelCompanyMembershipChangeRequestTransaction(
    private val memberships: CompanyMembershipTransactionPort,
    private val requests: CompanyMembershipChangeRequestPort,
    private val commands: CompanyMembershipChangeCommandPort,
    private val views: CompanyMembershipChangeRequestViewPort,
    private val access: CompanyMembershipChangeAccess,
    private val presenter: CompanyMembershipChangeRequestPresenter,
    private val clock: Clock,
) {
    /**
     * @param command 현재 담당자, 기대 요청 version과 동일 취소 key
     * @return 확정 결과 또는 무효 상태 commit 후 반환할 업무 충돌
     * @throws MateException 현재 담당자 자격·key·version·요청 상태가 충돌한 경우. DB 실패는 rollback한다
     */
    @Transactional
    fun cancel(
        command: CancelCompanyMembershipChangeRequestCommand,
    ): CompanyMembershipChangeMutationOutcome<CompanyMembershipChangeRequestResult> {
        val fingerprint =
            CompanyMembershipChangeCommandIdentity.terminal(
                CompanyMembershipChangeOperation.CANCEL,
                command.changeRequestId,
                command.expectedRequestVersion,
            )
        // 회사→요청→원 소속을 잠근 뒤 현재 담당자의 조회·취소 범위를 확인한다.
        val hint = requests.findById(command.changeRequestId) ?: notFound()
        if (!memberships.lockCompany(hint.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val actor = access.mutationActor(command.actorAccountId, hint.companyId)
        val viewer = CompanyMembershipChangeViewer(actor.accountId, actor.id, actor.companyId, actor.version, actor.permissions)
        val request = requests.findByIdForUpdate(hint.id) ?: notFound()
        val target = memberships.findByIdForUpdate(request.targetMembershipId)
        val view = views.findVisible(request.id, viewer)
        if (view == null || !view.canManage) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)

        // 같은 key의 확정 결과를 먼저 반환하여 이미 처리한 version을 다시 소비하지 않는다.
        val previous = commands.find(request.companyId, actor.accountId, command.requestKey)
        if (previous != null) {
            if (previous.operation != CompanyMembershipChangeOperation.CANCEL ||
                previous.requestId != request.id ||
                previous.fingerprint != fingerprint
            ) {
                throw MateException(CompanyMembershipChangeRequestErrorCode.REQUEST_KEY_CONFLICT)
            }
            if (previous.resultStatus == CompanyMembershipChangeRequestStatus.INVALIDATED) {
                return CompanyMembershipChangeMutationOutcome.Conflict(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
            }
            return CompanyMembershipChangeMutationOutcome.Success(presenter.present(view, viewer))
        }
        if (request.version !=
            command.expectedRequestVersion
        ) {
            throw MateException(CompanyMembershipChangeRequestErrorCode.STALE_CHANGE_REQUEST_VERSION)
        }
        if (request.status !=
            CompanyMembershipChangeRequestStatus.PENDING
        ) {
            throw MateException(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_STATE_CONFLICT)
        }
        val now = OffsetDateTime.now(clock)
        // 무효 상태는 취소·승낙으로 꾸미지 않는다. 값으로 반환하여 transaction commit 뒤 충돌을 알린다.
        if (view.effectiveInvalidationReason != null) {
            if (!requests.complete(
                    CompanyMembershipChangeRequestCompleteCommand(
                        request.id,
                        request.version,
                        CompanyMembershipChangeRequestStatus.INVALIDATED,
                        now,
                        actor.accountId,
                        invalidationReason = view.effectiveInvalidationReason,
                    ),
                )
            ) {
                throw MateException(CompanyMembershipChangeRequestErrorCode.STALE_CHANGE_REQUEST_VERSION)
            }
            commands.insert(
                CompanyMembershipChangeCommandRecord(
                    request.companyId,
                    actor.accountId,
                    CompanyMembershipChangeOperation.CANCEL,
                    command.requestKey,
                    fingerprint,
                    request.id,
                    CompanyMembershipChangeRequestStatus.INVALIDATED,
                    request.version + 1,
                    null,
                    now,
                ),
            )
            return CompanyMembershipChangeMutationOutcome.Conflict(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        }
        // 변경 잠금이 없을 때 요청만 취소하고 소속 상태는 그대로 둔다.
        target?.let(access::requireTargetMutable)
        if (!requests.complete(
                CompanyMembershipChangeRequestCompleteCommand(
                    request.id,
                    request.version,
                    CompanyMembershipChangeRequestStatus.CANCELED,
                    now,
                    actor.accountId,
                ),
            )
        ) {
            throw MateException(CompanyMembershipChangeRequestErrorCode.STALE_CHANGE_REQUEST_VERSION)
        }
        commands.insert(
            CompanyMembershipChangeCommandRecord(
                request.companyId,
                actor.accountId,
                CompanyMembershipChangeOperation.CANCEL,
                command.requestKey,
                fingerprint,
                request.id,
                CompanyMembershipChangeRequestStatus.CANCELED,
                request.version + 1,
                null,
                now,
            ),
        )
        return CompanyMembershipChangeMutationOutcome.Success(
            presenter.present(requireNotNull(views.findVisible(request.id, viewer)), viewer),
        )
    }

    private fun notFound(): Nothing = throw MateException(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
}
