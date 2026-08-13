package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.ProcessBusinessRegistrationVerificationUseCase
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessRegistrationVerificationPersistencePort
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationEnqueueOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim
import kr.co.mate.mate_api.application.port.out.businessverification.ClaimBusinessVerificationJobCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteAcceptedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteRejectedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailExhaustedBusinessVerificationLeaseCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.businessverification.RecoverOrphanedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.ScheduleBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRejectionReason
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationResultDigest
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRetryPolicy
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyLookupStatus
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyProposal
import kr.co.mate.mate_api.domain.businessverification.NaraIndustryCandidate
import kr.co.mate.mate_api.domain.businessverification.NtsAuthenticityStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatusEvidence
import kr.co.mate.mate_api.domain.businessverification.NtsValidationEvidence
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationJobProperties
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.OffsetDateTime
import java.util.HexFormat
import java.util.UUID

/** NTS 진위·상태를 먼저 통과시킨 뒤에만 Nara 제안값을 조회하고 fenced 결과를 저장한다. */
@Service
class ProcessBusinessRegistrationVerificationService(
    private val persistencePort: BusinessRegistrationVerificationPersistencePort,
    private val ntsPort: NtsBusinessVerificationPort,
    private val naraPort: NaraCompanyInformationPort,
    private val properties: BusinessVerificationJobProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : ProcessBusinessRegistrationVerificationUseCase {
    override fun processNext(): Boolean {
        if (
            persistencePort.recoverNextOrphanedOcrSuccess(
                RecoverOrphanedBusinessVerificationCommand(UUID.randomUUID()),
            ) == BusinessVerificationEnqueueOutcome.APPLIED
        ) {
            return true
        }
        if (persistencePort.failNextExhaustedLease(FailExhaustedBusinessVerificationLeaseCommand())) return true
        val claim =
            persistencePort.claimNext(
                ClaimBusinessVerificationJobCommand(
                    leaseOwner = UUID.randomUUID(),
                    leaseDuration = properties.leaseDuration,
                ),
            ) ?: return false
        val decision =
            try {
                verify(claim)
            } catch (exception: OfficialBusinessVerificationException) {
                completeFailure(claim, exception.failureCategory)
                return true
            } catch (_: RuntimeException) {
                completeFailure(claim, BusinessVerificationFailureCategory.INTERNAL_ERROR)
                return true
            }
        when (decision) {
            is VerificationDecision.Accepted ->
                persistencePort.completeAccepted(
                    CompleteAcceptedBusinessVerificationCommand(
                        identity = claim.identity,
                        leaseOwner = claim.leaseOwner,
                        attemptCount = claim.attemptCount,
                        resultId = UUID.randomUUID(),
                        ntsValidation = decision.validation,
                        ntsBusinessStatus = decision.status,
                        naraProposal = decision.proposal,
                        resultDigest = digest(decision),
                        completedAt = OffsetDateTime.now(clock),
                    ),
                )

            is VerificationDecision.Rejected ->
                persistencePort.completeRejected(
                    CompleteRejectedBusinessVerificationCommand(
                        identity = claim.identity,
                        leaseOwner = claim.leaseOwner,
                        attemptCount = claim.attemptCount,
                        resultId = UUID.randomUUID(),
                        ntsValidation = decision.validation,
                        ntsBusinessStatus = decision.status,
                        rejectionReason = decision.reason,
                        resultDigest = digest(decision),
                        completedAt = OffsetDateTime.now(clock),
                    ),
                )
        }
        return true
    }

    private fun verify(claim: BusinessVerificationJobClaim): VerificationDecision {
        val validationResult =
            ntsPort.validate(
                NtsBusinessValidationCommand(
                    claim.businessNumber,
                    claim.openingDate,
                    claim.representativeName,
                ),
            )
        val validation = NtsValidationEvidence(validationResult.validCode, validationResult.checkedAt)
        if (validation.status == NtsAuthenticityStatus.MISMATCHED) {
            return VerificationDecision.Rejected(
                validation,
                status = null,
                BusinessVerificationRejectionReason.NTS_AUTHENTICITY_MISMATCH,
            )
        }

        val statusResult = ntsPort.findStatus(claim.businessNumber)
        val status = NtsBusinessStatusEvidence(statusResult.statusCode, statusResult.checkedAt)
        if (status.status != NtsBusinessStatus.ACTIVE) {
            return VerificationDecision.Rejected(
                validation,
                status,
                BusinessVerificationRejectionReason.BUSINESS_NOT_ACTIVE,
            )
        }
        val proposal = naraPort.findByBusinessNumber(claim.businessNumber).toProposal()
        return VerificationDecision.Accepted(validation, status, proposal)
    }

    private fun NaraCompanyLookupResult.toProposal(): NaraCompanyProposal =
        when (this) {
            is NaraCompanyLookupResult.Registered ->
                NaraCompanyProposal(
                    lookupStatus = NaraCompanyLookupStatus.REGISTERED,
                    checkedAt = checkedAt,
                    companyName = companyName,
                    representativeName = representativeName,
                    baseAddress = baseAddress,
                    detailAddress = detailAddress,
                    telephoneNumber = telephoneNumber,
                    industries =
                        industries.map {
                            NaraIndustryCandidate(
                                it.registrationOrder,
                                it.code,
                                it.sourceName,
                                it.representative,
                            )
                        },
                )

            is NaraCompanyLookupResult.NotRegistered ->
                NaraCompanyProposal(
                    lookupStatus = NaraCompanyLookupStatus.NOT_REGISTERED,
                    checkedAt = checkedAt,
                    companyName = null,
                    representativeName = null,
                    baseAddress = null,
                    detailAddress = null,
                    telephoneNumber = null,
                    industries = emptyList(),
                )
        }

    private fun completeFailure(
        claim: BusinessVerificationJobClaim,
        category: BusinessVerificationFailureCategory,
    ) {
        if (claim.attemptCount < BusinessVerificationRetryPolicy.MAX_ATTEMPTS) {
            persistencePort.scheduleRetry(
                ScheduleBusinessVerificationRetryCommand(
                    claim.identity,
                    claim.leaseOwner,
                    claim.attemptCount,
                    category,
                ),
            )
            return
        }
        persistencePort.markFailed(
            FailBusinessVerificationCommand(
                claim.identity,
                claim.leaseOwner,
                claim.attemptCount,
                category,
            ),
        )
    }

    private fun digest(decision: VerificationDecision): BusinessVerificationResultDigest {
        val canonical =
            when (decision) {
                is VerificationDecision.Accepted ->
                    sortedMapOf<String, Any?>(
                        "outcome" to "ACCEPTED",
                        "ntsAuthenticityCode" to decision.validation.validCode,
                        "ntsBusinessStatusCode" to decision.status.statusCode,
                        "naraLookupStatus" to decision.proposal.lookupStatus.name,
                        "companyName" to decision.proposal.companyName,
                        "representativeName" to decision.proposal.representativeName,
                        "baseAddress" to decision.proposal.baseAddress,
                        "detailAddress" to decision.proposal.detailAddress,
                        "telephoneNumber" to decision.proposal.telephoneNumber,
                        "industries" to
                            decision.proposal.industries.map {
                                sortedMapOf<String, Any?>(
                                    "registrationOrder" to it.registrationOrder,
                                    "industryCode" to it.industryCode,
                                    "industryName" to it.industryName,
                                    "representative" to it.representative,
                                )
                            },
                    )

                is VerificationDecision.Rejected ->
                    sortedMapOf<String, Any?>(
                        "outcome" to "REJECTED",
                        "ntsAuthenticityCode" to decision.validation.validCode,
                        "ntsBusinessStatusCode" to decision.status?.statusCode,
                        "rejectionReason" to decision.reason.name,
                    )
            }
        val bytes = objectMapper.writeValueAsString(canonical).toByteArray(StandardCharsets.UTF_8)
        return BusinessVerificationResultDigest(
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
        )
    }

    private sealed interface VerificationDecision {
        data class Accepted(
            val validation: NtsValidationEvidence,
            val status: NtsBusinessStatusEvidence,
            val proposal: NaraCompanyProposal,
        ) : VerificationDecision

        data class Rejected(
            val validation: NtsValidationEvidence,
            val status: NtsBusinessStatusEvidence?,
            val reason: BusinessVerificationRejectionReason,
        ) : VerificationDecision
    }
}
