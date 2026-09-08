package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeCommandRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestCompleteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestViewPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeViewer
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeOperation
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 원자 결정이 commit된 다음 결과 또는 저장된 무효 충돌을 공개한다. */
@Service
class DecideCompanyMembershipChangeRequestService(
    private val transaction: DecideCompanyMembershipChangeRequestTransaction,
) : DecideCompanyMembershipChangeRequestUseCase {
    override fun decide(command: DecideCompanyMembershipChangeRequestCommand): CompanyMembershipChangeRequestResult =
        transaction.decide(command).committedResult()
}

/** ACTIVE 대상 본인의 의사를 회사→요청→원 소속 순서로 직렬화한다. 발행자의 현재 신분으로 변경을 대행하지 않는다. */
@Service
class DecideCompanyMembershipChangeRequestTransaction(
    private val memberships: CompanyMembershipTransactionPort,
    private val requests: CompanyMembershipChangeRequestPort,
    private val commands: CompanyMembershipChangeCommandPort,
    private val views: CompanyMembershipChangeRequestViewPort,
    private val access: CompanyMembershipChangeAccess,
    private val presenter: CompanyMembershipChangeRequestPresenter,
    private val applier: CompanyMembershipChangeDecisionApplier,
    private val clock: Clock,
) {
    /**
     * @param command 현재 활성 대상 본인과 요청 version, 수락·거절 및 재시도 key
     * @return commit할 결정 결과. 영구 무효는 receipt와 commit할 충돌 값이며 일시 차단과 DB 오류는 throw한다
     * @throws MateException 대상 소유권·key·version·상태가 충돌하거나 현재 회사 변경이 잠긴 경우
     */
    @Transactional
    fun decide(
        command: DecideCompanyMembershipChangeRequestCommand,
    ): CompanyMembershipChangeMutationOutcome<CompanyMembershipChangeRequestResult> {
        val operation =
            if (command.decision ==
                CompanyMembershipChangeRequestDecision.ACCEPT
            ) {
                CompanyMembershipChangeOperation.ACCEPT
            } else {
                CompanyMembershipChangeOperation.REJECT
            }
        val fingerprint =
            CompanyMembershipChangeCommandIdentity.terminal(
                operation,
                command.changeRequestId,
                command.expectedRequestVersion,
            )
        val viewer = access.viewer(command.actorAccountId)
        val hint = requests.findById(command.changeRequestId) ?: notFound()
        if (hint.targetAccountId != viewer.accountId) notFound()

        // 원 계정의 확정 receipt는 REMOVE 뒤 현재 소속이 없어도 재적용 없이 읽는다. 새 membership에 권한을 주지 않는다.
        val priorReceipt = commands.find(hint.companyId, viewer.accountId, command.requestKey)
        if (priorReceipt != null) return replay(priorReceipt, hint, viewer, operation, fingerprint)
        // 신규 결정은 회사→요청→원 소속 순서로 직렬화하고 잠금 이후 같은 key를 재확인한다.
        if (!memberships.lockCompany(hint.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        val request = requests.findByIdForUpdate(hint.id) ?: notFound()
        if (request.targetAccountId != viewer.accountId || request.companyId != hint.companyId) notFound()
        val concurrentReplay = commands.find(request.companyId, viewer.accountId, command.requestKey)
        if (concurrentReplay != null) return replay(concurrentReplay, request, viewer, operation, fingerprint)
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

        val target = memberships.findByIdForUpdate(request.targetMembershipId)
        val view = views.findVisible(request.id, viewer) ?: notFound()
        val now = OffsetDateTime.now(clock)
        // 전제가 달라진 요청은 본인 동의로 복구하지 않는다. 요청·receipt를 함께 남긴 다음 409를 반환한다.
        if (view.effectiveInvalidationReason != null) {
            complete(
                CompanyMembershipChangeRequestCompleteCommand(
                    request.id,
                    request.version,
                    CompanyMembershipChangeRequestStatus.INVALIDATED,
                    now,
                    viewer.accountId,
                    invalidationReason = view.effectiveInvalidationReason,
                ),
            )
            commands.insert(receipt(command, request, operation, fingerprint, CompanyMembershipChangeRequestStatus.INVALIDATED, null, now))
            return CompanyMembershipChangeMutationOutcome.Conflict(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        }
        // 현재 대상의 변경 잠금을 확인한 뒤 수락만 소속에 반영하고 결정·key를 함께 저장한다.
        val currentTarget = requireNotNull(target)
        access.requireTargetMutable(currentTarget)
        val appliedVersion =
            if (command.decision ==
                CompanyMembershipChangeRequestDecision.ACCEPT
            ) {
                applier.apply(request, currentTarget, viewer.accountId, now)
            } else {
                null
            }
        val resultStatus =
            if (appliedVersion !=
                null
            ) {
                CompanyMembershipChangeRequestStatus.APPLIED
            } else {
                CompanyMembershipChangeRequestStatus.REJECTED
            }
        complete(
            CompanyMembershipChangeRequestCompleteCommand(request.id, request.version, resultStatus, now, viewer.accountId, appliedVersion),
        )
        commands.insert(receipt(command, request, operation, fingerprint, resultStatus, appliedVersion, now))
        return CompanyMembershipChangeMutationOutcome.Success(
            presenter.present(requireNotNull(views.findVisible(request.id, viewer)), viewer),
        )
    }

    /** 같은 key의 과거 명령 종류·내용을 확인하며 INVALIDATED를 200 성공으로 바꾸지 않는다. */
    private fun replay(
        receipt: CompanyMembershipChangeCommandRecord,
        request: CompanyMembershipChangeRequestRecord,
        viewer: CompanyMembershipChangeViewer,
        operation: CompanyMembershipChangeOperation,
        fingerprint: String,
    ): CompanyMembershipChangeMutationOutcome<CompanyMembershipChangeRequestResult> {
        if (receipt.requestId != request.id || receipt.operation != operation || receipt.fingerprint != fingerprint) {
            throw MateException(CompanyMembershipChangeRequestErrorCode.REQUEST_KEY_CONFLICT)
        }
        val view = views.findVisible(request.id, viewer) ?: notFound()
        if (receipt.resultStatus == CompanyMembershipChangeRequestStatus.INVALIDATED) {
            return CompanyMembershipChangeMutationOutcome.Conflict(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_INVALIDATED)
        }
        return CompanyMembershipChangeMutationOutcome.Success(presenter.present(view, viewer))
    }

    /** 요청 상태 저장 실패를 삼키지 않아 앞선 membership 변경도 같은 transaction에서 rollback한다. */
    private fun complete(command: CompanyMembershipChangeRequestCompleteCommand) {
        if (!requests.complete(command)) throw MateException(CompanyMembershipChangeRequestErrorCode.STALE_CHANGE_REQUEST_VERSION)
    }

    private fun receipt(
        command: DecideCompanyMembershipChangeRequestCommand,
        request: CompanyMembershipChangeRequestRecord,
        operation: CompanyMembershipChangeOperation,
        fingerprint: String,
        status: CompanyMembershipChangeRequestStatus,
        appliedVersion: Long?,
        now: OffsetDateTime,
    ) = CompanyMembershipChangeCommandRecord(
        request.companyId,
        command.actorAccountId,
        operation,
        command.requestKey,
        fingerprint,
        request.id,
        status,
        request.version + 1,
        appliedVersion,
        now,
    )

    private fun notFound(): Nothing = throw MateException(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
}
