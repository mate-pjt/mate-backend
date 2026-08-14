package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.application.port.out.businessverification.CreateManualBusinessVerificationRetryCommand
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import java.time.OffsetDateTime
import java.util.UUID

/** 공식 검증 결과에 따른 문서 version과 기존 verified 회사 identity의 원자적 전이를 담당한다. */
internal class BusinessVerificationDocumentTransitionPolicy {
    fun transitionOcrSucceededToPending(
        tx: DSLContext,
        versionId: UUID,
        changedAt: OffsetDateTime,
        clearFailure: Boolean,
    ): Boolean {
        val update =
            tx
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.STATUS, VERSION_VERIFICATION_PENDING)
                .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, changedAt)
        if (clearFailure) {
            update
                .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, null as String?)
                .set(COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT, null as OffsetDateTime?)
        }
        return update
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
            .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_OCR_SUCCEEDED))
            .execute() == 1
    }

    fun transitionManualRetryToPending(
        tx: DSLContext,
        command: CreateManualBusinessVerificationRetryCommand,
        changedAt: OffsetDateTime,
    ): Boolean =
        tx
            .update(COMPANY_DOCUMENT_VERSIONS)
            .set(COMPANY_DOCUMENT_VERSIONS.STATUS, VERSION_VERIFICATION_PENDING)
            .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, null as String?)
            .set(COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT, null as OffsetDateTime?)
            .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, changedAt)
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
            .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFICATION_FAILED))
            .and(COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT.gt(DSL.currentOffsetDateTime()))
            .and(processableVersion(command.versionId))
            .execute() == 1

    fun lockProcessablePendingVersion(
        tx: DSLContext,
        versionId: UUID,
    ): VerificationTarget? =
        tx
            .select(
                COMPANY_DOCUMENTS.ID,
                COMPANY_DOCUMENTS.COMPANY_ID,
                COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
                COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID,
                COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID,
            ).from(COMPANY_DOCUMENT_VERSIONS)
            .join(COMPANY_DOCUMENTS)
            .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
            .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFICATION_PENDING))
            .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
            .and(documentReferencesVersion(versionId))
            .forUpdate()
            .fetchOne()
            ?.let { record ->
                VerificationTarget(
                    versionId = versionId,
                    documentId = requiredPersistenceValue(record[COMPANY_DOCUMENTS.ID], "공식 검증 문서 ID가 없습니다."),
                    companyId = record[COMPANY_DOCUMENTS.COMPANY_ID],
                    currentVersionId =
                        requiredPersistenceValue(record[COMPANY_DOCUMENTS.CURRENT_VERSION_ID], "현재 문서 version ID가 없습니다."),
                    replacementCandidateVersionId = record[COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID],
                    uploaderAccountId =
                        requiredPersistenceValue(
                            record[COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID],
                            "업로드 Account ID가 없습니다.",
                        ),
                )
            }

    /** 수동 재시도 대상 문서와 요청 Account의 owner/admin/uploader 권한을 같은 row lock 안에서 확인한다. */
    fun lockManualRetryTarget(
        tx: DSLContext,
        command: CreateManualBusinessVerificationRetryCommand,
    ): ManualRetryTarget? {
        val record =
            tx
                .select(
                    COMPANY_DOCUMENTS.COMPANY_ID,
                    COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID,
                    COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
                    COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID,
                    COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID,
                    COMPANY_DOCUMENT_VERSIONS.STATUS,
                    COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT,
                    BUSINESS_REGISTRATION_OCR_RESULTS.ID,
                ).from(COMPANY_DOCUMENT_VERSIONS)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .join(BUSINESS_REGISTRATION_OCR_RESULTS)
                .on(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
                .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(documentReferencesVersion(command.versionId))
                .forUpdate()
                .fetchOne()
                ?: return null
        val companyId = record[COMPANY_DOCUMENTS.COMPANY_ID]
        val uploaderAccountId =
            requiredPersistenceValue(record[COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID], "업로드 Account ID가 없습니다.")
        if (companyId == null) {
            if (record[COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID] != command.ownerAccountId) return null
        } else {
            if (record[COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID] != command.versionId) return null
            val membership =
                tx
                    .select(COMPANY_MEMBERSHIPS.ROLE)
                    .from(COMPANY_MEMBERSHIPS)
                    .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                    .and(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(command.ownerAccountId))
                    .and(COMPANY_MEMBERSHIPS.STATUS.eq(ACTIVE_MEMBERSHIP_STATUS))
                    .forUpdate()
                    .fetchOne()
                    ?: return null
            if (membership[COMPANY_MEMBERSHIPS.ROLE] != ADMIN_ROLE && uploaderAccountId != command.ownerAccountId) {
                return null
            }
        }
        return ManualRetryTarget(
            status = requiredPersistenceValue(record[COMPANY_DOCUMENT_VERSIONS.STATUS], "공식 검증 상태가 없습니다."),
            retryExpiresAt = record[COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT],
            ocrResultId = requiredPersistenceValue(record[BUSINESS_REGISTRATION_OCR_RESULTS.ID], "공식 검증 OCR 결과 ID가 없습니다."),
        )
    }

    fun matchesVerifiedCompanyIdentity(
        tx: DSLContext,
        identity: BusinessVerificationJobIdentity,
        target: VerificationTarget,
    ): Boolean {
        val companyId = target.companyId ?: return false
        val businessNumber =
            tx
                .select(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED)
                .from(BUSINESS_REGISTRATION_OCR_RESULTS)
                .where(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(identity.ocrResultId))
                .and(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(identity.versionId))
                .fetchOne(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED)
                ?: return false
        val company =
            tx
                .select(
                    COMPANIES.BUSINESS_NUMBER,
                    COMPANIES.VERIFICATION_STATUS,
                    COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID,
                ).from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .forUpdate()
                .fetchOne()
                ?: return false
        if (
            company[COMPANIES.BUSINESS_NUMBER]?.trim() != businessNumber ||
            company[COMPANIES.VERIFICATION_STATUS] != COMPANY_VERIFIED ||
            company[COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID] != target.currentVersionId
        ) {
            return false
        }
        val businessIdentity =
            tx
                .select(
                    BUSINESS_IDENTITIES.STATUS,
                    BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID,
                    BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID,
                ).from(BUSINESS_IDENTITIES)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber))
                .forUpdate()
                .fetchOne()
                ?: return false
        return businessIdentity[BUSINESS_IDENTITIES.STATUS] == IDENTITY_VERIFIED &&
            businessIdentity[BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID] == companyId &&
            businessIdentity[BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID] == target.currentVersionId
    }

    fun applyAcceptedVersionTransition(
        tx: DSLContext,
        versionId: UUID,
        target: VerificationTarget,
        changedAt: OffsetDateTime,
    ) {
        if (!target.isCandidate) {
            requireVersionTransition(
                tx,
                versionId,
                VERSION_COMPANY_CONFIRMATION_REQUIRED,
                null,
                null,
                changedAt,
            )
            return
        }
        val targetStatus = if (target.companyId == null) VERSION_COMPANY_CONFIRMATION_REQUIRED else VERSION_VERIFIED
        val candidateUpdated =
            tx
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.STATUS, targetStatus)
                .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, null as String?)
                .set(COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT, null as OffsetDateTime?)
                .set(COMPANY_DOCUMENT_VERSIONS.MANAGED_CLEANUP_PENDING, false)
                .set(COMPANY_DOCUMENT_VERSIONS.ACTIVATED_AT, changedAt)
                .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, changedAt)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFICATION_PENDING))
                .execute()
        if (candidateUpdated != 1) throw VerificationCasConflictException()

        val replacedCurrent =
            tx
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.STATUS, VERSION_REPLACED)
                .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, changedAt)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(target.currentVersionId))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFIED))
                .execute()
        if (target.companyId != null && replacedCurrent != 1) throw VerificationCasConflictException()

        target.companyId?.let { companyId ->
            val companyUpdated =
                tx
                    .update(COMPANIES)
                    .set(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID, versionId)
                    .set(COMPANIES.VERIFIED_AT, changedAt)
                    .set(COMPANIES.UPDATED_AT, changedAt)
                    .where(COMPANIES.ID.eq(companyId))
                    .and(COMPANIES.VERIFICATION_STATUS.eq(COMPANY_VERIFIED))
                    .and(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID.eq(target.currentVersionId))
                    .execute()
            if (companyUpdated != 1) throw VerificationCasConflictException()
            val identityUpdated =
                tx
                    .update(BUSINESS_IDENTITIES)
                    .set(BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID, versionId)
                    .set(BUSINESS_IDENTITIES.VERIFIED_AT, changedAt)
                    .set(BUSINESS_IDENTITIES.UPDATED_AT, changedAt)
                    .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(companyBusinessNumber(tx, companyId)))
                    .and(BUSINESS_IDENTITIES.STATUS.eq(IDENTITY_VERIFIED))
                    .and(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID.eq(companyId))
                    .and(BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID.eq(target.currentVersionId))
                    .execute()
            if (identityUpdated != 1) throw VerificationCasConflictException()
        }

        val documentUpdated =
            tx
                .update(COMPANY_DOCUMENTS)
                .set(COMPANY_DOCUMENTS.CURRENT_VERSION_ID, versionId)
                .set(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID, null as UUID?)
                .set(COMPANY_DOCUMENTS.UPDATED_AT, changedAt)
                .where(COMPANY_DOCUMENTS.ID.eq(target.documentId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(DOCUMENT_ACTIVE))
                .and(COMPANY_DOCUMENTS.CURRENT_VERSION_ID.eq(target.currentVersionId))
                .and(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(versionId))
                .execute()
        if (documentUpdated != 1) throw VerificationCasConflictException()
    }

    fun requireVersionTransition(
        tx: DSLContext,
        versionId: UUID,
        targetStatus: String,
        failureCode: String?,
        retryExpiresAt: OffsetDateTime?,
        changedAt: OffsetDateTime,
        managedCleanupPending: Boolean = false,
    ) {
        val updated =
            tx
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.STATUS, targetStatus)
                .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, failureCode)
                .set(COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT, retryExpiresAt)
                .set(COMPANY_DOCUMENT_VERSIONS.MANAGED_CLEANUP_PENDING, managedCleanupPending)
                .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, changedAt)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(VERSION_VERIFICATION_PENDING))
                .execute()
        if (updated != 1) throw VerificationCasConflictException()
    }

    private fun companyBusinessNumber(
        tx: DSLContext,
        companyId: Long,
    ): String =
        requiredPersistenceValue(
            tx
                .select(COMPANIES.BUSINESS_NUMBER)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .fetchOne(COMPANIES.BUSINESS_NUMBER),
            "검증 회사 사업자번호가 없습니다.",
        ).trim()
}

internal data class VerificationTarget(
    val versionId: UUID,
    val documentId: UUID,
    val companyId: Long?,
    val currentVersionId: UUID,
    val replacementCandidateVersionId: UUID?,
    val uploaderAccountId: Long,
) {
    val isCandidate: Boolean = replacementCandidateVersionId == versionId
    val isAttachedCandidate: Boolean = companyId != null && isCandidate
}

internal data class ManualRetryTarget(
    val status: String,
    val retryExpiresAt: OffsetDateTime?,
    val ocrResultId: UUID,
)
