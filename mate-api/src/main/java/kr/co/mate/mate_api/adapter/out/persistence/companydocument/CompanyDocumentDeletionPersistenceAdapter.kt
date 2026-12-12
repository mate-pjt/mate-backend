package kr.co.mate.mate_api.adapter.out.persistence.companydocument

import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPermissionSql
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.sql.SQLException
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
                val hint =
                    tx
                        .select(COMPANY_DOCUMENTS.COMPANY_ID, COMPANIES.BUSINESS_NUMBER)
                        .from(COMPANY_DOCUMENTS)
                        .leftJoin(COMPANIES)
                        .on(COMPANIES.ID.eq(COMPANY_DOCUMENTS.COMPANY_ID))
                        .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                        .and(deletionAuthorization(command.accountId))
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentDeletionOutcome.NotFound
                val companyId = hint[COMPANY_DOCUMENTS.COMPANY_ID]
                if (companyId != null) {
                    val number = required(hint[COMPANIES.BUSINESS_NUMBER], "귀속 회사의 사업자번호가 없습니다.")
                    tx.lockCompany(companyId, number)
                }
                val document =
                    tx
                        .select(
                            COMPANY_DOCUMENTS.COMPANY_ID,
                            COMPANY_DOCUMENTS.STATUS,
                            COMPANY_DOCUMENTS.DELETED_AT,
                            COMPANY_DOCUMENTS.PURGE_AFTER,
                        ).from(COMPANY_DOCUMENTS)
                        .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                        .and(deletionAuthorization(command.accountId))
                        .forUpdate()
                        .fetchOne()
                        ?: return@transactionResult CompanyDocumentDeletionOutcome.NotFound

                if (document[COMPANY_DOCUMENTS.COMPANY_ID] != companyId) conflict()
                when (document[COMPANY_DOCUMENTS.STATUS]) {
                    DELETED_STATUS ->
                        CompanyDocumentDeletionOutcome.Deleted(
                            required(document[COMPANY_DOCUMENTS.DELETED_AT], "회사 문서 삭제 시각이 없습니다."),
                            required(document[COMPANY_DOCUMENTS.PURGE_AFTER], "회사 문서 삭제 예정 시각이 없습니다."),
                        )
                    ACTIVE_STATUS -> {
                        val revoked = companyId != null && tx.revokeIfEvidence(companyId, command.documentId)
                        tx.softDelete(command.documentId, revoked)
                    }
                    else -> CompanyDocumentDeletionOutcome.NotFound
                }
            }
        } catch (error: DataAccessException) {
            if ((error.mostSpecificCause as? SQLException)?.sqlState == "23505") conflict()
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }

    /** 회사 인증과 같은 잠금 순서를 지킨다. 문서 잠금 후에는 귀속 회사와 현재 권한을 다시 확인한다. */
    private fun DSLContext.lockCompany(
        companyId: Long,
        businessNumber: String,
    ) {
        select(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
            .from(BUSINESS_IDENTITIES)
            .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber))
            .forUpdate()
            .fetchOne()
        select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.BUSINESS_NUMBER.eq(businessNumber))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?: conflict()
    }

    /** 삭제는 모든 판본에 적용된다. 표시 중인 판본이 바뀌어도 현재 인증 근거가 이 서류에 속하면 해제한다. */
    private fun DSLContext.revokeIfEvidence(
        companyId: Long,
        documentId: UUID,
    ): Boolean {
        val evidence =
            select(COMPANIES.BUSINESS_NUMBER, COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID)
                .from(COMPANIES)
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID))
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(documentId))
                .fetchOne() ?: return false
        val number = required(evidence[COMPANIES.BUSINESS_NUMBER], "인증 회사의 사업자번호가 없습니다.")
        val version = required(evidence[COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID], "회사 인증 판본이 없습니다.")
        checkRevocationAllowed(companyId, number)

        // 기존 회사와 입력값을 보존한다. 다음 인증도 같은 회사를 찾도록 번호 연결을 미인증 참조로 전환한다.
        val identity = BUSINESS_IDENTITIES
        val unlinked =
            update(identity)
                .set(identity.STATUS, BusinessIdentityStatus.UNVERIFIED.name)
                .set(identity.UNVERIFIED_COMPANY_ID, companyId)
                .setNull(identity.VERIFIED_COMPANY_ID)
                .setNull(identity.VERIFIED_DOCUMENT_VERSION_ID)
                .setNull(identity.VERIFIED_AT)
                .setNull(identity.VERIFICATION_EVIDENCE_PURGED_AT)
                .set(identity.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(identity.BUSINESS_NUMBER.eq(number))
                .and(identity.STATUS.eq(BusinessIdentityStatus.VERIFIED.name))
                .and(identity.VERIFIED_COMPANY_ID.eq(companyId))
                .and(identity.VERIFIED_DOCUMENT_VERSION_ID.eq(version))
                .and(identity.UNVERIFIED_COMPANY_ID.isNull)
                .execute()
        if (unlinked != 1) conflict()
        val revoked =
            update(COMPANIES)
                .set(COMPANIES.VERIFICATION_STATUS, CompanyVerificationStatus.UNVERIFIED.name)
                .setNull(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID)
                .setNull(COMPANIES.VERIFIED_AT)
                .setNull(COMPANIES.VERIFICATION_EVIDENCE_PURGED_AT)
                .set(COMPANIES.UPDATED_AT, DSL.currentOffsetDateTime())
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.VERIFICATION_STATUS.eq(CompanyVerificationStatus.VERIFIED.name))
                .and(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID.eq(version))
                .execute()
        if (revoked != 1) conflict()
        return true
    }

    /** 통합 대상 회사의 인증을 보존하고 같은 번호의 미인증 회사를 두 개 만들지 않는다. */
    private fun DSLContext.checkRevocationAllowed(
        companyId: Long,
        businessNumber: String,
    ) {
        val cases = COMPANY_MERGE_CASES
        val mergePending =
            fetchExists(
                cases,
                cases.VERIFIED_COMPANY_ID
                    .eq(companyId)
                    .or(cases.SOURCE_COMPANY_ID.eq(companyId))
                    .and(
                        cases.STATUS.`in`(
                            CompanyMergeCaseStatus.REVIEW_PENDING.name,
                            CompanyMergeCaseStatus.REJECTED.name,
                            CompanyMergeCaseStatus.APPEAL_SUBMITTED.name,
                            CompanyMergeCaseStatus.CLEANUP_PENDING.name,
                        ),
                    ),
            )
        if (mergePending) throw MateException(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
        val duplicate =
            fetchExists(
                COMPANIES,
                COMPANIES.BUSINESS_NUMBER
                    .eq(businessNumber)
                    .and(COMPANIES.DELETED_AT.isNull)
                    .and(COMPANIES.VERIFICATION_STATUS.eq(CompanyVerificationStatus.UNVERIFIED.name)),
            )
        if (duplicate) conflict()
    }

    private fun conflict(): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)

    /** 미귀속 owner 또는 귀속 회사의 문서관리 leaf를 document lock과 함께 검증한다. */
    private fun deletionAuthorization(accountId: Long) =
        COMPANY_DOCUMENTS.COMPANY_ID
            .isNull
            .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(accountId))
            .or(
                COMPANY_DOCUMENTS.COMPANY_ID.isNotNull.and(
                    CompanyMembershipPermissionSql.exists(
                        COMPANY_DOCUMENTS.COMPANY_ID,
                        accountId,
                        CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
                    ),
                ),
            )

    /** 한 SQL statement의 DB 현재시각으로 lifecycle 제약과 같은 30일 보존 시각을 저장한다. */
    private fun DSLContext.softDelete(
        documentId: UUID,
        verificationRevoked: Boolean,
    ): CompanyDocumentDeletionOutcome {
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
            verificationRevoked,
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
    }
}
