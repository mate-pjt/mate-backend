package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentPurgeUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeFailureCode
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgePersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** DB lease 밖에서 private storage를 지우고 fenced transaction으로만 metadata purge를 확정한다. */
@Service
class ProcessCompanyDocumentPurgeService(
    private val persistencePort: CompanyDocumentPurgePersistencePort,
    private val storagePort: CompanyDocumentPurgeStoragePort,
    private val properties: CompanyDocumentCleanupProperties,
    private val clock: Clock,
) : ProcessCompanyDocumentPurgeUseCase {
    override fun processNext(): Boolean {
        val claimedAt = OffsetDateTime.now(clock)
        val claim =
            persistencePort.claimNext(
                ClaimCompanyDocumentPurgeCommand(
                    UUID.randomUUID(),
                    claimedAt,
                    claimedAt.plus(properties.leaseDuration),
                ),
            ) ?: return false

        if (!purgeStorage(claim)) {
            markStorageFailure(claim)
            return true
        }

        persistencePort.complete(
            CompleteCompanyDocumentPurgeCommand(
                claim.documentId,
                claim.leaseOwner,
                claim.attemptCount,
                OffsetDateTime.now(clock),
            ),
        )
        return true
    }

    private fun purgeStorage(claim: CompanyDocumentPurgeClaim): Boolean =
        claim.storageLocations.all { location ->
            try {
                storagePort.purgeAllObjectVersions(location)
            } catch (_: RuntimeException) {
                AppLog.warn(
                    log,
                    "COMPANY_DOCUMENT_PURGE_STORAGE_FAILED",
                    "attemptCount=${claim.attemptCount}, storageIdentity=[REDACTED]",
                )
                false
            }
        }

    private fun markStorageFailure(claim: CompanyDocumentPurgeClaim) {
        val failedAt = OffsetDateTime.now(clock)
        persistencePort.markFailed(
            FailCompanyDocumentPurgeCommand(
                claim.documentId,
                claim.leaseOwner,
                claim.attemptCount,
                failedAt,
                properties.nextRetryAt(claim.attemptCount, failedAt),
                CompanyDocumentPurgeFailureCode.STORAGE_DELETE_FAILED,
            ),
        )
    }

    private companion object {
        val log = LoggerFactory.getLogger(ProcessCompanyDocumentPurgeService::class.java)
    }
}
