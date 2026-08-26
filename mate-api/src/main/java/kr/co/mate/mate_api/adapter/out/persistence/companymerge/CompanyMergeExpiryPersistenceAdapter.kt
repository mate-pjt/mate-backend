package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCleanupEligibilityPolicy
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CLEANUP_JOBS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 보호 기한이 끝난 회사를 먼저 잠그고 사용 중지와 정리 예약을 한 번에 저장한다. */
@Repository
class CompanyMergeExpiryPersistenceAdapter(
    private val dsl: DSLContext,
    private val invitations: CompanyMembershipInvitationPort,
    private val notificationWriter: CompanyMergeNotificationWriter,
) : CompanyMergeExpiryPersistencePort {
    private val policy = CompanyMergeCleanupEligibilityPolicy()

    @Transactional
    override fun expireNext(now: OffsetDateTime): Boolean {
        // 마감 시각이 지난 후보 하나를 고른 뒤 원본 회사와 case를 잠가 실제로 아직 만료 대상인지 다시 판단한다.
        val candidate = findCandidate(now) ?: return false
        val sourceCompanyId = requireNotNull(candidate.sourceCompanyId)
        if (!lockActiveSourceCompany(sourceCompanyId)) return false
        val case = lockCase(requireNotNull(candidate.id)) ?: return false
        if (case.sourceCompanyId != sourceCompanyId || !isDue(case, now)) return false

        // 초대와 소속을 먼저 닫아 신규 활동을 막고, 그 다음 사업자번호가 이 회사를 가리키지 않게 한다.
        invitations.cancelPendingByCompany(sourceCompanyId, now)
        notificationWriter.notifyActiveCompanyMembers(
            sourceCompanyId,
            requireNotNull(case.id),
            AccountNotificationType.COMPANY_MERGE_CLEANUP_STARTED,
            now,
        )
        endMemberships(case, now)
        clearSourceIdentity(sourceCompanyId, now)
        // 문서는 기존 purge 절차에 넘기고 회사 개인정보는 즉시 지운 뒤 재시도 가능한 정리 작업을 만든다.
        scheduleDocumentPurge(requireNotNull(case.id), sourceCompanyId, now)
        tombstoneSourceCompany(sourceCompanyId, now)
        moveCaseToCleanup(case, now)
        createCleanupJob(case, now)
        return true
    }

    private fun findCandidate(now: OffsetDateTime): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.TYPE.eq(CompanyMergeCaseType.CROSS_COMPANY.name))
            .and(
                COMPANY_MERGE_CASES.STATUS
                    .eq(CompanyMergeCaseStatus.REVIEW_PENDING.name)
                    .and(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT.isNull)
                    .and(COMPANY_MERGE_CASES.DECISION_DUE_AT.le(now))
                    .or(
                        COMPANY_MERGE_CASES.STATUS
                            .eq(CompanyMergeCaseStatus.REJECTED.name)
                            .and(COMPANY_MERGE_CASES.APPEAL_DUE_AT.le(now)),
                    ),
            ).andExists(
                dsl
                    .selectOne()
                    .from(COMPANIES)
                    .where(COMPANIES.ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID))
                    .and(COMPANIES.DELETED_AT.isNull),
            ).orderBy(
                org.jooq.impl.DSL
                    .coalesce(COMPANY_MERGE_CASES.APPEAL_DUE_AT, COMPANY_MERGE_CASES.DECISION_DUE_AT),
                COMPANY_MERGE_CASES.ID,
            ).limit(1)
            .fetchOne()

    private fun lockActiveSourceCompany(sourceCompanyId: Long): Boolean =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(sourceCompanyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    private fun lockCase(caseId: Long): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()

    private fun isDue(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ): Boolean =
        policy.isDue(
            enumValueOf(requireNotNull(case.type)),
            enumValueOf(requireNotNull(case.status)),
            case.reviewRequestedAt != null,
            case.decisionDueAt,
            case.appealDueAt,
            now,
        )

    private fun endMemberships(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ) {
        dsl
            .update(COMPANY_MEMBERSHIPS)
            .set(COMPANY_MEMBERSHIPS.STATUS, CompanyMembershipStatus.REMOVED.name)
            .set(COMPANY_MEMBERSHIPS.ENDED_AT, now)
            .set(COMPANY_MEMBERSHIPS.ENDED_BY_ACCOUNT_ID, requireNotNull(case.initiatedByAccountId))
            .set(COMPANY_MEMBERSHIPS.UPDATED_AT, now)
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(requireNotNull(case.sourceCompanyId)))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .execute()
    }

    private fun clearSourceIdentity(
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .update(BUSINESS_IDENTITIES)
            .set(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID, null as Long?)
            .set(BUSINESS_IDENTITIES.UPDATED_AT, now)
            .where(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(sourceCompanyId))
            .execute()
    }

    /** 활성 문서는 즉시 삭제 대기로 바꾸고 이미 삭제된 문서는 기존 lease와 재시도 횟수를 보존한다. */
    private fun scheduleDocumentPurge(
        caseId: Long,
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .select(COMPANY_DOCUMENTS.ID)
            .from(COMPANY_DOCUMENTS)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .orderBy(COMPANY_DOCUMENTS.ID)
            .forUpdate()
            .fetch()
        check(
            !dsl.fetchExists(
                COMPANY_DOCUMENTS,
                COMPANY_DOCUMENTS.COMPANY_ID
                    .eq(sourceCompanyId)
                    .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNotNull)
                    .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.ne(caseId)),
            ),
        ) { "회사 문서가 다른 정리 작업에 연결되어 있습니다." }

        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.STATUS, "DELETED")
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.DELETED_AT, now)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, now)
            .set(COMPANY_DOCUMENTS.PURGE_STATE, "PENDING")
            .set(COMPANY_DOCUMENTS.PURGE_ATTEMPT_COUNT, 0)
            .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, now)
            .set(COMPANY_DOCUMENTS.UPDATED_AT, now)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("ACTIVE"))
            .execute()

        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, COMPANY_DOCUMENTS.DELETED_AT)
            .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, COMPANY_DOCUMENTS.DELETED_AT)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("DELETED"))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq("PENDING"))
            .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNull)
            .execute()

        val retryAfterLastFailure =
            DSL.field(
                "{0} + INTERVAL '1 microsecond'",
                OffsetDateTime::class.java,
                COMPANY_DOCUMENTS.PURGE_LAST_FAILED_AT,
            )
        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, COMPANY_DOCUMENTS.DELETED_AT)
            .set(COMPANY_DOCUMENTS.PURGE_NEXT_ATTEMPT_AT, DSL.greatest(DSL.inline(now), retryAfterLastFailure))
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("DELETED"))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq("RETRY_WAIT"))
            .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNull)
            .execute()

        dsl
            .update(COMPANY_DOCUMENTS)
            .set(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID, caseId)
            .set(COMPANY_DOCUMENTS.PURGE_AFTER, COMPANY_DOCUMENTS.DELETED_AT)
            .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(sourceCompanyId))
            .and(COMPANY_DOCUMENTS.STATUS.eq("DELETED"))
            .and(COMPANY_DOCUMENTS.PURGE_STATE.eq("PROCESSING"))
            .and(COMPANY_DOCUMENTS.COMPANY_MERGE_CLEANUP_CASE_ID.isNull)
            .execute()
    }

    private fun tombstoneSourceCompany(
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .update(COMPANIES)
            .set(COMPANIES.REPRESENTATIVE_NAME, null as String?)
            .set(COMPANIES.LOGO_URL, null as String?)
            .set(COMPANIES.ZIP_CODE, null as String?)
            .set(COMPANIES.BASE_ADDRESS, null as String?)
            .set(COMPANIES.DETAIL_ADDRESS, null as String?)
            .set(COMPANIES.EMPLOYEE_SCALE, null as String?)
            .set(COMPANIES.ESTABLISHED_YEAR, null as Int?)
            .set(COMPANIES.WEBSITE, null as String?)
            .set(COMPANIES.PHONE, null as String?)
            .set(COMPANIES.REGION_ID, null as Long?)
            .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, null as String?)
            .set(COMPANIES.DELETED_AT, now)
            .set(COMPANIES.UPDATED_AT, now)
            .where(COMPANIES.ID.eq(sourceCompanyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .execute()
    }

    private fun moveCaseToCleanup(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.CLEANUP_PENDING.name)
                .set(COMPANY_MERGE_CASES.CLEANUP_STARTED_AT, now)
                .set(COMPANY_MERGE_CASES.REVISION, requireNotNull(case.revision) + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(requireNotNull(case.id)))
                .and(COMPANY_MERGE_CASES.REVISION.eq(requireNotNull(case.revision)))
                .execute()
        check(updated == 1) { "회사 합치기 정리 상태를 저장할 수 없습니다." }
    }

    private fun createCleanupJob(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(COMPANY_MERGE_CLEANUP_JOBS)
            .set(COMPANY_MERGE_CLEANUP_JOBS.CASE_ID, requireNotNull(case.id))
            .set(COMPANY_MERGE_CLEANUP_JOBS.SOURCE_COMPANY_ID, requireNotNull(case.sourceCompanyId))
            .set(COMPANY_MERGE_CLEANUP_JOBS.STATE, "PENDING")
            .set(COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT, 0)
            .set(COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT, now)
            .set(COMPANY_MERGE_CLEANUP_JOBS.CREATED_AT, now)
            .set(COMPANY_MERGE_CLEANUP_JOBS.UPDATED_AT, now)
            .execute()
    }
}
