package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.ProcessAccountBusinessConnectionEnrichmentUseCase
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionIndustryCandidate
import kr.co.mate.mate_api.application.port.out.companyregistration.ClaimAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailExhaustedConnectionEnrichmentLeaseCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ScheduleAccountBusinessConnectionEnrichmentRetryCommand
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentPolicy
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.global.config.properties.AccountBusinessConnectionEnrichmentJobProperties
import org.springframework.stereotype.Service
import java.util.UUID

/** 나라장터 응답에서 회사 인적정보를 버리고 등록업종 후보만 durable connection job에 반영한다. */
@Service
class ProcessAccountBusinessConnectionEnrichmentService(
    private val persistencePort: AccountBusinessConnectionEnrichmentPersistencePort,
    private val naraPort: NaraCompanyInformationPort,
    private val properties: AccountBusinessConnectionEnrichmentJobProperties,
) : ProcessAccountBusinessConnectionEnrichmentUseCase {
    override fun processNext(): Boolean {
        if (persistencePort.failNextExhaustedLease(FailExhaustedConnectionEnrichmentLeaseCommand())) return true
        val claim =
            persistencePort.claimNext(
                ClaimAccountBusinessConnectionEnrichmentCommand(UUID.randomUUID(), properties.leaseDuration),
            ) ?: return false
        val candidates =
            try {
                when (val result = naraPort.findByBusinessNumber(claim.businessNumber)) {
                    is NaraCompanyLookupResult.Registered ->
                        result.industries.map {
                            AccountBusinessConnectionIndustryCandidate(
                                registrationOrder = it.registrationOrder,
                                code = it.code,
                                sourceName = it.sourceName,
                                representative = it.representative,
                            )
                        }

                    is NaraCompanyLookupResult.NotRegistered -> emptyList()
                }
            } catch (exception: OfficialBusinessVerificationException) {
                completeFailure(claim.jobId, claim.connectionId, claim.leaseOwner, claim.attemptCount, exception.toCategory())
                return true
            } catch (_: RuntimeException) {
                completeFailure(
                    claim.jobId,
                    claim.connectionId,
                    claim.leaseOwner,
                    claim.attemptCount,
                    AccountBusinessConnectionEnrichmentFailureCategory.INTERNAL_ERROR,
                )
                return true
            }
        persistencePort.complete(
            CompleteAccountBusinessConnectionEnrichmentCommand(
                claim.jobId,
                claim.connectionId,
                claim.leaseOwner,
                claim.attemptCount,
                candidates,
            ),
        )
        return true
    }

    private fun completeFailure(
        jobId: UUID,
        connectionId: UUID,
        leaseOwner: UUID,
        attemptCount: Int,
        category: AccountBusinessConnectionEnrichmentFailureCategory,
    ) {
        if (attemptCount < AccountBusinessConnectionEnrichmentPolicy.MAX_ATTEMPTS) {
            persistencePort.scheduleRetry(
                ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
                    jobId,
                    connectionId,
                    leaseOwner,
                    attemptCount,
                    category,
                ),
            )
            return
        }
        persistencePort.markFailed(
            FailAccountBusinessConnectionEnrichmentCommand(
                jobId,
                connectionId,
                leaseOwner,
                attemptCount,
                category,
            ),
        )
    }

    private fun OfficialBusinessVerificationException.toCategory(): AccountBusinessConnectionEnrichmentFailureCategory =
        when (failureCategory) {
            BusinessVerificationFailureCategory.NARA_UNAVAILABLE ->
                AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE
            BusinessVerificationFailureCategory.NARA_RATE_LIMITED ->
                AccountBusinessConnectionEnrichmentFailureCategory.NARA_RATE_LIMITED
            BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE ->
                AccountBusinessConnectionEnrichmentFailureCategory.NARA_INVALID_RESPONSE
            else -> AccountBusinessConnectionEnrichmentFailureCategory.INTERNAL_ERROR
        }
}
