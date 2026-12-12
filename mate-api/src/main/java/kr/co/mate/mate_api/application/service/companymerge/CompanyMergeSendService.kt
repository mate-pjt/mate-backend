package kr.co.mate.mate_api.application.service.companymerge
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeSendPersistencePort
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 입력을 정규화하고 저장 후 actor 범위의 현재 사건을 조회한다. */
@Service
class CompanyMergeSendService(
    private val persistence: CompanyMergeSendPersistencePort,
    private val query: GetCompanyMergeCaseUseCase,
    private val clock: Clock,
) : CompanyMergeSendUseCase {
    override fun withdraw(command: CompanyMergeSendCommand): CompanyMergeCaseResult = change(command, false)

    override fun resend(command: CompanyMergeSendCommand): CompanyMergeCaseResult = change(command, true)

    /** 최초 발송과 같은 메시지 정규화 뒤 실제 명령의 충돌을 공통 HTTP 오류로 전달한다. */
    private fun change(
        command: CompanyMergeSendCommand,
        resend: Boolean,
    ): CompanyMergeCaseResult {
        if (listOf(command.actorAccountId, command.companyId, command.caseId, command.roundId, command.expectedRevision).any { it <= 0 } ||
            resend &&
            command.commandId == null
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        val message = command.message?.trim()?.takeIf { it.isNotEmpty() }
        if (message != null &&
            (message.length > 1000 || message.any(Char::isISOControl))
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        // 기록된 명령은 알림과 함께 저장되고 조회 실패가 명시 재발송을 자동 반복시키지 않는다.
        when (persistence.change(command.copy(message = message), resend, OffsetDateTime.now(clock))) {
            is CompanyMergePersistenceOutcome.Success -> Unit
            CompanyMergePersistenceOutcome.NotFound -> throw MateException(CompanyMergeErrorCode.CASE_NOT_FOUND)
            CompanyMergePersistenceOutcome.Forbidden -> throw MateException(CompanyMergeErrorCode.REVIEW_FORBIDDEN)
            CompanyMergePersistenceOutcome.RevisionConflict -> throw MateException(CompanyMergeErrorCode.REVISION_CONFLICT)
            else -> throw MateException(CompanyMergeErrorCode.STATE_CONFLICT)
        }
        return query.get(GetCompanyMergeCaseQuery(command.actorAccountId, command.companyId, command.caseId))
    }
}
