package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedCleanup
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedPromotionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectCleanupPersistencePort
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
import kr.co.mate.mate_api.application.port.out.companydocument.PrepareCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RecordCopiedCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_MANAGED_PROMOTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** OCR lifecycle과 분리된 object cleanup 및 managed 승격 reconciliation 저장소다. */
@Repository
class CompanyDocumentObjectCleanupPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentObjectCleanupPersistencePort,
    CompanyDocumentManagedPromotionPersistencePort {
    override fun findNextPendingSourceCleanup(): CompanyDocumentSourceCleanup? =
        translate("회사 문서 격리 object cleanup을 조회할 수 없습니다.") {
            dsl
                .select(
                    COMPANY_DOCUMENTS.ID,
                    COMPANY_DOCUMENT_VERSIONS.ID,
                    COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_BUCKET,
                    COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_KEY,
                    COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_VERSION_ID,
                ).from(COMPANY_DOCUMENT_VERSIONS)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .where(COMPANY_DOCUMENT_VERSIONS.SOURCE_CLEANUP_PENDING.isTrue)
                .orderBy(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, COMPANY_DOCUMENT_VERSIONS.ID)
                .limit(1)
                .fetchOne()
                ?.let { record ->
                    CompanyDocumentSourceCleanup(
                        required(record[COMPANY_DOCUMENTS.ID], "회사 문서 ID가 없습니다."),
                        required(record[COMPANY_DOCUMENT_VERSIONS.ID], "회사 문서 version ID가 없습니다."),
                        CompanyDocumentStorageLocation(
                            required(
                                record[COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_BUCKET],
                                "격리 object bucket이 없습니다.",
                            ),
                            required(
                                record[COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_KEY],
                                "격리 object key가 없습니다.",
                            ),
                        ),
                        CompanyDocumentStorageVersionId.from(
                            record[COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_VERSION_ID],
                        ) ?: persistenceError("격리 object version이 없습니다."),
                    )
                }
        }

    override fun completeSourceCleanup(command: CompleteCompanyDocumentSourceCleanupCommand): Boolean =
        translate("회사 문서 격리 object cleanup을 확정할 수 없습니다.") {
            dsl
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.SOURCE_CLEANUP_PENDING, false)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.SOURCE_CLEANUP_PENDING.isTrue)
                .and(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_BUCKET.eq(command.storageLocation.bucket))
                .and(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_KEY.eq(command.storageLocation.key))
                .and(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_VERSION_ID.eq(command.storageVersionId.value))
                .execute() == 1
        }

    override fun findNextPendingManagedCleanup(): CompanyDocumentManagedCleanup? =
        translate("회사 문서 managed object cleanup을 조회할 수 없습니다.") {
            dsl
                .select(
                    COMPANY_DOCUMENT_VERSIONS.ID,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID,
                ).from(COMPANY_DOCUMENT_VERSIONS)
                .where(
                    COMPANY_DOCUMENT_VERSIONS.STATUS.`in`(
                        VERIFICATION_FAILED,
                        VERIFICATION_REJECTED,
                    ),
                ).and(COMPANY_DOCUMENT_VERSIONS.MANAGED_CLEANUP_PENDING.isTrue)
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY.like("$MANAGED_STORAGE_PREFIX%"))
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID.isNotNull)
                .orderBy(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, COMPANY_DOCUMENT_VERSIONS.ID)
                .limit(1)
                .fetchOne()
                ?.let { record ->
                    CompanyDocumentManagedCleanup(
                        required(record[COMPANY_DOCUMENT_VERSIONS.ID], "회사 문서 version ID가 없습니다."),
                        CompanyDocumentStorageLocation(
                            required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET], "managed object bucket이 없습니다."),
                            required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY], "managed object key가 없습니다."),
                        ),
                        CompanyDocumentStorageVersionId.from(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID])
                            ?: persistenceError("managed object version이 없습니다."),
                    )
                }
        }

    override fun completeManagedCleanup(command: CompleteCompanyDocumentManagedCleanupCommand): Boolean =
        translate("회사 문서 managed object cleanup을 확정할 수 없습니다.") {
            dsl
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.MANAGED_CLEANUP_PENDING, false)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.`in`(VERIFICATION_FAILED, VERIFICATION_REJECTED))
                .and(COMPANY_DOCUMENT_VERSIONS.MANAGED_CLEANUP_PENDING.isTrue)
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET.eq(command.storageLocation.bucket))
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY.eq(command.storageLocation.key))
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID.eq(command.storageVersionId.value))
                .execute() == 1
        }

    override fun findNextPendingQuarantinePurge(): CompanyDocumentQuarantinePurge? =
        translate("회사 문서 quarantine object purge를 조회할 수 없습니다.") {
            dsl
                .select(
                    COMPANY_DOCUMENT_VERSIONS.ID,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET,
                    COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY,
                ).from(COMPANY_DOCUMENT_VERSIONS)
                .where(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_PURGE_PENDING.isTrue)
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY.like("$QUARANTINE_STORAGE_PREFIX%"))
                .orderBy(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, COMPANY_DOCUMENT_VERSIONS.ID)
                .limit(1)
                .fetchOne()
                ?.let { record ->
                    CompanyDocumentQuarantinePurge(
                        required(record[COMPANY_DOCUMENT_VERSIONS.ID], "회사 문서 version ID가 없습니다."),
                        CompanyDocumentStorageLocation(
                            required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET], "quarantine object bucket이 없습니다."),
                            required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY], "quarantine object key가 없습니다."),
                        ),
                    )
                }
        }

    override fun completeQuarantinePurge(command: CompleteCompanyDocumentQuarantinePurgeCommand): Boolean =
        translate("회사 문서 quarantine object purge를 확정할 수 없습니다.") {
            dsl
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_PURGE_PENDING, false)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_PURGE_PENDING.isTrue)
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET.eq(command.storageLocation.bucket))
                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY.eq(command.storageLocation.key))
                .execute() == 1
        }

    override fun prepare(command: PrepareCompanyDocumentManagedPromotionCommand): Boolean =
        translate("회사 문서 managed 승격을 준비할 수 없습니다.") {
            val inserted =
                dsl
                    .insertInto(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID, command.promotionId)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.OCR_JOB_ID, command.ocrJobId)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.VERSION_ID, command.versionId)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ATTEMPT_COUNT, command.attemptCount)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_BUCKET, command.targetLocation.bucket)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_KEY, command.targetLocation.key)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT, 0)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE, PREPARED)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER, command.reconcileAfter)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.CREATED_AT, command.preparedAt)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.UPDATED_AT, command.preparedAt)
                    .onConflictDoNothing()
                    .execute()
            inserted == 1 ||
                dsl.fetchExists(
                    dsl
                        .selectOne()
                        .from(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.promotionId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.OCR_JOB_ID.eq(command.ocrJobId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.VERSION_ID.eq(command.versionId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ATTEMPT_COUNT.eq(command.attemptCount))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_BUCKET.eq(command.targetLocation.bucket))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_KEY.eq(command.targetLocation.key)),
                )
        }

    override fun recordCopied(command: RecordCopiedCompanyDocumentManagedPromotionCommand): Boolean =
        translate("회사 문서 managed 복사 결과를 기록할 수 없습니다.") {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val promotion =
                    tx
                        .selectFrom(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.promotionId))
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult false
                val previousState = promotion.state
                if (previousState !in setOf(PREPARED, RECONCILING, CLEANED)) return@transactionResult false
                val updated =
                    tx
                        .update(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_VERSION_ID, command.managedObject.storageVersionId.value)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT, 0)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE, COPIED)
                        .set(
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER,
                            command.copiedAt.plus(COPIED_RECONCILIATION_GRACE),
                        ).set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_OWNER, null as UUID?)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_UNTIL, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.UPDATED_AT, command.copiedAt)
                        .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.promotionId))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE.eq(previousState))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_BUCKET.eq(command.managedObject.location.bucket))
                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_KEY.eq(command.managedObject.location.key))
                        .execute()
                // cleanup과 경쟁한 늦은 copy도 exact cleanup 대상으로 다시 열되 PREPARED 승자만 OCR 완료로 진행한다.
                updated == 1 && previousState == PREPARED
            }
        }

    override fun requestReconciliation(command: RequestCompanyDocumentPromotionReconciliationCommand): Boolean =
        translate("회사 문서 managed 승격 reconciliation을 예약할 수 없습니다.") {
            dsl
                .update(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                .set(
                    COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER,
                    DSL.least(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER, DSL.value(command.requestedAt)),
                ).set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.UPDATED_AT, command.requestedAt)
                .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.promotionId))
                .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE.`in`(PREPARED, COPIED))
                .execute() == 1
        }

    override fun claimNextPromotionReconciliation(
        command: ClaimCompanyDocumentPromotionReconciliationCommand,
    ): CompanyDocumentPromotionReconciliationClaim? =
        translate("회사 문서 managed 승격 reconciliation을 선점할 수 없습니다.") {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val promotion =
                    tx
                        .selectFrom(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .where(
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE
                                .`in`(PREPARED, COPIED)
                                .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER.le(command.claimedAt))
                                .or(
                                    COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE
                                        .eq(RECONCILING)
                                        .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_UNTIL.le(command.claimedAt)),
                                ),
                        ).orderBy(
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER,
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.CREATED_AT,
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID,
                        ).limit(1)
                        .forUpdate()
                        .skipLocked()
                        .fetchOne()
                        ?: return@transactionResult null
                val targetVersionId = CompanyDocumentStorageVersionId.from(promotion.targetVersionId)
                val referenced =
                    targetVersionId != null &&
                        tx.fetchExists(
                            tx
                                .selectOne()
                                .from(COMPANY_DOCUMENT_VERSIONS)
                                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(promotion.versionId))
                                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET.eq(promotion.targetBucket))
                                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY.eq(promotion.targetKey))
                                .and(COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID.eq(targetVersionId.value)),
                        )
                val updated =
                    tx
                        .update(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE, RECONCILING)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_OWNER, command.leaseOwner)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_UNTIL, command.leaseUntil)
                        .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.UPDATED_AT, command.claimedAt)
                        .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(promotion.id))
                        .execute()
                if (updated != 1) return@transactionResult null
                CompanyDocumentPromotionReconciliationClaim(
                    required(promotion.id, "managed 승격 ID가 없습니다."),
                    command.leaseOwner,
                    CompanyDocumentStorageLocation(
                        required(promotion.targetBucket, "managed 승격 bucket이 없습니다."),
                        required(promotion.targetKey, "managed 승격 key가 없습니다."),
                    ),
                    targetVersionId,
                    referenced,
                    required(promotion.purgePassCount, "managed 승격 purge pass 횟수가 없습니다."),
                )
            }
        }

    override fun completePromotionReconciliation(command: CompleteCompanyDocumentPromotionReconciliationCommand): Boolean =
        translate("회사 문서 managed 승격 reconciliation을 확정할 수 없습니다.") {
            val targetState =
                when (command.outcome) {
                    CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY -> PREPARED
                    else -> command.outcome.name
                }
            var update =
                dsl
                    .update(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE, targetState)
                    .set(
                        COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT,
                        if (command.unknownTargetPurge) {
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT.plus(1)
                        } else {
                            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT
                        },
                    ).set(
                        COMPANY_DOCUMENT_MANAGED_PROMOTIONS.RECONCILE_AFTER,
                        command.nextReconcileAt ?: command.completedAt,
                    ).set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_OWNER, null as UUID?)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_UNTIL, null as OffsetDateTime?)
                    .set(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.UPDATED_AT, command.completedAt)
                    .where(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.ID.eq(command.promotionId))
                    .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.STATE.eq(RECONCILING))
                    .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_OWNER.eq(command.leaseOwner))
                    .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.LEASE_UNTIL.gt(command.completedAt))
                    .and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT.eq(command.expectedPurgePassCount))
                    .and(
                        when {
                            command.unknownTargetPurge -> COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_VERSION_ID.isNull
                            else -> COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_VERSION_ID.isNotNull
                        },
                    )
            if (command.outcome == CompanyDocumentPromotionReconciliationOutcome.PURGE_RETRY) {
                update = update.and(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.PURGE_PASS_COUNT.lt(1))
            }
            update.execute() == 1
        }

    private fun <T> translate(
        message: String,
        block: () -> T,
    ): T =
        try {
            block()
        } catch (_: DataAccessException) {
            persistenceError(message)
        }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val PREPARED = "PREPARED"
        const val COPIED = "COPIED"
        const val RECONCILING = "RECONCILING"
        const val CLEANED = "CLEANED"
        const val VERIFICATION_FAILED = "VERIFICATION_FAILED"
        const val VERIFICATION_REJECTED = "VERIFICATION_REJECTED"
        const val MANAGED_STORAGE_PREFIX = "managed/company-documents/"
        const val QUARANTINE_STORAGE_PREFIX = "quarantine/company-documents/"
        val COPIED_RECONCILIATION_GRACE: Duration = Duration.ofMinutes(1)
    }
}
