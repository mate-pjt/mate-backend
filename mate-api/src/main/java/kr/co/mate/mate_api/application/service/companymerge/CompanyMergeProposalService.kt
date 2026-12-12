package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.ProposeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RespondToCompanyMergeProposalPersistenceCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 제안 입력을 정규화하고 원자적 저장 뒤 actor에게 허용된 조회 결과를 반환한다. */
@Service
class CompanyMergeProposalService(
    private val persistence: CompanyMergeProposalPersistencePort,
    private val queries: GetCompanyMergeCaseUseCase,
    private val clock: Clock,
) : ProposeCompanyMergeUseCase,
    RespondToCompanyMergeProposalUseCase {
    override fun propose(command: ProposeCompanyMergeCommand): CompanyMergeCaseResult {
        requireIdentity(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        // 입력 정규화와 단일 사건 시각 확정 후 저장·알림 transaction으로 넘긴다.
        val message = normalize(command.message, 1000)
        requireSuccess(
            persistence.propose(
                ProposeCompanyMergePersistenceCommand(
                    command.actorAccountId,
                    command.verifiedCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    message,
                    OffsetDateTime.now(clock),
                ),
            ),
        )
        return queries.get(GetCompanyMergeCaseQuery(command.actorAccountId, command.verifiedCompanyId, command.caseId))
    }

    override fun respond(command: RespondToCompanyMergeProposalCommand): CompanyMergeCaseResult {
        requireIdentity(command.actorAccountId, command.sourceCompanyId, command.caseId, command.expectedRevision)
        val reason = normalize(command.reason, 500)
        if ((command.decision == CompanyMergeProposalResponseDecision.DECLINE) != (reason != null)) invalidInput()
        // 수락·거절을 실제 source 응답으로 저장하며 개시 시각을 사람의 신청 시각으로 복제하지 않는다.
        requireSuccess(
            persistence.respond(
                RespondToCompanyMergeProposalPersistenceCommand(
                    command.actorAccountId,
                    command.sourceCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    command.decision,
                    reason,
                    OffsetDateTime.now(clock),
                    command.roundId,
                ),
            ),
        )
        return queries.get(GetCompanyMergeCaseQuery(command.actorAccountId, command.sourceCompanyId, command.caseId))
    }

    /** 입력 경계의 식별값과 revision은 모두 양수여야 한다. */
    private fun requireIdentity(vararg values: Long) {
        if (values.any { it <= 0L }) invalidInput()
    }

    /** 선택 메시지는 빈 값을 null로 바꾸고 제어 문자와 저장 한도를 넘는 원문을 거부한다. */
    private fun normalize(
        value: String?,
        maxLength: Int,
    ): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.also {
            if (it.length > maxLength || it.any(Char::isISOControl)) invalidInput()
        }

    /** 예상 가능한 저장 실패를 기존 합치기 API 오류로 변환한다. */
    private fun requireSuccess(outcome: CompanyMergePersistenceOutcome) {
        val error =
            when (outcome) {
                is CompanyMergePersistenceOutcome.Success -> return
                CompanyMergePersistenceOutcome.NotFound -> CompanyMergeErrorCode.CASE_NOT_FOUND
                CompanyMergePersistenceOutcome.Forbidden -> CompanyMergeErrorCode.REVIEW_FORBIDDEN
                CompanyMergePersistenceOutcome.RevisionConflict -> CompanyMergeErrorCode.REVISION_CONFLICT
                CompanyMergePersistenceOutcome.StateConflict -> CompanyMergeErrorCode.STATE_CONFLICT
                CompanyMergePersistenceOutcome.InvalidDecision -> CompanyMergeErrorCode.INVALID_REVIEW_DECISION
                CompanyMergePersistenceOutcome.RepresentativeApprovalRequired -> CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED
            }
        throw MateException(error)
    }

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
}
