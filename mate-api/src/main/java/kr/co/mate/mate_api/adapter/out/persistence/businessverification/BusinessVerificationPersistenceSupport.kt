package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.BusinessRegistrationVerificationJobsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import java.time.OffsetDateTime
import java.util.UUID

internal const val DOCUMENT_ACTIVE = "ACTIVE"
internal const val VERSION_OCR_SUCCEEDED = "OCR_SUCCEEDED"
internal const val VERSION_VERIFICATION_PENDING = "VERIFICATION_PENDING"
internal const val VERSION_VERIFICATION_FAILED = "VERIFICATION_FAILED"
internal const val VERSION_VERIFICATION_REJECTED = "VERIFICATION_REJECTED"
internal const val VERSION_COMPANY_CONFIRMATION_REQUIRED = "COMPANY_CONFIRMATION_REQUIRED"
internal const val VERSION_VERIFIED = "VERIFIED"
internal const val VERSION_REPLACED = "REPLACED"
internal const val ACTIVE_MEMBERSHIP_STATUS = "ACTIVE"
internal const val ADMIN_ROLE = "ADMIN"
internal const val COMPANY_VERIFIED = "VERIFIED"
internal const val IDENTITY_VERIFIED = "VERIFIED"
internal const val RESULT_ACCEPTED = "ACCEPTED"
internal const val RESULT_REJECTED = "REJECTED"
internal const val NARA_SKIPPED = "SKIPPED"
internal const val SOURCE_NARA = "NARA"
internal const val SOURCE_USER_REQUIRED = "USER_REQUIRED"
internal const val MAPPING_MATCHED = "MATCHED"
internal const val MAPPING_UNMATCHED = "UNMATCHED"
internal const val MAPPING_INACTIVE = "INACTIVE"

internal class VerificationCasConflictException : RuntimeException()

internal fun <T : Any> requiredPersistenceValue(
    value: T?,
    message: String,
): T = value ?: persistenceError(message)

internal fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

internal fun DSLContext.databaseNow(): OffsetDateTime =
    requiredPersistenceValue(
        select(DSL.currentOffsetDateTime()).fetchOne(0, OffsetDateTime::class.java),
        "DB 현재시각을 조회할 수 없습니다.",
    )

internal fun documentReferencesVersion(versionId: UUID): Condition =
    COMPANY_DOCUMENTS.CURRENT_VERSION_ID
        .eq(versionId)
        .or(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(versionId))

internal fun documentReferencesVersion(versionId: Field<UUID?>): Condition =
    COMPANY_DOCUMENTS.CURRENT_VERSION_ID
        .eq(versionId)
        .or(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(versionId))

internal fun processablePendingVersion(): Condition =
    DSL.exists(
        DSL
            .selectOne()
            .from(COMPANY_DOCUMENT_VERSIONS)
            .join(COMPANY_DOCUMENTS)
            .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID))
            .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFICATION_PENDING))
            .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
            .and(documentReferencesVersion(COMPANY_DOCUMENT_VERSIONS.ID)),
    )

internal fun processableVersion(versionId: UUID): Condition =
    DSL.exists(
        DSL
            .selectOne()
            .from(COMPANY_DOCUMENT_VERSIONS)
            .join(COMPANY_DOCUMENTS)
            .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
            .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
            .and(documentReferencesVersion(versionId)),
    )

internal fun org.jooq.UpdateSetMoreStep<BusinessRegistrationVerificationJobsRecord>.whereProcessingOwner(
    identity: BusinessVerificationJobIdentity,
    leaseOwner: UUID,
    attemptCount: Int,
) = where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID.eq(identity.jobId))
    .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.VERSION_ID.eq(identity.versionId))
    .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.OCR_RESULT_ID.eq(identity.ocrResultId))
    .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.STATUS.eq(BusinessVerificationJobStatus.PROCESSING.name))
    .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ATTEMPT_COUNT.eq(attemptCount))
    .and(BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_OWNER.eq(leaseOwner))
    .and(DSL.condition("CURRENT_TIMESTAMP < {0}", BUSINESS_REGISTRATION_VERIFICATION_JOBS.LEASE_UNTIL))
