package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgeClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgePersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentPurgeCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_MANAGED_PROMOTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_OCR_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_REQUESTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** PostgreSQL SKIP LOCKED와 lease CAS로 만료 문서 하나의 purge 소유권을 관리한다. */
@Repository
class CompanyDocumentPurgePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentPurgePersistencePort {
    override fun claimNext(command: ClaimCompanyDocumentPurgeCommand): CompanyDocumentPurgeClaim? =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val locked =
                    tx
                        .selectFrom(COMPANY_DOCUMENTS)
                        .where(claimableAt(command.claimedAt))
                        .orderBy(
                            DSL
                                .coalesce(
                                    COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT,
                                    COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL,
                                    COMPANY_DOCUMENTS.PURGE_AFTER,
                                ).asc(),
                            COMPANY_DOCUMENTS.ID.asc(),
                        ).limit(1)
                        .forUpdate()
                        .skipLocked()
                        .fetchOne()
                        ?: return@transactionResult null

                val documentId = required(locked.id, "회사 문서 purge 대상 ID가 없습니다.")
                val attemptCount = required(locked.purgeAttemptCount, "회사 문서 purge 시도 횟수가 없습니다.") + 1
                val updated =
                    tx
                        .update(COMPANY_DOCUMENTS)
                        .set(COMPANY_DOCUMENTS.PURGE_STATE, PROCESSING_STATE)
                        .set(COMPANY_DOCUMENTS.PURGE_ATTEMPT_COUNT, attemptCount)
                        .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENTS.PURGE_LEASE_OWNER, command.leaseOwner)
                        .set(COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL, command.leaseUntil)
                        .set(COMPANY_DOCUMENTS.PURGE_LAST_STARTED_AT, command.claimedAt)
                        .set(COMPANY_DOCUMENTS.PURGE_LAST_FAILED_AT, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENTS.PURGE_LAST_FAILURE_CODE, null as String?)
                        .set(COMPANY_DOCUMENTS.UPDATED_AT, command.claimedAt)
                        .where(COMPANY_DOCUMENTS.ID.eq(documentId))
                        .and(COMPANY_DOCUMENTS.STATUS.eq(DELETED_STATUS))
                        .and(claimableAt(command.claimedAt))
                        .execute()
                if (updated != 1) return@transactionResult null

                CompanyDocumentPurgeClaim(
                    documentId,
                    command.leaseOwner,
                    attemptCount,
                    command.leaseUntil,
                    tx.loadStorageLocations(documentId),
                )
            }
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 purge 대상을 선점할 수 없습니다.")
        }

    override fun complete(command: CompleteCompanyDocumentPurgeCommand): Boolean =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val locked =
                    tx
                        .select(COMPANY_DOCUMENTS.ID)
                        .from(COMPANY_DOCUMENTS)
                        .where(processingLease(command.documentId, command.leaseOwner, command.attemptCount))
                        .and(COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL.gt(command.completedAt))
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult false

                val documentId = required(locked[COMPANY_DOCUMENTS.ID], "회사 문서 purge 대상 ID가 없습니다.")
                tx.purgeDetails(documentId, command.completedAt)
                true
            }
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 purge metadata를 확정할 수 없습니다.")
        }

    override fun markFailed(command: FailCompanyDocumentPurgeCommand): Boolean =
        try {
            dsl
                .update(COMPANY_DOCUMENTS)
                .set(COMPANY_DOCUMENTS.PURGE_STATE, RETRY_WAIT_STATE)
                .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, command.retryAt)
                .set(COMPANY_DOCUMENTS.PURGE_LEASE_OWNER, null as UUID?)
                .set(COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENTS.PURGE_LAST_FAILED_AT, command.failedAt)
                .set(COMPANY_DOCUMENTS.PURGE_LAST_FAILURE_CODE, command.failureCode.name)
                .set(COMPANY_DOCUMENTS.UPDATED_AT, command.failedAt)
                .where(processingLease(command.documentId, command.leaseOwner, command.attemptCount))
                .and(COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL.gt(command.failedAt))
                .execute() == 1
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 purge 실패를 예약할 수 없습니다.")
        }

    /** managed와 원래 quarantine exact key를 모두 수집하고 이미 같은 위치이면 한 번만 반환한다. */
    private fun DSLContext.loadStorageLocations(documentId: UUID): List<CompanyDocumentStorageLocation> {
        val locations = linkedSetOf<CompanyDocumentStorageLocation>()
        select(
            COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET,
            COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY,
            COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_BUCKET,
            COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_KEY,
        ).from(COMPANY_DOCUMENT_VERSIONS)
            .where(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(documentId))
            .orderBy(COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER.asc())
            .fetch()
            .forEach { record ->
                locations +=
                    CompanyDocumentStorageLocation(
                        required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET], "회사 문서 storage bucket이 없습니다."),
                        required(record[COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY], "회사 문서 storage key가 없습니다."),
                    )
                val quarantineBucket = record[COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_BUCKET]
                val quarantineKey = record[COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_KEY]
                if (quarantineBucket != null || quarantineKey != null) {
                    locations +=
                        CompanyDocumentStorageLocation(
                            required(quarantineBucket, "회사 문서 quarantine bucket이 없습니다."),
                            required(quarantineKey, "회사 문서 quarantine key가 없습니다."),
                        )
                }
            }
        select(
            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_BUCKET,
            COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_KEY,
        ).from(COMPANY_DOCUMENT_MANAGED_PROMOTIONS)
            .join(COMPANY_DOCUMENT_VERSIONS)
            .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANY_DOCUMENT_MANAGED_PROMOTIONS.VERSION_ID))
            .where(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(documentId))
            .fetch()
            .forEach { record ->
                locations +=
                    CompanyDocumentStorageLocation(
                        required(
                            record[COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_BUCKET],
                            "managed 승격 target bucket이 없습니다.",
                        ),
                        required(
                            record[COMPANY_DOCUMENT_MANAGED_PROMOTIONS.TARGET_KEY],
                            "managed 승격 target key가 없습니다.",
                        ),
                    )
            }
        return locations.toList()
    }

    /** FK 자식부터 제거하고 VERIFIED 근거를 파기 상태로 전환한 뒤 문서 tombstone을 남긴다. */
    private fun DSLContext.purgeDetails(
        documentId: UUID,
        purgedAt: OffsetDateTime,
    ) {
        val versionIds =
            select(COMPANY_DOCUMENT_VERSIONS.ID)
                .from(COMPANY_DOCUMENT_VERSIONS)
                .where(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(documentId))
                .fetch(COMPANY_DOCUMENT_VERSIONS.ID)
        if (versionIds.isEmpty()) persistenceError("회사 문서 purge 대상 version이 없습니다.")

        val verificationResultIds =
            select(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID)
                .from(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
                .where(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID.`in`(versionIds))
                .fetch(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID)

        deleteFrom(COMPANY_REGISTRATION_REQUESTS)
            .where(COMPANY_REGISTRATION_REQUESTS.DOCUMENT_ID.eq(documentId))
            .execute()
        if (verificationResultIds.isNotEmpty()) {
            deleteFrom(BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES)
                .where(
                    BUSINESS_REGISTRATION_VERIFICATION_INDUSTRY_MATCHES.VERIFICATION_RESULT_ID.`in`(
                        verificationResultIds,
                    ),
                ).execute()
            deleteFrom(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
                .where(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID.`in`(verificationResultIds))
                .execute()
        }
        deleteFrom(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
            .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID.`in`(versionIds))
            .execute()
        deleteFrom(BUSINESS_REGISTRATION_OCR_RESULTS)
            .where(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.`in`(versionIds))
            .execute()
        deleteFrom(COMPANY_DOCUMENT_OCR_JOBS)
            .where(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID.`in`(versionIds))
            .execute()

        update(COMPANIES)
            .set(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID, null as UUID?)
            .set(COMPANIES.VERIFICATION_EVIDENCE_PURGED_AT, purgedAt)
            .set(COMPANIES.UPDATED_AT, purgedAt)
            .where(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID.`in`(versionIds))
            .execute()
        update(BUSINESS_IDENTITIES)
            .set(BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID, null as UUID?)
            .set(BUSINESS_IDENTITIES.VERIFICATION_EVIDENCE_PURGED_AT, purgedAt)
            .set(BUSINESS_IDENTITIES.UPDATED_AT, purgedAt)
            .where(BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID.`in`(versionIds))
            .execute()
        update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.CURRENT_VERSION_ID, null as UUID?)
            .set(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID, null as UUID?)
            .where(COMPANY_DOCUMENTS.ID.eq(documentId))
            .execute()

        // 같은 DELETE statement에서 replacement chain 전체를 제거하면 self FK도 statement 종료 시 함께 만족한다.
        deleteFrom(COMPANY_DOCUMENT_VERSIONS)
            .where(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(documentId))
            .execute()

        val tombstoned =
            update(COMPANY_DOCUMENTS)
                .set(COMPANY_DOCUMENTS.STATUS, PURGED_STATUS)
                .set(COMPANY_DOCUMENTS.PURGED_AT, purgedAt)
                .set(COMPANY_DOCUMENTS.PURGE_STATE, null as String?)
                .set(COMPANY_DOCUMENTS.PURGE_ATTEMPT_COUNT, null as Int?)
                .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENTS.PURGE_LEASE_OWNER, null as UUID?)
                .set(COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENTS.PURGE_LAST_STARTED_AT, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENTS.PURGE_LAST_FAILED_AT, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENTS.PURGE_LAST_FAILURE_CODE, null as String?)
                .set(COMPANY_DOCUMENTS.UPDATED_AT, purgedAt)
                .where(COMPANY_DOCUMENTS.ID.eq(documentId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(DELETED_STATUS))
                .and(COMPANY_DOCUMENTS.PURGE_STATE.eq(PROCESSING_STATE))
                .execute()
        if (tombstoned != 1) persistenceError("회사 문서 purge tombstone을 확정할 수 없습니다.")
    }

    private fun claimableAt(now: OffsetDateTime): Condition =
        COMPANY_DOCUMENTS.STATUS
            .eq(DELETED_STATUS)
            .and(COMPANY_DOCUMENTS.PURGE_AFTER.le(now))
            .and(
                COMPANY_DOCUMENTS.PURGE_STATE
                    .`in`(PENDING_STATE, RETRY_WAIT_STATE)
                    .and(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT.le(now))
                    .or(
                        COMPANY_DOCUMENTS.PURGE_STATE
                            .eq(PROCESSING_STATE)
                            .and(COMPANY_DOCUMENTS.PURGE_LEASE_UNTIL.le(now)),
                    ),
            )

    private fun processingLease(
        documentId: UUID,
        leaseOwner: UUID,
        attemptCount: Int,
    ): Condition =
        COMPANY_DOCUMENTS.ID
            .eq(documentId)
            .and(COMPANY_DOCUMENTS.STATUS.eq(DELETED_STATUS))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq(PROCESSING_STATE))
            .and(COMPANY_DOCUMENTS.PURGE_ATTEMPT_COUNT.eq(attemptCount))
            .and(COMPANY_DOCUMENTS.PURGE_LEASE_OWNER.eq(leaseOwner))

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val DELETED_STATUS = "DELETED"
        const val PURGED_STATUS = "PURGED"
        const val PENDING_STATE = "PENDING"
        const val PROCESSING_STATE = "PROCESSING"
        const val RETRY_WAIT_STATE = "RETRY_WAIT"
    }
}
