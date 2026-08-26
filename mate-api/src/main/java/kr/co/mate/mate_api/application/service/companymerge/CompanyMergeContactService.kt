package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeContactUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.SubmitCompanyMergeContactCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.SubmitCompanyMergeContactPersistenceCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.OffsetDateTime

/** source 구성원의 이의제기와 문의 문장을 정리해 같은 저장 경계로 전달한다. */
@Service
class CompanyMergeContactService(
    private val persistence: CompanyMergeContactPersistencePort,
    private val queries: CompanyMergeQueryPort,
    private val clock: Clock,
) : CompanyMergeContactUseCase {
    override fun appeal(command: SubmitCompanyMergeContactCommand): CompanyMergeCaseResult = submit(command, CompanyMergeContactType.APPEAL)

    override fun inquire(command: SubmitCompanyMergeContactCommand): CompanyMergeCaseResult =
        submit(command, CompanyMergeContactType.INQUIRY)

    private fun submit(
        command: SubmitCompanyMergeContactCommand,
        type: CompanyMergeContactType,
    ): CompanyMergeCaseResult {
        if (command.actorAccountId <= 0L || command.sourceCompanyId <= 0L || command.caseId <= 0L || command.expectedRevision <= 0L) {
            invalidInput()
        }
        val message = command.message.trim()
        if (message.isEmpty() || message.length > 1000 || message.any(Char::isISOControl)) invalidInput()
        val now = OffsetDateTime.now(clock)
        when (
            persistence.submit(
                SubmitCompanyMergeContactPersistenceCommand(
                    command.actorAccountId,
                    command.sourceCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    type,
                    command.idempotencyKey,
                    requestHash(type, message),
                    message,
                    now,
                ),
            )
        ) {
            is CompanyMergeContactPersistenceOutcome.Success -> Unit
            CompanyMergeContactPersistenceOutcome.NotFound -> fail(CompanyMergeErrorCode.CASE_NOT_FOUND)
            CompanyMergeContactPersistenceOutcome.Forbidden -> fail(CompanyMergeErrorCode.CONTACT_FORBIDDEN)
            CompanyMergeContactPersistenceOutcome.RevisionConflict -> fail(CompanyMergeErrorCode.REVISION_CONFLICT)
            CompanyMergeContactPersistenceOutcome.StateConflict -> fail(CompanyMergeErrorCode.STATE_CONFLICT)
            CompanyMergeContactPersistenceOutcome.RequestConflict -> fail(CompanyMergeErrorCode.CONTACT_REQUEST_CONFLICT)
        }
        return queries.findCase(command.actorAccountId, command.sourceCompanyId, command.caseId)?.toResult(now)
            ?: fail(CompanyMergeErrorCode.CASE_NOT_FOUND)
    }

    /** 요청 종류와 정리한 문장을 묶어 같은 idempotency key의 내용 변경을 찾는다. */
    private fun requestHash(
        type: CompanyMergeContactType,
        message: String,
    ): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest("${type.name}\n$message".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

    private fun fail(errorCode: CompanyMergeErrorCode): Nothing = throw MateException(errorCode)
}
