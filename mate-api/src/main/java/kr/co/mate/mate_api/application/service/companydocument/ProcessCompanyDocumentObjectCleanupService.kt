package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.ProcessCompanyDocumentObjectCleanupUseCase
import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedCleanup
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPromotionReconciliationClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPromotionReconciliationOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentQuarantinePurge
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentSourceCleanup
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentManagedCleanupCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentQuarantinePurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentSourceCleanupCommand
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** OCR 실행과 독립적으로 durable pending object 한 건만 삭제하거나 참조 상태와 reconciliation한다. */
@Service
class ProcessCompanyDocumentObjectCleanupService(
    private val persistencePort: CompanyDocumentObjectCleanupPersistencePort,
    private val storagePort: CompanyDocumentObjectCleanupStoragePort,
    private val properties: CompanyDocumentCleanupProperties,
    private val clock: Clock,
) : ProcessCompanyDocumentObjectCleanupUseCase {
    override fun processNext(): Boolean {
        var attempted = false
        persistencePort.findNextPendingSourceCleanup()?.let {
            processSource(it)
            attempted = true
        }
        persistencePort.findNextPendingManagedCleanup()?.let {
            processManaged(it)
            attempted = true
        }
        persistencePort.findNextPendingQuarantinePurge()?.let {
            processQuarantinePurge(it)
            attempted = true
        }
        val claimedAt = OffsetDateTime.now(clock)
        val promotion =
            persistencePort.claimNextPromotionReconciliation(
                ClaimCompanyDocumentPromotionReconciliationCommand(
                    UUID.randomUUID(),
                    claimedAt,
                    claimedAt.plus(properties.leaseDuration),
                ),
            )
        promotion?.let {
            processPromotion(it)
            attempted = true
        }
        return attempted
    }

    private fun processSource(cleanup: CompanyDocumentSourceCleanup) {
        if (deleteExact(cleanup.storageLocation, cleanup.storageVersionId)) {
            persistencePort.completeSourceCleanup(
                CompleteCompanyDocumentSourceCleanupCommand(
                    cleanup.versionId,
                    cleanup.storageLocation,
                    cleanup.storageVersionId,
                ),
            )
        }
    }

    private fun processManaged(cleanup: CompanyDocumentManagedCleanup) {
        if (deleteExact(cleanup.storageLocation, cleanup.storageVersionId)) {
            persistencePort.completeManagedCleanup(
                CompleteCompanyDocumentManagedCleanupCommand(
                    cleanup.versionId,
                    cleanup.storageLocation,
                    cleanup.storageVersionId,
                ),
            )
        }
    }

    private fun processQuarantinePurge(purge: CompanyDocumentQuarantinePurge) {
        if (purgeAll(purge.storageLocation, "COMPANY_DOCUMENT_QUARANTINE_PURGE_FAILED")) {
            persistencePort.completeQuarantinePurge(
                CompleteCompanyDocumentQuarantinePurgeCommand(
                    purge.versionId,
                    purge.storageLocation,
                ),
            )
        }
    }

    /** DB exact 참조가 확인되면 보존하고, 아니면 알려진 version 또는 target key 전체를 멱등 삭제한다. */
    private fun processPromotion(claim: CompanyDocumentPromotionReconciliationClaim) {
        var unknownTargetPurge = false
        val outcome =
            if (claim.referencedByVersion) {
                CompanyDocumentPromotionReconciliationOutcome.COMMITTED
            } else {
                unknownTargetPurge = claim.targetVersionId == null
                val deleted = claim.targetVersionId?.let { deleteExact(claim.targetLocation, it) } ?: purgeTarget(claim)
                if (!deleted) return
                if (unknownTargetPurge && claim.purgePassCount + 1 < MINIMUM_UNKNOWN_TARGET_PURGE_PASSES) {
                    CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY
                } else {
                    CompanyDocumentPromotionReconciliationOutcome.CLEANED
                }
            }
        // 원격 삭제가 오래 걸려도 두 purge 사이의 실제 간격과 lease fence를 I/O 완료 시각 기준으로 계산한다.
        val completedAt = OffsetDateTime.now(clock)
        persistencePort.completePromotionReconciliation(
            CompleteCompanyDocumentPromotionReconciliationCommand(
                promotionId = claim.promotionId,
                leaseOwner = claim.leaseOwner,
                outcome = outcome,
                completedAt = completedAt,
                expectedPurgePassCount = claim.purgePassCount,
                unknownTargetPurge = unknownTargetPurge,
                nextReconcileAt =
                    if (outcome == CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY) {
                        completedAt.plus(properties.firstRetryDelay)
                    } else {
                        null
                    },
            ),
        )
    }

    private fun deleteExact(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean =
        try {
            storagePort.deleteObjectVersion(location, versionId)
        } catch (_: RuntimeException) {
            AppLog.warn(log, "COMPANY_DOCUMENT_OBJECT_CLEANUP_FAILED", "storageIdentity=[REDACTED]")
            false
        }

    private fun purgeTarget(claim: CompanyDocumentPromotionReconciliationClaim): Boolean =
        purgeAll(claim.targetLocation, "COMPANY_DOCUMENT_PROMOTION_RECONCILIATION_FAILED")

    private fun purgeAll(
        location: CompanyDocumentStorageLocation,
        event: String,
    ): Boolean =
        try {
            storagePort.purgeAllObjectVersions(location)
        } catch (_: RuntimeException) {
            AppLog.warn(log, event, "storageIdentity=[REDACTED]")
            false
        }

    private companion object {
        const val MINIMUM_UNKNOWN_TARGET_PURGE_PASSES = 2
        val log = LoggerFactory.getLogger(ProcessCompanyDocumentObjectCleanupService::class.java)
    }
}
