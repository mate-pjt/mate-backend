package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.BoundedCompanyRegistrationDisputeContacts
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeContactReadModel
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CONTACTS
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 같은 case와 source 회사의 최신 연락만 제한해 시간 순 대화로 반환한다. */
@Component
internal class CompanyRegistrationDisputeContactHistoryReader(
    private val dsl: DSLContext,
) {
    fun find(
        caseId: Long,
        sourceCompanyId: Long,
        limit: Int,
    ): BoundedCompanyRegistrationDisputeContacts {
        val rows =
            dsl
                .select(
                    COMPANY_MERGE_CONTACTS.ID,
                    COMPANY_MERGE_CONTACTS.TYPE,
                    COMPANY_MERGE_CONTACTS.ACTOR_ACCOUNT_ID,
                    COMPANY_MERGE_CONTACTS.MESSAGE,
                    COMPANY_MERGE_CONTACTS.CREATED_AT,
                ).from(COMPANY_MERGE_CONTACTS)
                .where(COMPANY_MERGE_CONTACTS.CASE_ID.eq(caseId))
                .and(COMPANY_MERGE_CONTACTS.SOURCE_COMPANY_ID.eq(sourceCompanyId))
                .orderBy(COMPANY_MERGE_CONTACTS.CREATED_AT.desc(), COMPANY_MERGE_CONTACTS.ID.desc())
                .limit(limit + 1)
                .fetch()
        val hasMore = rows.size > limit
        val items =
            rows
                .take(limit)
                .map { row ->
                    CompanyRegistrationDisputeContactReadModel(
                        requireNotNull(row[COMPANY_MERGE_CONTACTS.ID]),
                        CompanyMergeContactType.valueOf(requireNotNull(row[COMPANY_MERGE_CONTACTS.TYPE])),
                        requireNotNull(row[COMPANY_MERGE_CONTACTS.ACTOR_ACCOUNT_ID]),
                        requireNotNull(row[COMPANY_MERGE_CONTACTS.MESSAGE]),
                        requireNotNull(row[COMPANY_MERGE_CONTACTS.CREATED_AT]),
                    )
                }.reversed()
        return BoundedCompanyRegistrationDisputeContacts(items, hasMore)
    }
}
