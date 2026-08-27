package kr.co.mate.mate_api.application.service.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionExecutionResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionUseCase
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistencePort
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.OffsetDateTime
import java.util.HexFormat

@Service
class CompanyRegistrationDisputeDecisionService(
    private val persistence: CompanyRegistrationDisputeDecisionPersistencePort,
    private val clock: Clock,
) : CompanyRegistrationDisputeDecisionUseCase {
    override fun decide(command: CompanyRegistrationDisputeDecisionCommand): CompanyRegistrationDisputeDecisionExecutionResult {
        if (command.caseId <= 0 || command.expectedRevision <= 0) invalidInput()
        val principal = normalized(command.actorPrincipal, 200)
        val reason = normalized(command.decisionReason, 1000)
        val response = normalized(command.userResponse, 1000)
        command.actorOperatorId?.let { if (it <= 0) invalidInput() }
        val decidedAt = OffsetDateTime.now(clock)
        val outcome =
            persistence.decide(
                CompanyRegistrationDisputeDecisionPersistenceCommand(
                    command.caseId,
                    command.expectedRevision,
                    command.idempotencyKey,
                    digest(command.caseId, command.expectedRevision, command.decision.name, reason, response),
                    command.decision,
                    reason,
                    response,
                    principal,
                    command.actorOperatorId,
                    decidedAt,
                ),
            )
        return when (outcome) {
            is CompanyRegistrationDisputeDecisionPersistenceOutcome.Success ->
                CompanyRegistrationDisputeDecisionExecutionResult(
                    outcome.caseId,
                    outcome.reviewReason,
                    outcome.decision,
                    outcome.revision,
                    outcome.status,
                    outcome.decidedAt,
                    outcome.replayed,
                )
            CompanyRegistrationDisputeDecisionPersistenceOutcome.NotFound -> throw MateException(CompanyMergeErrorCode.CASE_NOT_FOUND)
            CompanyRegistrationDisputeDecisionPersistenceOutcome.RevisionConflict -> throw MateException(
                CompanyMergeErrorCode.REVISION_CONFLICT,
            )
            CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict -> throw MateException(CompanyMergeErrorCode.STATE_CONFLICT)
            CompanyRegistrationDisputeDecisionPersistenceOutcome.IdempotencyConflict ->
                throw MateException(CompanyMergeErrorCode.DISPUTE_DECISION_REQUEST_CONFLICT)
        }
    }

    private fun normalized(
        value: String,
        maxLength: Int,
    ): String {
        val normalized = value.trim()
        if (normalized.isEmpty() || normalized.length > maxLength || normalized.any(Char::isISOControl)) invalidInput()
        return normalized
    }

    private fun digest(
        caseId: Long,
        revision: Long,
        decision: String,
        reason: String,
        response: String,
    ): String {
        val canonical =
            listOf(VERSION, caseId.toString(), revision.toString(), decision, reason, response)
                .joinToString(separator = "") { "${it.toByteArray(StandardCharsets.UTF_8).size}:$it;" }
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8)))
    }

    private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

    private companion object {
        const val VERSION = "company-registration-dispute-decision:v1"
    }
}
