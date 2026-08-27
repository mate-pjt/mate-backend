package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupStartPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.StartCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCleanupEligibilityPolicy
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 보호 기한이 끝난 회사를 먼저 잠그고 사용 중지와 정리 예약을 한 번에 저장한다. */
@Repository
class CompanyMergeExpiryPersistenceAdapter(
    private val dsl: DSLContext,
    private val cleanupStarter: CompanyMergeCleanupStartPort,
) : CompanyMergeExpiryPersistencePort {
    private val policy = CompanyMergeCleanupEligibilityPolicy()

    @Transactional
    override fun expireNext(now: OffsetDateTime): Boolean {
        // 기존 mutation 경로와 같은 company -> case 순서로 잠근 뒤 공용 cleanup-start 경계에 전이를 위임한다.
        val candidate = findCandidate(now) ?: return false
        val sourceCompanyId = requireNotNull(candidate.sourceCompanyId)
        if (!lockActiveSourceCompany(sourceCompanyId)) return false
        val case = lockCase(requireNotNull(candidate.id)) ?: return false
        if (case.sourceCompanyId != sourceCompanyId || !isDue(case, now)) return false
        return cleanupStarter.start(
            StartCompanyMergeCleanupCommand(
                requireNotNull(case.id),
                sourceCompanyId,
                requireNotNull(case.revision),
                requireNotNull(case.initiatedByAccountId),
                now,
            ),
        )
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

    private fun lockCase(caseId: Long): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()

    private fun lockActiveSourceCompany(sourceCompanyId: Long): Boolean =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(sourceCompanyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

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
}
