package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.SubmitCompanyMergeContactPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeContactsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CONTACTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/** source 구성원의 이의제기와 문의를 case 변경과 같은 transaction에 저장한다. */
@Repository
class CompanyMergeContactPersistenceAdapter(
    private val dsl: DSLContext,
    private val notificationWriter: CompanyMergeNotificationWriter,
) : CompanyMergeContactPersistencePort {
    private val policy = CompanyMergeContactPolicy()

    @Transactional
    override fun submit(command: SubmitCompanyMergeContactPersistenceCommand): CompanyMergeContactPersistenceOutcome {
        replay(command)?.let { return it }
        if (!lockActiveCompany(command.sourceCompanyId)) return CompanyMergeContactPersistenceOutcome.NotFound
        val case = lockCase(command.caseId) ?: return CompanyMergeContactPersistenceOutcome.NotFound
        val now = case.writeTime(command.now)
        if (case.sourceCompanyId != command.sourceCompanyId) return CompanyMergeContactPersistenceOutcome.NotFound
        replay(command)?.let { return it }
        val membershipId =
            activeSourceMembership(command.actorAccountId, command.sourceCompanyId, command.type)
                ?: return CompanyMergeContactPersistenceOutcome.Forbidden
        if (command.type == CompanyMergeContactType.APPEAL && case.revision != command.expectedRevision) {
            return CompanyMergeContactPersistenceOutcome.RevisionConflict
        }
        if (!allowed(case, command.copy(now = now))) return CompanyMergeContactPersistenceOutcome.StateConflict

        // 동일 거절의 이의는 잠금과 REJECTED/revision 전이로 한 번만 접수하고 과거 연락은 그대로 보존한다.
        val resultingRevision =
            if (command.type == CompanyMergeContactType.APPEAL) {
                val updated =
                    dsl
                        .update(COMPANY_MERGE_CASES)
                        .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.APPEAL_SUBMITTED.name)
                        .set(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_BY_ACCOUNT_ID, command.actorAccountId)
                        .set(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT, now)
                        .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                        .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                        .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                        .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                        .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REJECTED.name))
                        .execute()
                if (updated != 1) return CompanyMergeContactPersistenceOutcome.RevisionConflict
                command.expectedRevision + 1L
            } else {
                requireNotNull(case.revision)
            }
        dsl
            .insertInto(COMPANY_MERGE_CONTACTS)
            .set(COMPANY_MERGE_CONTACTS.CASE_ID, command.caseId)
            .set(COMPANY_MERGE_CONTACTS.SOURCE_COMPANY_ID, command.sourceCompanyId)
            .set(COMPANY_MERGE_CONTACTS.ACTOR_ACCOUNT_ID, command.actorAccountId)
            .set(COMPANY_MERGE_CONTACTS.ACTOR_MEMBERSHIP_ID, membershipId)
            .set(COMPANY_MERGE_CONTACTS.TYPE, command.type.name)
            .set(COMPANY_MERGE_CONTACTS.IDEMPOTENCY_KEY, command.idempotencyKey)
            .set(COMPANY_MERGE_CONTACTS.REQUEST_HASH, command.requestHash)
            .set(COMPANY_MERGE_CONTACTS.MESSAGE, command.message)
            .set(COMPANY_MERGE_CONTACTS.CREATED_AT, now)
            .execute()
        notificationWriter.notifyReviewers(
            command.caseId,
            requireNotNull(case.verifiedCompanyId),
            if (command.type == CompanyMergeContactType.APPEAL) {
                AccountNotificationType.COMPANY_MERGE_APPEAL_RECEIVED
            } else {
                AccountNotificationType.COMPANY_MERGE_INQUIRY_RECEIVED
            },
            now,
            eventRevision = resultingRevision.takeIf { command.type == CompanyMergeContactType.APPEAL },
        )
        return CompanyMergeContactPersistenceOutcome.Success(command.caseId, resultingRevision)
    }

    private fun replay(command: SubmitCompanyMergeContactPersistenceCommand): CompanyMergeContactPersistenceOutcome? {
        val stored =
            dsl
                .selectFrom(COMPANY_MERGE_CONTACTS)
                .where(COMPANY_MERGE_CONTACTS.ACTOR_ACCOUNT_ID.eq(command.actorAccountId))
                .and(COMPANY_MERGE_CONTACTS.IDEMPOTENCY_KEY.eq(command.idempotencyKey))
                .fetchOne() ?: return null
        if (!stored.sameRequest(command)) return CompanyMergeContactPersistenceOutcome.RequestConflict
        val revision =
            dsl
                .select(COMPANY_MERGE_CASES.REVISION)
                .from(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(stored.caseId))
                .fetchOne(COMPANY_MERGE_CASES.REVISION) ?: return CompanyMergeContactPersistenceOutcome.NotFound
        return CompanyMergeContactPersistenceOutcome.Success(requireNotNull(stored.caseId), revision)
    }

    private fun CompanyMergeContactsRecord.sameRequest(command: SubmitCompanyMergeContactPersistenceCommand): Boolean =
        caseId == command.caseId &&
            sourceCompanyId == command.sourceCompanyId &&
            type == command.type.name &&
            requestHash == command.requestHash

    /** 실제 검토 개시 또는 제안 응답 보호 기한을 사용해 문의·이의제기의 현재 허용 상태를 판단한다. */
    private fun allowed(
        case: CompanyMergeCasesRecord,
        command: SubmitCompanyMergeContactPersistenceCommand,
    ): Boolean =
        when (command.type) {
            CompanyMergeContactType.APPEAL ->
                policy.canSubmitAppeal(
                    enumValueOf(requireNotNull(case.type)),
                    enumValueOf(requireNotNull(case.status)),
                    case.appealDueAt,
                    command.now,
                )
            CompanyMergeContactType.INQUIRY ->
                policy.canSubmitInquiry(
                    enumValueOf(requireNotNull(case.type)),
                    enumValueOf(requireNotNull(case.status)),
                    case.reviewOpening() != null,
                    case.proposalResponseDueAt ?: case.decisionDueAt,
                    case.appealDueAt,
                    command.now,
                )
        }

    private fun activeSourceMembership(
        accountId: Long,
        companyId: Long,
        type: CompanyMergeContactType,
    ): Long? {
        var condition =
            COMPANY_MEMBERSHIPS.ACCOUNT_ID
                .eq(accountId)
                .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
        if (type == CompanyMergeContactType.APPEAL) {
            condition =
                condition.and(
                    DSL.exists(
                        dsl
                            .selectOne()
                            .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                            .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                            .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(CompanyPermission.COMPANY_APPEAL_SUBMIT.name)),
                    ),
                )
        }
        return dsl
            .select(COMPANY_MEMBERSHIPS.ID)
            .from(COMPANY_MEMBERSHIPS)
            .where(condition)
            .fetchOne(COMPANY_MEMBERSHIPS.ID)
    }

    private fun lockActiveCompany(companyId: Long): Boolean =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    private fun lockCase(caseId: Long): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()
}
