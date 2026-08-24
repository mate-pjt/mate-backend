package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPermissionSql
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentAccessSnapshot
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentReadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentVersionReadSnapshot
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 한 statement의 authorization snapshot으로 history와 exact managed object 접근을 판정한다. */
@Repository
class CompanyDocumentReadPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentReadPersistencePort {
    override fun findAuthorizedVersions(
        accountId: Long,
        documentId: UUID,
    ): List<CompanyDocumentVersionReadSnapshot>? =
        try {
            val rows = dsl.fetch(VERSIONS_SQL, accountId, accountId, documentId)
            if (rows.isEmpty()) null else rows.map(::toVersion)
        } catch (_: DataAccessException) {
            persistenceError()
        }

    override fun findAuthorizedAccessVersion(
        accountId: Long,
        documentId: UUID,
        versionId: UUID,
    ): CompanyDocumentAccessSnapshot? =
        try {
            dsl
                .fetchOne(
                    ACCESS_SQL,
                    documentId,
                    versionId,
                    accountId,
                    accountId,
                    CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
                )?.let { row ->
                    val storageVersion = CompanyDocumentStorageVersionId.from(row.string("storage_version_id")) ?: persistenceError()
                    CompanyDocumentAccessSnapshot(
                        status(row.string("status")),
                        row.string("original_filename"),
                        parseConfirmedContentType(row.string("content_type")),
                        CompanyDocumentStorageLocation(row.string("storage_bucket"), row.string("storage_key")),
                        storageVersion,
                    )
                }
        } catch (_: DataAccessException) {
            persistenceError()
        }

    private fun toVersion(row: Record) =
        CompanyDocumentVersionReadSnapshot(
            row.uuid("version_id"),
            row.string("original_filename"),
            row.string("content_type"),
            row.long("size_bytes"),
            row.get("page_count", Int::class.java),
            row.int("version_number"),
            row.long("uploader_account_id"),
            row.get("uploader_display_name_snapshot", String::class.java),
            row.offsetDateTime("uploaded_at"),
            row.offsetDateTime("modified_at"),
            row.get("valid_from", LocalDate::class.java),
            row.get("valid_until", LocalDate::class.java),
            status(row.string("status")),
            row.get("failure_code", String::class.java),
            row.get("is_current", Boolean::class.java) == true,
        )

    private fun Record.string(name: String) = get(name, String::class.java) ?: persistenceError()

    private fun Record.uuid(name: String) = get(name, UUID::class.java) ?: persistenceError()

    private fun Record.long(name: String) = get(name, Long::class.java) ?: persistenceError()

    private fun Record.int(name: String) = get(name, Int::class.java) ?: persistenceError()

    private fun Record.offsetDateTime(name: String) = get(name, OffsetDateTime::class.java) ?: persistenceError()

    private fun status(value: String) = runCatching { CompanyDocumentVersionStatus.valueOf(value) }.getOrElse { persistenceError() }

    private fun parseConfirmedContentType(value: String): String = value.takeIf(ALLOWED_CONTENT_TYPES::contains) ?: persistenceError()

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)

    private companion object {
        // Bind order is part of the authorization contract and is asserted by persistence tests.
        val AUTHORIZATION =
            """
            d.status = 'ACTIVE' AND d.deleted_at IS NULL AND (
              (d.company_id IS NULL AND d.owner_account_id = ?)
              OR (d.company_id IS NOT NULL AND EXISTS (
                SELECT 1 FROM company_memberships m
                WHERE m.company_id = d.company_id AND m.account_id = ? AND m.status = 'ACTIVE'
              ))
            )
            """.trimIndent()
        val VERSIONS_SQL =
            """
            SELECT v.id AS version_id, v.original_filename,
                   COALESCE(v.confirmed_content_type, v.declared_content_type) AS content_type,
                   COALESCE(v.confirmed_size_bytes, v.declared_size_bytes) AS size_bytes,
                   o.page_count, v.version_number, v.uploader_account_id,
                   v.uploader_display_name_snapshot,
                   COALESCE(v.upload_confirmed_at, v.created_at) AS uploaded_at,
                   COALESCE(v.activated_at, v.upload_confirmed_at, v.created_at) AS modified_at,
                   v.valid_from, v.valid_until, v.status, v.failure_code,
                   (d.current_version_id = v.id) AS is_current
            FROM company_documents d
            JOIN company_document_versions v ON v.document_id = d.id
            LEFT JOIN business_registration_ocr_results o ON o.version_id = v.id
            WHERE $AUTHORIZATION AND d.id = ?
            ORDER BY v.version_number DESC
            """.trimIndent()
        val ACCESS_SQL =
            """
            SELECT v.original_filename, v.confirmed_content_type AS content_type,
                   v.status, v.storage_bucket, v.storage_key, v.storage_version_id
            FROM company_documents d JOIN company_document_versions v ON v.document_id = d.id
            WHERE d.status = 'ACTIVE' AND d.deleted_at IS NULL AND d.id = ? AND v.id = ?
              AND v.storage_key LIKE 'managed/company-documents/%' AND v.storage_version_id IS NOT NULL
              AND v.confirmed_content_type IN ('application/pdf', 'image/jpeg', 'image/png')
              AND ((d.company_id IS NULL AND d.owner_account_id = ?)
                OR (d.company_id IS NOT NULL AND ${CompanyMembershipPermissionSql.RAW_DOCUMENT_EXISTS}))
            """.trimIndent()
        val ALLOWED_CONTENT_TYPES = setOf("application/pdf", "image/jpeg", "image/png")
    }
}
