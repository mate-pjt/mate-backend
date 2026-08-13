package kr.co.mate.mate_api.application.port.out.companydocument

import java.time.OffsetDateTime
import java.util.UUID

/** source·managed object cleanup과 불명확한 managed 승격 reconciliation을 OCR job과 분리한다. */
interface CompanyDocumentObjectCleanupPersistencePort {
    fun findNextPendingSourceCleanup(): CompanyDocumentSourceCleanup?

    fun completeSourceCleanup(command: CompleteCompanyDocumentSourceCleanupCommand): Boolean

    fun findNextPendingManagedCleanup(): CompanyDocumentManagedCleanup?

    fun completeManagedCleanup(command: CompleteCompanyDocumentManagedCleanupCommand): Boolean

    fun findNextPendingQuarantinePurge(): CompanyDocumentQuarantinePurge?

    fun completeQuarantinePurge(command: CompleteCompanyDocumentQuarantinePurgeCommand): Boolean

    fun claimNextPromotionReconciliation(
        command: ClaimCompanyDocumentPromotionReconciliationCommand,
    ): CompanyDocumentPromotionReconciliationClaim?

    fun completePromotionReconciliation(command: CompleteCompanyDocumentPromotionReconciliationCommand): Boolean
}

/** OCR 성공 전에 managed 복사 intent와 exact copy 결과를 durable하게 기록하는 포트다. */
interface CompanyDocumentManagedPromotionPersistencePort {
    fun prepare(command: PrepareCompanyDocumentManagedPromotionCommand): Boolean

    fun recordCopied(command: RecordCopiedCompanyDocumentManagedPromotionCommand): Boolean

    fun requestReconciliation(command: RequestCompanyDocumentPromotionReconciliationCommand): Boolean
}

/** cleanup worker만 exact version 삭제와 version을 모르는 target key 전체 purge를 수행한다. */
interface CompanyDocumentObjectCleanupStoragePort {
    fun deleteObjectVersion(
        location: CompanyDocumentStorageLocation,
        versionId: CompanyDocumentStorageVersionId,
    ): Boolean

    fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean
}

class CompanyDocumentSourceCleanup(
    val documentId: UUID,
    val versionId: UUID,
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
) {
    override fun toString(): String =
        "CompanyDocumentSourceCleanup(documentId=$documentId, versionId=$versionId, storageIdentity=[REDACTED])"
}

class CompleteCompanyDocumentSourceCleanupCommand(
    val versionId: UUID,
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
) {
    override fun toString(): String = "CompleteCompanyDocumentSourceCleanupCommand(versionId=$versionId, storageIdentity=[REDACTED])"
}

class CompanyDocumentManagedCleanup(
    val versionId: UUID,
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
) {
    override fun toString(): String = "CompanyDocumentManagedCleanup([REDACTED])"
}

class CompleteCompanyDocumentManagedCleanupCommand(
    val versionId: UUID,
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
) {
    override fun toString(): String = "CompleteCompanyDocumentManagedCleanupCommand([REDACTED])"
}

/** exact version을 알 수 없는 교체 candidate의 quarantine key 전체 purge 대상이다. */
class CompanyDocumentQuarantinePurge(
    val versionId: UUID,
    val storageLocation: CompanyDocumentStorageLocation,
) {
    override fun toString(): String = "CompanyDocumentQuarantinePurge(versionId=$versionId, storageIdentity=[REDACTED])"
}

/** 같은 version과 quarantine 위치가 계속 pending일 때만 purge 완료를 확정한다. */
class CompleteCompanyDocumentQuarantinePurgeCommand(
    val versionId: UUID,
    val storageLocation: CompanyDocumentStorageLocation,
) {
    override fun toString(): String = "CompleteCompanyDocumentQuarantinePurgeCommand(versionId=$versionId, storageIdentity=[REDACTED])"
}

class PrepareCompanyDocumentManagedPromotionCommand(
    val promotionId: UUID,
    val ocrJobId: UUID,
    val versionId: UUID,
    val attemptCount: Int,
    val targetLocation: CompanyDocumentStorageLocation,
    val reconcileAfter: OffsetDateTime,
    val preparedAt: OffsetDateTime,
) {
    init {
        require(attemptCount > 0) { "Managed promotion attempt must be positive" }
        require(!reconcileAfter.isBefore(preparedAt)) { "Managed promotion reconciliation cannot precede preparation" }
    }

    override fun toString(): String = "PrepareCompanyDocumentManagedPromotionCommand(promotionId=$promotionId, storage=[REDACTED])"
}

class RecordCopiedCompanyDocumentManagedPromotionCommand(
    val promotionId: UUID,
    val managedObject: ManagedCompanyDocumentObject,
    val copiedAt: OffsetDateTime,
) {
    override fun toString(): String = "RecordCopiedCompanyDocumentManagedPromotionCommand(promotionId=$promotionId, storage=[REDACTED])"
}

data class RequestCompanyDocumentPromotionReconciliationCommand(
    val promotionId: UUID,
    val requestedAt: OffsetDateTime,
)

data class ClaimCompanyDocumentPromotionReconciliationCommand(
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
) {
    init {
        require(leaseUntil.isAfter(claimedAt)) { "Managed promotion reconciliation lease must expire after claim" }
    }
}

class CompanyDocumentPromotionReconciliationClaim(
    val promotionId: UUID,
    val leaseOwner: UUID,
    val targetLocation: CompanyDocumentStorageLocation,
    val targetVersionId: CompanyDocumentStorageVersionId?,
    val referencedByVersion: Boolean,
    val purgePassCount: Int,
) {
    init {
        require(purgePassCount in 0..2) { "Managed promotion purge pass count is invalid" }
    }

    override fun toString(): String =
        "CompanyDocumentPromotionReconciliationClaim(promotionId=$promotionId, referenced=$referencedByVersion, " +
            "purgePassCount=$purgePassCount, storage=[REDACTED])"
}

data class CompleteCompanyDocumentPromotionReconciliationCommand(
    val promotionId: UUID,
    val leaseOwner: UUID,
    val outcome: CompanyDocumentPromotionReconciliationOutcome,
    val completedAt: OffsetDateTime,
    val expectedPurgePassCount: Int,
    val unknownTargetPurge: Boolean,
    val nextReconcileAt: OffsetDateTime? = null,
) {
    init {
        require(expectedPurgePassCount in 0..2) { "Managed promotion purge pass count is invalid" }
        require((outcome == CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY) == (nextReconcileAt != null)) {
            "Managed promotion retry time must match retry outcome"
        }
        require(outcome != CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY || unknownTargetPurge) {
            "Managed promotion purge retry requires an unknown target version"
        }
        require(!unknownTargetPurge || outcome != CompanyDocumentPromotionReconciliationOutcome.COMMITTED) {
            "Managed promotion without an exact target version cannot be committed"
        }
        require(
            !unknownTargetPurge ||
                (outcome == CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY && expectedPurgePassCount == 0) ||
                (outcome == CompanyDocumentPromotionReconciliationOutcome.CLEANED && expectedPurgePassCount == 1),
        ) {
            "Managed promotion unknown target purge must complete two ordered passes"
        }
        require(unknownTargetPurge || expectedPurgePassCount == 0) {
            "Managed promotion exact target reconciliation cannot carry purge passes"
        }
        require(nextReconcileAt == null || nextReconcileAt.isAfter(completedAt)) {
            "Managed promotion retry must be scheduled after completion"
        }
    }
}

enum class CompanyDocumentPromotionReconciliationOutcome {
    COMMITTED,
    CLEANED,
    PURGE_RETRY,
}
