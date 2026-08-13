package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ActiveCompanyDocumentSeriesConflictException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionCandidate
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionQuery
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentCompletionRecord
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReplacementSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadRecord
import kr.co.mate.mate_api.application.port.out.companydocument.ConfirmCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RejectCompanyDocumentUploadCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RenewCompanyDocumentUploadUrlCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyDocumentVersionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_OCR_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** PostgreSQL 제약과 짧은 jOOQ transaction으로 업로드 생성·완료의 멱등성과 원자성을 보장한다. */
@Repository
class CompanyDocumentUploadPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentUploadPersistencePort,
    CompanyDocumentCompletionPersistencePort,
    CompanyDocumentReplacementPersistencePort {
    /** 먼저 멱등 행을 조회하고, 동시 insert 충돌 뒤에도 같은 키를 다시 조회해 승자 결과로 수렴한다. */
    override fun createOrFind(command: InitialCompanyDocumentSaveCommand): CompanyDocumentUploadRecord {
        findByIdempotency(command.uploaderAccountId, command.idempotencyKey)?.let { return it }
        try {
            dsl.transaction { configuration ->
                val tx = DSL.using(configuration)
                tx
                    .insertInto(COMPANY_DOCUMENTS)
                    .set(COMPANY_DOCUMENTS.ID, command.documentId)
                    .set(COMPANY_DOCUMENTS.DOCUMENT_TYPE, command.upload.documentType.name)
                    .set(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID, command.uploaderAccountId)
                    .set(COMPANY_DOCUMENTS.COMPANY_ID, null as Long?)
                    .set(COMPANY_DOCUMENTS.CURRENT_VERSION_ID, command.versionId)
                    .set(COMPANY_DOCUMENTS.STATUS, "ACTIVE")
                    .set(COMPANY_DOCUMENTS.CREATED_AT, command.createdAt)
                    .set(COMPANY_DOCUMENTS.UPDATED_AT, command.createdAt)
                    .execute()
                tx
                    .insertInto(COMPANY_DOCUMENT_VERSIONS)
                    .set(COMPANY_DOCUMENT_VERSIONS.ID, command.versionId)
                    .set(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID, command.documentId)
                    .set(COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER, 1)
                    .set(COMPANY_DOCUMENT_VERSIONS.REPLACES_VERSION_ID, null as java.util.UUID?)
                    .set(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID, command.uploaderAccountId)
                    .set(COMPANY_DOCUMENT_VERSIONS.IDEMPOTENCY_KEY, command.idempotencyKey)
                    .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.UPLOAD_READY.name)
                    .set(COMPANY_DOCUMENT_VERSIONS.ORIGINAL_FILENAME, command.upload.originalFilename)
                    .set(COMPANY_DOCUMENT_VERSIONS.DECLARED_CONTENT_TYPE, command.upload.contentType)
                    .set(COMPANY_DOCUMENT_VERSIONS.DECLARED_SIZE_BYTES, command.upload.sizeBytes)
                    .set(COMPANY_DOCUMENT_VERSIONS.SHA256, command.upload.sha256)
                    .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET, command.storageLocation.bucket)
                    .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY, command.storageLocation.key)
                    .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_URL_ISSUED_AT, command.uploadUrlIssuedAt)
                    .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_URL_EXPIRES_AT, command.uploadUrlExpiresAt)
                    .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_SESSION_EXPIRES_AT, command.uploadSessionExpiresAt)
                    .set(
                        COMPANY_DOCUMENT_VERSIONS.UPLOADER_DISPLAY_NAME_SNAPSHOT,
                        tx
                            .select(kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS.NAME)
                            .from(kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS)
                            .where(
                                kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS.ID
                                    .eq(command.uploaderAccountId),
                            ).asField(),
                    ).set(COMPANY_DOCUMENT_VERSIONS.ACTIVATED_AT, command.createdAt)
                    .set(COMPANY_DOCUMENT_VERSIONS.CREATED_AT, command.createdAt)
                    .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.createdAt)
                    .execute()
            }
            return findByIdempotency(command.uploaderAccountId, command.idempotencyKey)
                ?: persistenceError("회사 문서 저장 결과가 없습니다.")
        } catch (exception: DataIntegrityViolationException) {
            findByIdempotency(command.uploaderAccountId, command.idempotencyKey)?.let { return it }
            if (exception.postgresConstraintName() == ACTIVE_SERIES_CONSTRAINT) {
                throw ActiveCompanyDocumentSeriesConflictException(exception)
            }
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        } catch (_: DataAccessException) {
            return recoverInitialCommitResponse(command)
        }
    }

    /** document row를 잠가 권한·current·기존 후보·멱등 키를 한 순서로 판정한다. */
    override fun createOrFindCandidate(command: CompanyDocumentReplacementSaveCommand): CompanyDocumentReplacementOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val document =
                    tx
                        .select(
                            COMPANY_DOCUMENTS.ID,
                            COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID,
                            COMPANY_DOCUMENTS.COMPANY_ID,
                            COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
                            COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID,
                        ).from(COMPANY_DOCUMENTS)
                        .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                        .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                        .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentReplacementOutcome.NotFound

                val currentVersionId =
                    required(document[COMPANY_DOCUMENTS.CURRENT_VERSION_ID], "회사 문서 current version이 없습니다.")
                val companyId = document[COMPANY_DOCUMENTS.COMPANY_ID]
                if (
                    !tx.canCreateReplacement(
                        command.uploaderAccountId,
                        document[COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID],
                        companyId,
                        currentVersionId,
                    )
                ) {
                    return@transactionResult CompanyDocumentReplacementOutcome.NotFound
                }

                val candidateVersionId = document[COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID]
                tx.findByIdempotency(command.uploaderAccountId, command.idempotencyKey)?.let { existing ->
                    return@transactionResult if (
                        candidateVersionId == existing.versionId &&
                        existing.status == CompanyDocumentVersionStatus.UPLOAD_READY &&
                        existing.documentId == command.documentId &&
                        existing.replacesVersionId == command.replacesVersionId &&
                        existing.upload == command.upload
                    ) {
                        CompanyDocumentReplacementOutcome.Accepted(existing)
                    } else {
                        CompanyDocumentReplacementOutcome.IdempotencyConflict
                    }
                }

                if (currentVersionId != command.replacesVersionId) {
                    return@transactionResult CompanyDocumentReplacementOutcome.StaleCurrent
                }
                if (candidateVersionId != null && !tx.isTerminalFailedCandidate(candidateVersionId)) {
                    return@transactionResult CompanyDocumentReplacementOutcome.CandidateConflict
                }
                candidateVersionId?.let { tx.scheduleReplacedCandidateCleanup(it) }

                val nextVersionNumber =
                    required(
                        tx
                            .select(DSL.max(COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER))
                            .from(COMPANY_DOCUMENT_VERSIONS)
                            .where(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(command.documentId))
                            .fetchOne(0, Int::class.java),
                        "회사 문서 version 번호를 찾을 수 없습니다.",
                    ) + 1
                tx.insertReplacementVersion(command, nextVersionNumber)
                val candidateCondition =
                    candidateVersionId?.let(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID::eq)
                        ?: COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.isNull
                val updated =
                    tx
                        .update(COMPANY_DOCUMENTS)
                        .set(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID, command.versionId)
                        .set(COMPANY_DOCUMENTS.UPDATED_AT, command.createdAt)
                        .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                        .and(COMPANY_DOCUMENTS.CURRENT_VERSION_ID.eq(command.replacesVersionId))
                        .and(candidateCondition)
                        .execute()
                if (updated != 1) throw ReplacementCandidateCasConflictException()

                val saved =
                    tx.findByIdempotency(command.uploaderAccountId, command.idempotencyKey)
                        ?: persistenceError("회사 문서 교체 후보 저장 결과가 없습니다.")
                CompanyDocumentReplacementOutcome.Accepted(saved)
            }
        } catch (_: ReplacementCandidateCasConflictException) {
            CompanyDocumentReplacementOutcome.CandidateConflict
        } catch (exception: DataIntegrityViolationException) {
            recoverReplacementRace(command, exception)
        } catch (_: DataAccessException) {
            recoverPersistedReplacement(command)
        }

    /** session이 남은 UPLOAD_READY version의 마지막 PUT URL 발급 창을 조건부 갱신한다. */
    override fun renewUploadUrl(command: RenewCompanyDocumentUploadUrlCommand): CompanyDocumentUploadRecord? =
        try {
            dsl
                .update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_URL_ISSUED_AT, command.issuedAt)
                .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_URL_EXPIRES_AT, command.expiresAt)
                .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.issuedAt)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.UPLOAD_READY.name))
                .and(COMPANY_DOCUMENT_VERSIONS.UPLOAD_SESSION_EXPIRES_AT.gt(command.issuedAt))
                .returning()
                .fetchOne()
                ?.toRecord()
        } catch (exception: DataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

    /** ACTIVE 문서의 허용된 current 또는 replacement candidate를 Account 권한과 함께 조회한다. */
    override fun findCompletionCandidate(query: CompanyDocumentCompletionQuery): CompanyDocumentCompletionCandidate? =
        try {
            dsl
                .selectFrom(COMPANY_DOCUMENT_VERSIONS)
                .where(authorizedProcessableVersion(query))
                .fetchOne()
                ?.toCompletionCandidate()
        } catch (exception: DataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

    /** 조건부 상태 전이의 승자만 같은 transaction에서 durable OCR job을 생성한다. */
    override fun confirmAndEnqueue(command: ConfirmCompanyDocumentUploadCommand): CompanyDocumentCompletionRecord? =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val updated =
                    tx
                        .update(COMPANY_DOCUMENT_VERSIONS)
                        .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.OCR_PENDING.name)
                        .set(COMPANY_DOCUMENT_VERSIONS.CONFIRMED_CONTENT_TYPE, command.contentType)
                        .set(COMPANY_DOCUMENT_VERSIONS.CONFIRMED_SIZE_BYTES, command.sizeBytes)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_VERSION_ID, command.storageVersionId.value)
                        .set(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_BUCKET, COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET)
                        .set(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_KEY, COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY)
                        .set(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_STORAGE_VERSION_ID, command.storageVersionId.value)
                        .set(COMPANY_DOCUMENT_VERSIONS.SOURCE_CLEANUP_PENDING, false)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_ENCRYPTION, command.storageEncryption.name)
                        .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_UPLOADED_AT, command.storageUploadedAt)
                        .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_CONFIRMED_AT, command.confirmedAt)
                        .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.confirmedAt)
                        .where(authorizedProcessableVersion(command.query))
                        .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.UPLOAD_READY.name))
                        .and(COMPANY_DOCUMENT_VERSIONS.UPLOAD_SESSION_EXPIRES_AT.gt(command.confirmedAt))
                        .execute()
                if (updated == 1) {
                    tx
                        .insertInto(COMPANY_DOCUMENT_OCR_JOBS)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.ID, command.ocrJobId)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.VERSION_ID, command.query.versionId)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.SHA256, command.sha256)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.PROCESSING_GENERATION, 1)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.STATUS, "PENDING")
                        .set(COMPANY_DOCUMENT_OCR_JOBS.ATTEMPT_COUNT, 0)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.NEXT_ATTEMPT_AT, command.confirmedAt)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.CREATED_AT, command.confirmedAt)
                        .set(COMPANY_DOCUMENT_OCR_JOBS.UPDATED_AT, command.confirmedAt)
                        .execute()
                }
                tx.findCompletionRecord(command.query)
            }
        } catch (exception: DataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

    /** metadata 불일치의 조건부 승자만 안전한 실패 코드와 재업로드 상태를 저장한다. */
    override fun rejectIntegrity(command: RejectCompanyDocumentUploadCommand): CompanyDocumentCompletionRecord? =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                tx
                    .update(COMPANY_DOCUMENT_VERSIONS)
                    .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.REUPLOAD_REQUIRED.name)
                    .set(COMPANY_DOCUMENT_VERSIONS.FAILURE_CODE, command.failureCode.name)
                    .set(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_PURGE_PENDING, true)
                    .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.failedAt)
                    .where(authorizedProcessableVersion(command.query))
                    .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.UPLOAD_READY.name))
                    .execute()
                tx.findCompletionRecord(command.query)
            }
        } catch (exception: DataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

    /** uploader와 UUID 멱등 키로 version을 찾고 application read model로 변환한다. */
    private fun findByIdempotency(
        uploaderAccountId: Long,
        idempotencyKey: java.util.UUID,
    ): CompanyDocumentUploadRecord? =
        dsl
            .selectFrom(COMPANY_DOCUMENT_VERSIONS)
            .where(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID.eq(uploaderAccountId))
            .and(COMPANY_DOCUMENT_VERSIONS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .fetchOne()
            ?.toRecord()

    private fun DSLContext.findByIdempotency(
        uploaderAccountId: Long,
        idempotencyKey: UUID,
    ): CompanyDocumentUploadRecord? =
        selectFrom(COMPANY_DOCUMENT_VERSIONS)
            .where(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID.eq(uploaderAccountId))
            .and(COMPANY_DOCUMENT_VERSIONS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .fetchOne()
            ?.toRecord()

    /** 회사 귀속 전 owner 또는 귀속 후 ACTIVE ADMIN/current 업로더만 교체를 시작할 수 있다. */
    private fun DSLContext.canCreateReplacement(
        accountId: Long,
        ownerAccountId: Long?,
        companyId: Long?,
        currentVersionId: UUID,
    ): Boolean {
        if (companyId == null) return ownerAccountId == accountId
        return fetchExists(
            selectOne()
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(ACTIVE_MEMBERSHIP_STATUS))
                .and(
                    COMPANY_MEMBERSHIPS.ROLE.eq(ADMIN_ROLE).or(
                        DSL.exists(
                            DSL
                                .selectOne()
                                .from(COMPANY_DOCUMENT_VERSIONS)
                                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(currentVersionId))
                                .and(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID.eq(accountId)),
                        ),
                    ),
                ),
        )
    }

    private fun DSLContext.isTerminalFailedCandidate(versionId: UUID): Boolean =
        fetchExists(
            selectOne()
                .from(COMPANY_DOCUMENT_VERSIONS)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
                .and(
                    COMPANY_DOCUMENT_VERSIONS.STATUS
                        .eq(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED.name)
                        .or(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.OCR_FAILED.name))
                        .or(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.VERIFICATION_REJECTED.name))
                        .or(
                            COMPANY_DOCUMENT_VERSIONS.STATUS
                                .eq(CompanyDocumentVersionStatus.VERIFICATION_FAILED.name)
                                .and(
                                    COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT.le(
                                        DSL.currentOffsetDateTime(),
                                    ),
                                ),
                        ).or(
                            COMPANY_DOCUMENT_VERSIONS.STATUS
                                .eq(CompanyDocumentVersionStatus.UPLOAD_READY.name)
                                .and(COMPANY_DOCUMENT_VERSIONS.UPLOAD_SESSION_EXPIRES_AT.le(DSL.currentOffsetDateTime())),
                        ),
                ),
        )

    /** 교체 대상에 맞춰 managed exact cleanup 또는 quarantine key 전체 purge를 durable하게 예약한다. */
    private fun DSLContext.scheduleReplacedCandidateCleanup(versionId: UUID) {
        update(COMPANY_DOCUMENT_VERSIONS)
            .set(COMPANY_DOCUMENT_VERSIONS.MANAGED_CLEANUP_PENDING, true)
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
            .and(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.VERIFICATION_FAILED.name))
            .and(COMPANY_DOCUMENT_VERSIONS.VERIFICATION_RETRY_EXPIRES_AT.le(DSL.currentOffsetDateTime()))
            .execute()
        update(COMPANY_DOCUMENT_VERSIONS)
            .set(COMPANY_DOCUMENT_VERSIONS.QUARANTINE_PURGE_PENDING, true)
            .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(versionId))
            .and(
                COMPANY_DOCUMENT_VERSIONS.STATUS
                    .eq(CompanyDocumentVersionStatus.OCR_FAILED.name)
                    .or(COMPANY_DOCUMENT_VERSIONS.STATUS.eq(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED.name))
                    .or(
                        COMPANY_DOCUMENT_VERSIONS.STATUS
                            .eq(CompanyDocumentVersionStatus.UPLOAD_READY.name)
                            .and(COMPANY_DOCUMENT_VERSIONS.UPLOAD_SESSION_EXPIRES_AT.le(DSL.currentOffsetDateTime())),
                    ),
            ).execute()
    }

    /** 후보 version은 current를 바꾸지 않고 activated_at이 비어 있는 UPLOAD_READY로 저장한다. */
    private fun DSLContext.insertReplacementVersion(
        command: CompanyDocumentReplacementSaveCommand,
        versionNumber: Int,
    ) {
        insertInto(COMPANY_DOCUMENT_VERSIONS)
            .set(COMPANY_DOCUMENT_VERSIONS.ID, command.versionId)
            .set(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID, command.documentId)
            .set(COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER, versionNumber)
            .set(COMPANY_DOCUMENT_VERSIONS.REPLACES_VERSION_ID, command.replacesVersionId)
            .set(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID, command.uploaderAccountId)
            .set(COMPANY_DOCUMENT_VERSIONS.IDEMPOTENCY_KEY, command.idempotencyKey)
            .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.UPLOAD_READY.name)
            .set(COMPANY_DOCUMENT_VERSIONS.ORIGINAL_FILENAME, command.upload.originalFilename)
            .set(COMPANY_DOCUMENT_VERSIONS.DECLARED_CONTENT_TYPE, command.upload.contentType)
            .set(COMPANY_DOCUMENT_VERSIONS.DECLARED_SIZE_BYTES, command.upload.sizeBytes)
            .set(COMPANY_DOCUMENT_VERSIONS.SHA256, command.upload.sha256)
            .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_BUCKET, command.storageLocation.bucket)
            .set(COMPANY_DOCUMENT_VERSIONS.STORAGE_KEY, command.storageLocation.key)
            .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_URL_ISSUED_AT, command.uploadUrlIssuedAt)
            .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_URL_EXPIRES_AT, command.uploadUrlExpiresAt)
            .set(COMPANY_DOCUMENT_VERSIONS.UPLOAD_SESSION_EXPIRES_AT, command.uploadSessionExpiresAt)
            .set(
                COMPANY_DOCUMENT_VERSIONS.UPLOADER_DISPLAY_NAME_SNAPSHOT,
                select(ACCOUNTS.NAME).from(ACCOUNTS).where(ACCOUNTS.ID.eq(command.uploaderAccountId)).asField(),
            ).set(COMPANY_DOCUMENT_VERSIONS.ACTIVATED_AT, null as OffsetDateTime?)
            .set(COMPANY_DOCUMENT_VERSIONS.CREATED_AT, command.createdAt)
            .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, command.createdAt)
            .execute()
    }

    /** 동시 멱등 insert unique만 안전하게 재조회하고 다른 제약 위반은 내부 오류로 보존한다. */
    private fun recoverReplacementRace(
        command: CompanyDocumentReplacementSaveCommand,
        exception: DataIntegrityViolationException,
    ): CompanyDocumentReplacementOutcome {
        if (exception.postgresConstraintName() != IDEMPOTENCY_CONSTRAINT) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        return recoverPersistedReplacement(command)
    }

    /** commit 응답 유실 뒤 멱등 행과 candidate pointer가 같은 요청을 가리킬 때 저장 결과로 수렴한다. */
    private fun recoverPersistedReplacement(command: CompanyDocumentReplacementSaveCommand): CompanyDocumentReplacementOutcome {
        return try {
            val existing =
                findByIdempotency(command.uploaderAccountId, command.idempotencyKey)
                    ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            val document =
                dsl
                    .select(
                        COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID,
                        COMPANY_DOCUMENTS.COMPANY_ID,
                        COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
                        COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID,
                    ).from(COMPANY_DOCUMENTS)
                    .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                    .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                    .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                    .fetchOne()
                    ?: return CompanyDocumentReplacementOutcome.NotFound
            val currentVersionId =
                required(document[COMPANY_DOCUMENTS.CURRENT_VERSION_ID], "회사 문서 current version이 없습니다.")
            if (
                !dsl.canCreateReplacement(
                    command.uploaderAccountId,
                    document[COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID],
                    document[COMPANY_DOCUMENTS.COMPANY_ID],
                    currentVersionId,
                )
            ) {
                return CompanyDocumentReplacementOutcome.NotFound
            }
            val candidateId = document[COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID]
            if (
                existing.documentId != command.documentId ||
                existing.replacesVersionId != command.replacesVersionId ||
                existing.upload != command.upload
            ) {
                CompanyDocumentReplacementOutcome.IdempotencyConflict
            } else if (candidateId != existing.versionId || existing.status != CompanyDocumentVersionStatus.UPLOAD_READY) {
                CompanyDocumentReplacementOutcome.CandidateConflict
            } else {
                CompanyDocumentReplacementOutcome.Accepted(existing)
            }
        } catch (_: DataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    /** 최초 생성 commit 응답 유실 뒤 같은 멱등 payload와 current pointer가 남았는지 재확인한다. */
    private fun recoverInitialCommitResponse(command: InitialCompanyDocumentSaveCommand): CompanyDocumentUploadRecord {
        val existing =
            try {
                findByIdempotency(command.uploaderAccountId, command.idempotencyKey)
            } catch (_: DataAccessException) {
                null
            } ?: persistenceError("회사 문서 저장 commit 결과를 복구할 수 없습니다.")
        if (existing.versionNumber != 1 || existing.replacesVersionId != null || existing.upload != command.upload) {
            throw MateException(CompanyDocumentErrorCode.IDEMPOTENCY_CONFLICT)
        }
        val currentVersionId =
            try {
                dsl
                    .select(COMPANY_DOCUMENTS.CURRENT_VERSION_ID)
                    .from(COMPANY_DOCUMENTS)
                    .where(COMPANY_DOCUMENTS.ID.eq(existing.documentId))
                    .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                    .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                    .fetchOne(COMPANY_DOCUMENTS.CURRENT_VERSION_ID)
            } catch (_: DataAccessException) {
                null
            }
        if (currentVersionId != existing.versionId) {
            persistenceError("회사 문서 저장 commit 결과의 current version이 일치하지 않습니다.")
        }
        return existing
    }

    /** 완료 HEAD 전에 필요한 기대 metadata만 application 경계 model로 변환한다. */
    private fun CompanyDocumentVersionsRecord.toCompletionCandidate(): CompanyDocumentCompletionCandidate =
        CompanyDocumentCompletionCandidate(
            documentId = required(documentId, "회사 문서 ID가 없습니다."),
            versionId = required(id, "회사 문서 version ID가 없습니다."),
            versionNumber = required(versionNumber, "회사 문서 version 번호가 없습니다."),
            status = parseStatus(status),
            upload =
                CompanyDocumentUpload.of(
                    documentType = "BUSINESS_REGISTRATION",
                    originalFilename = required(originalFilename, "회사 문서 파일명이 없습니다."),
                    contentType = required(declaredContentType, "회사 문서 MIME이 없습니다."),
                    sizeBytes = required(declaredSizeBytes, "회사 문서 크기가 없습니다."),
                    sha256 = required(sha256, "회사 문서 checksum이 없습니다."),
                ),
            storageLocation =
                CompanyDocumentStorageLocation(
                    required(storageBucket, "회사 문서 bucket이 없습니다."),
                    required(storageKey, "회사 문서 key가 없습니다."),
                ),
            uploadSessionExpiresAt = required(uploadSessionExpiresAt, "회사 문서 session 만료 시각이 없습니다."),
        )

    /** 미귀속 current owner/candidate uploader 또는 귀속 회사 ACTIVE ADMIN/candidate uploader만 완료한다. */
    private fun authorizedProcessableVersion(query: CompanyDocumentCompletionQuery) =
        COMPANY_DOCUMENT_VERSIONS.ID
            .eq(query.versionId)
            .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(query.documentId))
            .and(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(COMPANY_DOCUMENTS)
                        .where(COMPANY_DOCUMENTS.ID.eq(query.documentId))
                        .and(COMPANY_DOCUMENTS.STATUS.eq("ACTIVE"))
                        .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                        .and(
                            COMPANY_DOCUMENTS.COMPANY_ID
                                .isNull
                                .and(
                                    COMPANY_DOCUMENTS.CURRENT_VERSION_ID
                                        .eq(query.versionId)
                                        .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(query.accountId))
                                        .or(
                                            COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID
                                                .eq(query.versionId)
                                                .and(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID.eq(query.accountId)),
                                        ),
                                ).or(
                                    COMPANY_DOCUMENTS.COMPANY_ID.isNotNull
                                        .and(COMPANY_DOCUMENTS.REPLACEMENT_CANDIDATE_VERSION_ID.eq(query.versionId))
                                        .and(
                                            DSL.exists(
                                                DSL
                                                    .selectOne()
                                                    .from(COMPANY_MEMBERSHIPS)
                                                    .where(
                                                        COMPANY_MEMBERSHIPS.COMPANY_ID.eq(COMPANY_DOCUMENTS.COMPANY_ID),
                                                    ).and(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(query.accountId))
                                                    .and(COMPANY_MEMBERSHIPS.STATUS.eq(ACTIVE_MEMBERSHIP_STATUS))
                                                    .and(
                                                        COMPANY_MEMBERSHIPS.ROLE
                                                            .eq(ADMIN_ROLE)
                                                            .or(
                                                                COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID
                                                                    .eq(query.accountId),
                                                            ),
                                                    ),
                                            ),
                                        ),
                                ),
                        ),
                ),
            )

    /** transaction 안에서 완료 경쟁의 최종 상태를 다시 읽어 호출자를 한 결과로 수렴시킨다. */
    private fun DSLContext.findCompletionRecord(query: CompanyDocumentCompletionQuery): CompanyDocumentCompletionRecord? =
        select(
            COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID,
            COMPANY_DOCUMENT_VERSIONS.ID,
            COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER,
            COMPANY_DOCUMENT_VERSIONS.STATUS,
        ).from(COMPANY_DOCUMENT_VERSIONS)
            .where(authorizedProcessableVersion(query))
            .fetchOne { record ->
                CompanyDocumentCompletionRecord(
                    documentId = required(record[COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID], "회사 문서 ID가 없습니다."),
                    versionId = required(record[COMPANY_DOCUMENT_VERSIONS.ID], "회사 문서 version ID가 없습니다."),
                    versionNumber = required(record[COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER], "회사 문서 version 번호가 없습니다."),
                    status = parseStatus(record[COMPANY_DOCUMENT_VERSIONS.STATUS]),
                )
            }

    /** DB 제약을 통과한 version 행을 민감정보 비노출 read model로 변환한다. */
    private fun CompanyDocumentVersionsRecord.toRecord(): CompanyDocumentUploadRecord =
        CompanyDocumentUploadRecord(
            documentId = required(documentId, "회사 문서 ID가 없습니다."),
            versionId = required(id, "회사 문서 version ID가 없습니다."),
            versionNumber = required(versionNumber, "회사 문서 version 번호가 없습니다."),
            uploaderAccountId = required(uploaderAccountId, "회사 문서 업로더 ID가 없습니다."),
            idempotencyKey = required(idempotencyKey, "회사 문서 멱등 키가 없습니다."),
            status =
                parseStatus(status),
            upload =
                CompanyDocumentUpload.of(
                    documentType = "BUSINESS_REGISTRATION",
                    originalFilename = required(originalFilename, "회사 문서 파일명이 없습니다."),
                    contentType = required(declaredContentType, "회사 문서 MIME이 없습니다."),
                    sizeBytes = required(declaredSizeBytes, "회사 문서 크기가 없습니다."),
                    sha256 = required(sha256, "회사 문서 checksum이 없습니다."),
                ),
            storageLocation =
                CompanyDocumentStorageLocation(
                    required(storageBucket, "회사 문서 bucket이 없습니다."),
                    required(storageKey, "회사 문서 key가 없습니다."),
                ),
            uploadUrlIssuedAt = required(uploadUrlIssuedAt, "회사 문서 URL 발급 시각이 없습니다."),
            uploadUrlExpiresAt = required(uploadUrlExpiresAt, "회사 문서 URL 만료 시각이 없습니다."),
            uploadSessionExpiresAt = required(uploadSessionExpiresAt, "회사 문서 session 만료 시각이 없습니다."),
            replacesVersionId = replacesVersionId,
        )

    /** DB 상태 문자열을 현재 도메인 enum으로 안전하게 변환한다. */
    private fun parseStatus(status: String?): CompanyDocumentVersionStatus =
        runCatching { CompanyDocumentVersionStatus.valueOf(required(status, "회사 문서 상태가 없습니다.")) }
            .getOrElse { persistenceError("회사 문서 상태가 올바르지 않습니다.") }

    /** PostgreSQL 예외 chain에서 위반된 제약 이름만 읽는다. */
    private fun DataIntegrityViolationException.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) return current.serverErrorMessage?.constraint
            current = current.cause
        }
        return null
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** DB 결과 손상은 민감한 저장값 없이 공통 내부 오류로 바꾼다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private class ReplacementCandidateCasConflictException : RuntimeException()

    private companion object {
        const val ACTIVE_SERIES_CONSTRAINT = "uq_company_documents_active_owner_type"
        const val IDEMPOTENCY_CONSTRAINT = "uq_company_document_versions_uploader_idempotency"
        const val ACTIVE_DOCUMENT_STATUS = "ACTIVE"
        const val ACTIVE_MEMBERSHIP_STATUS = "ACTIVE"
        const val ADMIN_ROLE = "ADMIN"
    }
}
