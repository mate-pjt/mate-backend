package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPermissionSql
import kr.co.mate.mate_api.application.port.out.companydocument.BusinessRegistrationExtractedFields
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrRetryOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingSnapshot
import kr.co.mate.mate_api.application.port.out.companydocument.FindCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentOcrRetryPersistenceCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobStatus
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_OCR_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 현재 또는 교체 후보 version 선택과 문서 권한을 query 안에서 강제하는 OCR 처리 adapter다. */
@Repository
class CompanyDocumentProcessingPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentProcessingPersistencePort {
    override fun findCurrentProcessing(command: FindCompanyDocumentProcessingCommand): CompanyDocumentProcessingSnapshot? =
        try {
            findSnapshot(dsl, command.accountId, command.documentId)
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 처리 상태를 조회할 수 없습니다.")
        }

    /**
     * 회사 연결 전 ACTIVE 서류는 계정·종류마다 하나다(uq_company_documents_active_owner_type).
     * 찾기와 상태 읽기를 한 SQL로 묶어, 그 사이 회사 등록이 끝난 서류를 진행 중으로 돌려주지 않는다.
     */
    override fun findInProgressProcessing(ownerAccountId: Long): CompanyDocumentProcessingSnapshot? =
        try {
            dsl
                .fetchOne(
                    IN_PROGRESS_PROCESSING_SQL,
                    ownerAccountId,
                    ownerAccountId,
                    CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
                    ownerAccountId,
                    CompanyDocumentType.BUSINESS_REGISTRATION.name,
                )?.toSnapshot()
        } catch (_: DataAccessException) {
            persistenceError("진행 중인 회사 문서를 조회할 수 없습니다.")
        }

    override fun requestManualRetry(command: RequestCompanyDocumentOcrRetryPersistenceCommand): CompanyDocumentOcrRetryOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                tx.fetch(
                    "select pg_advisory_xact_lock(hashtextextended(?, 74))",
                    "${command.accountId}:${command.idempotencyKey}",
                )

                findIdempotentRequest(tx, command)?.let { existing ->
                    if (existing.documentId != command.documentId || existing.versionId != command.versionId) {
                        return@transactionResult CompanyDocumentOcrRetryOutcome.IdempotencyConflict
                    }
                    if (!tx.canRetrySelectedVersion(command.accountId, command.documentId, command.versionId)) {
                        return@transactionResult CompanyDocumentOcrRetryOutcome.NotFound
                    }
                    val snapshot =
                        findSnapshot(tx, command.accountId, command.documentId)
                            ?: return@transactionResult CompanyDocumentOcrRetryOutcome.NotFound
                    if (snapshot.versionId != existing.versionId || !snapshot.canViewOriginal) {
                        return@transactionResult CompanyDocumentOcrRetryOutcome.NotFound
                    }
                    return@transactionResult CompanyDocumentOcrRetryOutcome.Accepted(snapshot, replayed = true)
                }

                val locked =
                    tx
                        .select(
                            COMPANY_DOCUMENT_VERSIONS.ID,
                            COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER,
                            COMPANY_DOCUMENT_VERSIONS.SHA256,
                            COMPANY_DOCUMENT_VERSIONS.STATUS,
                            COMPANY_DOCUMENT_VERSIONS.OCR_RETRY_EXPIRES_AT,
                        ).from(COMPANY_DOCUMENT_VERSIONS)
                        .join(COMPANY_DOCUMENTS)
                        .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                        .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                        .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                        .and(selectedVersion())
                        .and(retryAuthorization(command.accountId))
                        .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                        .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentOcrRetryOutcome.NotFound

                if (locked[COMPANY_DOCUMENT_VERSIONS.STATUS] != CompanyDocumentVersionStatus.OCR_FAILED.name) {
                    return@transactionResult CompanyDocumentOcrRetryOutcome.InvalidState
                }
                val retryExpiresAt =
                    required(
                        locked[COMPANY_DOCUMENT_VERSIONS.OCR_RETRY_EXPIRES_AT],
                        "회사 문서 OCR 수동 재시도 만료 시각이 없습니다.",
                    )
                if (!retryExpiresAt.isAfter(command.requestedAt)) {
                    return@transactionResult CompanyDocumentOcrRetryOutcome.Expired
                }

                val nextGeneration =
                    required(
                        tx
                            .select(DSL.max(COMPANY_DOCUMENT_OCR_JOBS.PROCESSING_GENERATION))
                            .from(COMPANY_DOCUMENT_OCR_JOBS)
                            .where(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID.eq(command.versionId))
                            .fetchOne(0, Int::class.java),
                        "회사 문서 OCR generation을 찾을 수 없습니다.",
                    ) + 1
                val sha256 = required(locked[COMPANY_DOCUMENT_VERSIONS.SHA256], "회사 문서 OCR checksum이 없습니다.")

                val updated =
                    tx
                        .update(COMPANY_DOCUMENT_VERSIONS)
                        .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.OCR_PENDING.name)
                        .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, null as String?)
                        .set(COMPANY_DOCUMENT_VERSIONS.OCR_RETRY_EXPIRES_AT, null as OffsetDateTime?)
                        .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.requestedAt)
                        .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                        .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.OCR_FAILED.name))
                        .and(COMPANY_DOCUMENT_VERSIONS.OCR_RETRY_EXPIRES_AT.gt(command.requestedAt))
                        .execute()
                if (updated != 1) return@transactionResult CompanyDocumentOcrRetryOutcome.InvalidState

                tx
                    .insertInto(COMPANY_DOCUMENT_OCR_JOBS)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.ID, command.jobId)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID, command.versionId)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.SHA256, sha256)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.PROCESSING_GENERATION, nextGeneration)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, CompanyDocumentOcrJobStatus.PENDING.name)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT, 0)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, command.requestedAt)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.REQUESTED_BY_ACCOUNT_ID, command.accountId)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.IDEMPOTENCY_KEY, command.idempotencyKey)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.CREATED_AT, command.requestedAt)
                    .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.requestedAt)
                    .execute()

                val snapshot =
                    findSnapshot(tx, command.accountId, command.documentId)
                        ?: throw PersistenceConsistencyException()
                if (snapshot.versionId != command.versionId || !snapshot.canViewOriginal) {
                    throw PersistenceConsistencyException()
                }
                CompanyDocumentOcrRetryOutcome.Accepted(snapshot, replayed = false)
            }
        } catch (_: PersistenceConsistencyException) {
            persistenceError("회사 문서 OCR 수동 재시도 상태가 일치하지 않습니다.")
        } catch (_: DataAccessException) {
            persistenceError("회사 문서 OCR 수동 재시도를 저장할 수 없습니다.")
        }

    /** 개인 문서는 조회 계정과 소유자가 같아야 한다. 회사 귀속 후에는 원본 열람 권한이 있어도 검증 당시 전화번호를 제외한다. */
    private fun findSnapshot(
        tx: DSLContext,
        accountId: Long,
        documentId: UUID,
    ): CompanyDocumentProcessingSnapshot? =
        tx
            .fetchOne(
                CURRENT_PROCESSING_SQL,
                accountId,
                accountId,
                CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
                documentId,
                accountId,
                accountId,
            )?.toSnapshot()

    /** 두 조회가 함께 쓰는 결과 행을 처리 정보로 바꾼다. 원본 열람 권한이 없으면 판독값과 제안을 비운다. */
    private fun Record.toSnapshot(): CompanyDocumentProcessingSnapshot {
        val record = this
        val status = record.get("status", String::class.java).toVersionStatus()
        val canViewOriginal = record.get("can_view_original", Boolean::class.java) == true
        val companyName = record.get("company_name", String::class.java)
        val businessAddress = record.get("business_address", String::class.java)
        val fields =
            if (canViewOriginal && status in OCR_COMPLETED_STATUSES) {
                if (companyName == null && businessAddress == null) {
                    null
                } else {
                    BusinessRegistrationExtractedFields(
                        required(record.get("business_number", String::class.java), "사업자등록번호 OCR 결과가 없습니다."),
                        required(companyName, "회사명 OCR 결과가 없습니다."),
                        required(record.get("representative_name", String::class.java), "대표자명 OCR 결과가 없습니다."),
                        required(record.get("opening_date", String::class.java), "개업일 OCR 결과가 없습니다."),
                        required(businessAddress, "사업장 주소 OCR 결과가 없습니다."),
                    )
                }
            } else {
                null
            }
        val retryExpiresAt =
            when (status) {
                CompanyDocumentVersionStatus.OCR_FAILED -> record.get("ocr_retry_expires_at", OffsetDateTime::class.java)
                CompanyDocumentVersionStatus.VERIFICATION_FAILED ->
                    record.get("verification_retry_expires_at", OffsetDateTime::class.java)
                else -> null
            }
        val proposalId =
            if (canViewOriginal && status == CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED) {
                required(record.get("proposal_id", UUID::class.java), "회사 등록 제안 ID가 없습니다.")
            } else {
                null
            }
        return CompanyDocumentProcessingSnapshot(
            documentId = required(record.get("document_id", UUID::class.java), "회사 문서 ID가 없습니다."),
            versionId = required(record.get("version_id", UUID::class.java), "회사 문서 version ID가 없습니다."),
            versionNumber = required(record.get("version_number", Int::class.java), "회사 문서 version 번호가 없습니다."),
            documentType = record.get("document_type", String::class.java).toDocumentType(),
            status = status,
            failureCode = record.get("failure_code", String::class.java),
            retryExpiresAt = retryExpiresAt,
            proposalId = proposalId,
            updatedAt = required(record.get("updated_at", OffsetDateTime::class.java), "회사 문서 수정 시각이 없습니다."),
            extractedFields = fields,
            filename = required(record.get("original_filename", String::class.java), "회사 문서 파일명이 없습니다."),
            contentType = required(record.get("content_type", String::class.java), "회사 문서 MIME이 없습니다."),
            sizeBytes = required(record.get("size_bytes", Long::class.java), "회사 문서 크기가 없습니다."),
            pageCount = record.get("page_count", Int::class.java),
            uploaderAccountId = required(record.get("uploader_account_id", Long::class.java), "회사 문서 업로더가 없습니다."),
            uploaderDisplayName = record.get("uploader_display_name_snapshot", String::class.java),
            uploadedAt = required(record.get("uploaded_at", OffsetDateTime::class.java), "회사 문서 업로드 시각이 없습니다."),
            modifiedAt = required(record.get("modified_at", OffsetDateTime::class.java), "회사 문서 수정 시각이 없습니다."),
            validFrom = record.get("valid_from", LocalDate::class.java),
            validUntil = record.get("valid_until", LocalDate::class.java),
            current = record.get("is_current_version", Boolean::class.java) == true,
            verificationEvidence = record.get("verification_evidence", Boolean::class.java) == true,
            canViewOriginal = canViewOriginal,
            proposedTelephoneNumber = record.get("proposed_phone_number", String::class.java),
        )
    }

    /** pointer가 가리키는 version과 회사 귀속 단계별 mutation 권한을 한 조건으로 묶는다. */
    private fun DSLContext.canRetrySelectedVersion(
        accountId: Long,
        documentId: UUID,
        versionId: UUID,
    ): Boolean =
        fetchExists(
            selectOne()
                .from(COMPANY_DOCUMENT_VERSIONS)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .where(COMPANY_DOCUMENTS.ID.eq(documentId))
                .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
                .and(selectedVersion())
                .and(retryAuthorization(accountId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull),
        )

    /** 교체 후보 pointer가 살아 있으면 후보를, 없으면 current를 선택한다. */
    private fun selectedVersion() =
        COMPANY_DOCUMENT_VERSIONS.ID.eq(
            DSL.coalesce(
                COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID,
                COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
            ),
        )

    /** 미귀속 owner 또는 귀속 회사의 문서관리 leaf만 mutation을 허용한다. */
    private fun retryAuthorization(accountId: Long) =
        COMPANY_DOCUMENTS.COMPANY_ID
            .isNull
            .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(accountId))
            .or(
                COMPANY_DOCUMENTS.COMPANY_ID
                    .isNotNull
                    .and(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                    .and(
                        CompanyMembershipPermissionSql.exists(
                            COMPANY_DOCUMENTS.COMPANY_ID,
                            accountId,
                            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
                        ),
                    ),
            )

    private fun findIdempotentRequest(
        tx: DSLContext,
        command: RequestCompanyDocumentOcrRetryPersistenceCommand,
    ): ExistingManualRetry? =
        tx
            .select(COMPANY_DOCUMENTS.ID, COMPANY_DOCUMENT_VERSIONS.ID)
            .from(COMPANY_DOCUMENT_OCR_JOBS)
            .join(COMPANY_DOCUMENT_VERSIONS)
            .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID))
            .join(COMPANY_DOCUMENTS)
            .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
            .where(COMPANY_DOCUMENT_OCR_JOBS.REQUESTED_BY_ACCOUNT_ID.eq(command.accountId))
            .and(COMPANY_DOCUMENT_OCR_JOBS.IDEMPOTENCY_KEY.eq(command.idempotencyKey))
            .fetchOne()
            ?.let {
                ExistingManualRetry(
                    required(it[COMPANY_DOCUMENTS.ID], "회사 문서 ID가 없습니다."),
                    required(it[COMPANY_DOCUMENT_VERSIONS.ID], "회사 문서 version ID가 없습니다."),
                )
            }

    private fun String?.toVersionStatus(): CompanyDocumentVersionStatus =
        runCatching { CompanyDocumentVersionStatus.valueOf(required(this, "회사 문서 상태가 없습니다.")) }
            .getOrElse { persistenceError("회사 문서 상태가 올바르지 않습니다.") }

    private fun String?.toDocumentType(): CompanyDocumentType =
        runCatching { CompanyDocumentType.valueOf(required(this, "회사 문서 형식이 없습니다.")) }
            .getOrElse { persistenceError("회사 문서 형식이 올바르지 않습니다.") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class ExistingManualRetry(
        val documentId: UUID,
        val versionId: UUID,
    )

    private class PersistenceConsistencyException : RuntimeException()

    private companion object {
        const val ACTIVE_DOCUMENT_STATUS = "ACTIVE"
        val PROCESSING_SELECT =
            """
            SELECT d.id AS document_id, d.document_type, v.id AS version_id, v.version_number, v.status,
                   v.failure_code, v.ocr_retry_expires_at, v.verification_retry_expires_at, v.updated_at,
                   v.original_filename, COALESCE(v.confirmed_content_type, v.declared_content_type) AS content_type,
                   COALESCE(v.confirmed_size_bytes, v.declared_size_bytes) AS size_bytes, o.page_count,
                   v.uploader_account_id, v.uploader_display_name_snapshot,
                   COALESCE(v.upload_confirmed_at, v.created_at) AS uploaded_at,
                   COALESCE(v.activated_at, v.upload_confirmed_at, v.created_at) AS modified_at,
                   v.valid_from, v.valid_until,
                   o.business_number_normalized AS business_number,
                   o.company_name_normalized AS company_name,
                   o.representative_name_normalized AS representative_name,
                   o.opening_date_normalized AS opening_date,
                   o.business_address_normalized AS business_address, r.id AS proposal_id,
                   CASE WHEN d.company_id IS NULL THEN r.proposed_phone_number END AS proposed_phone_number,
                   (v.id = d.current_version_id) AS is_current_version,
                   EXISTS (
                       SELECT 1 FROM companies c
                       JOIN company_document_versions evidence ON evidence.id = c.verified_by_document_version_id
                       WHERE c.id = d.company_id AND c.deleted_at IS NULL AND evidence.document_id = d.id
                   ) AS verification_evidence,
                   (d.company_id IS NULL AND d.owner_account_id = ?
                     OR ${CompanyMembershipPermissionSql.RAW_DOCUMENT_EXISTS}) AS can_view_original
            FROM company_documents d
            JOIN company_document_versions v
              ON v.id = COALESCE(d.replacement_candidate_version_id, d.current_version_id)
            LEFT JOIN business_registration_ocr_results o ON o.version_id = v.id
            LEFT JOIN business_registration_verification_results r ON r.version_id = v.id
            """.trimIndent()
        val CURRENT_PROCESSING_SQL =
            """
            $PROCESSING_SELECT
            WHERE d.id = ? AND d.status = 'ACTIVE' AND d.deleted_at IS NULL
              AND ((d.company_id IS NULL AND d.owner_account_id = ?)
                OR (d.company_id IS NOT NULL AND EXISTS (
                  SELECT 1 FROM company_memberships membership
                  WHERE membership.company_id = d.company_id AND membership.account_id = ?
                    AND membership.status = 'ACTIVE'))
              )
            """.trimIndent()
        val IN_PROGRESS_PROCESSING_SQL =
            """
            $PROCESSING_SELECT
            WHERE d.owner_account_id = ? AND d.document_type = ?
              AND d.company_id IS NULL AND d.status = 'ACTIVE' AND d.deleted_at IS NULL
            """.trimIndent()
        val OCR_COMPLETED_STATUSES =
            setOf(
                CompanyDocumentVersionStatus.OCR_SUCCEEDED,
                CompanyDocumentVersionStatus.VERIFICATION_PENDING,
                CompanyDocumentVersionStatus.VERIFICATION_FAILED,
                CompanyDocumentVersionStatus.VERIFICATION_REJECTED,
                CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
                CompanyDocumentVersionStatus.VERIFIED,
            )
    }
}
