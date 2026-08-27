package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeCleanupReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CLEANUP_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 같은 case와 source 회사에 귀속된 cleanup job의 운영 상태만 읽는다. */
@Component
internal class CompanyRegistrationDisputeCleanupStatusReader(
    private val dsl: DSLContext,
) {
    fun find(
        caseId: Long,
        sourceCompanyId: Long,
    ): CompanyRegistrationDisputeCleanupReadModel? =
        dsl
            .select(
                COMPANY_MERGE_CLEANUP_JOBS.STATE,
                COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT,
                COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT,
                COMPANY_MERGE_CLEANUP_JOBS.LAST_STARTED_AT,
                COMPANY_MERGE_CLEANUP_JOBS.COMPLETED_AT,
            ).from(COMPANY_MERGE_CLEANUP_JOBS)
            .where(COMPANY_MERGE_CLEANUP_JOBS.CASE_ID.eq(caseId))
            .and(COMPANY_MERGE_CLEANUP_JOBS.SOURCE_COMPANY_ID.eq(sourceCompanyId))
            .fetchOne { row ->
                CompanyRegistrationDisputeCleanupReadModel(
                    requireNotNull(row[COMPANY_MERGE_CLEANUP_JOBS.STATE]),
                    requireNotNull(row[COMPANY_MERGE_CLEANUP_JOBS.ATTEMPT_COUNT]),
                    row[COMPANY_MERGE_CLEANUP_JOBS.NEXT_ATTEMPT_AT],
                    row[COMPANY_MERGE_CLEANUP_JOBS.LAST_STARTED_AT],
                    row[COMPANY_MERGE_CLEANUP_JOBS.COMPLETED_AT],
                )
            }
}
