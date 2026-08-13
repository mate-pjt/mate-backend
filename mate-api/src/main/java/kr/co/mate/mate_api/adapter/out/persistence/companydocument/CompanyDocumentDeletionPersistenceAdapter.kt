package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 논리 문서 row를 잠가 권한 확인, 최초 삭제, 권한 있는 멱등 재요청을 직렬화한다. */
@Repository
class CompanyDocumentDeletionPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyDocumentDeletionPersistencePort {
    override fun delete(command: DeleteCompanyDocumentPersistenceCommand): CompanyDocumentDeletionOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val document =
                    tx
                        .select(
                            COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID,
                            COMPANY_DOCUMENTS.COMPANY_ID,
                            COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
                            COMPANY_DOCUMENTS.STATUS,
                            COMPANY_DOCUMENTS.DELETED_AT,
                            COMPANY_DOCUMENTS.PURGE_AFTER,
                        ).from(COMPANY_DOCUMENTS)
                        .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentDeletionOutcome.NotFound

                val status = document[COMPANY_DOCUMENTS.STATUS]
                if (status !in setOf(ACTIVE_STATUS, DELETED_STATUS)) {
                    return@transactionResult CompanyDocumentDeletionOutcome.NotFound
                }
                val currentVersionId =
                    required(document[COMPANY_DOCUMENTS.CURRENT_VERSION_ID], "회사 문서 current version이 없습니다.")
                if (
                    !tx.canDelete(
                        command.accountId,
                        document[COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID],
                        document[COMPANY_DOCUMENTS.COMPANY_ID],
                        command.documentId,
                        currentVersionId,
                    )
                ) {
                    return@transactionResult CompanyDocumentDeletionOutcome.NotFound
                }

                when (status) {
                    DELETED_STATUS ->
                        CompanyDocumentDeletionOutcome.Deleted(
                            required(document[COMPANY_DOCUMENTS.DELETED_AT], "회사 문서 삭제 시각이 없습니다."),
                            required(document[COMPANY_DOCUMENTS.PURGE_AFTER], "회사 문서 삭제 예정 시각이 없습니다."),
                        )
                    ACTIVE_STATUS -> tx.softDelete(command.documentId)
                    else -> CompanyDocumentDeletionOutcome.NotFound
                }
            }
        } catch (_: DataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

    /** 미귀속 owner 또는 귀속 회사의 ACTIVE ADMIN·current uploader만 삭제할 수 있다. */
    private fun DSLContext.canDelete(
        accountId: Long,
        ownerAccountId: Long?,
        companyId: Long?,
        documentId: UUID,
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
                                .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(documentId))
                                .and(COMPANY_DOCUMENT_VERSIONS.UPLOADER_ACCOUNT_ID.eq(accountId)),
                        ),
                    ),
                ),
        )
    }

    /** 한 SQL statement의 DB 현재시각으로 lifecycle 제약과 같은 30일 보존 시각을 저장한다. */
    private fun DSLContext.softDelete(documentId: UUID): CompanyDocumentDeletionOutcome {
        val deletedAt = DSL.currentOffsetDateTime()
        val purgeAt =
            DSL.field(
                "{0} + INTERVAL '30 days'",
                OffsetDateTime::class.java,
                deletedAt,
            )
        val updated =
            update(COMPANY_DOCUMENTS)
                .set(COMPANY_DOCUMENTS.STATUS, DELETED_STATUS)
                .set(COMPANY_DOCUMENTS.DELETED_AT, deletedAt)
                .set(COMPANY_DOCUMENTS.PURGE_AFTER, purgeAt)
                .set(COMPANY_DOCUMENTS.PURGE_STATE, PURGE_PENDING_STATE)
                .set(COMPANY_DOCUMENTS.PURGE_ATTEMPT_COUNT, 0)
                .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, purgeAt)
                .set(COMPANY_DOCUMENTS.UPDATED_AT, deletedAt)
                .where(COMPANY_DOCUMENTS.ID.eq(documentId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                .returning(COMPANY_DOCUMENTS.DELETED_AT, COMPANY_DOCUMENTS.PURGE_AFTER)
                .fetchOne()
                ?: persistenceError("회사 문서 삭제 상태를 갱신할 수 없습니다.")
        return CompanyDocumentDeletionOutcome.Deleted(
            required(updated[COMPANY_DOCUMENTS.DELETED_AT], "회사 문서 삭제 시각이 없습니다."),
            required(updated[COMPANY_DOCUMENTS.PURGE_AFTER], "회사 문서 삭제 예정 시각이 없습니다."),
        )
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val ACTIVE_STATUS = "ACTIVE"
        const val DELETED_STATUS = "DELETED"
        const val PURGE_PENDING_STATE = "PENDING"
        const val ACTIVE_MEMBERSHIP_STATUS = "ACTIVE"
        const val ADMIN_ROLE = "ADMIN"
    }
}
