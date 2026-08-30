package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadPage
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadQuery
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.util.UUID

/** proposal header page와 각 header의 bounded item을 deterministic order로 조회한다. */
@Repository
class CompanyProfileProposalQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val rowMapper: CompanyProfileProposalQueryRowMapper,
) : CompanyProfileProposalQueryPort {
    override fun findPage(query: CompanyProfileProposalReadQuery): CompanyProfileProposalReadPage {
        val condition =
            COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID
                .eq(query.companyId)
                .and(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS.`in`(query.statuses.map(Enum<*>::name)))
        val total = dsl.fetchCount(COMPANY_PROFILE_CHANGE_PROPOSALS, condition).toLong()
        val headers =
            dsl
                .select(
                    COMPANY_PROFILE_CHANGE_PROPOSALS.asterisk(),
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                    COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER,
                    BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE,
                ).from(COMPANY_PROFILE_CHANGE_PROPOSALS)
                .leftJoin(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                .on(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_SNAPSHOT_ID))
                .leftJoin(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID))
                .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_ID))
                .leftJoin(BUSINESS_REGISTRATION_OCR_RESULTS)
                .on(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_OCR_RESULT_ID))
                .and(
                    BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(
                        COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID,
                    ),
                ).where(condition)
                .orderBy(
                    COMPANY_PROFILE_CHANGE_PROPOSALS.DETECTED_AT.desc(),
                    COMPANY_PROFILE_CHANGE_PROPOSALS.ID.desc(),
                ).limit(query.size)
                .offset(query.offset)
                .fetch { header -> mapProposal(header) }
        return CompanyProfileProposalReadPage(
            items = headers,
            totalElements = total,
        )
    }

    override fun findOne(
        companyId: Long,
        proposalId: UUID,
    ): CompanyProfileProposalReadModel? =
        dsl
            .select(
                COMPANY_PROFILE_CHANGE_PROPOSALS.asterisk(),
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER,
                BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE,
            ).from(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .leftJoin(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
            .on(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_SNAPSHOT_ID))
            .leftJoin(COMPANY_DOCUMENT_VERSIONS)
            .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID))
            .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_ID))
            .leftJoin(BUSINESS_REGISTRATION_OCR_RESULTS)
            .on(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_OCR_RESULT_ID))
            .and(
                BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(
                    COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID,
                ),
            ).where(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID.eq(companyId))
            .and(COMPANY_PROFILE_CHANGE_PROPOSALS.ID.eq(proposalId))
            .fetchOne { header -> mapProposal(header) }

    private fun mapProposal(header: Record): CompanyProfileProposalReadModel {
        val proposal = rowMapper.toProposal(header)
        val items = rowMapper.findItems(proposal.proposalId)
        if (items.size > MAX_ITEMS_PER_PROPOSAL) limitExceeded()
        return proposal.copy(items = items)
    }

    private fun limitExceeded(): Nothing = throw MateException(CompanyProfileProposalErrorCode.RESULT_LIMIT_EXCEEDED)

    private companion object {
        const val MAX_ITEMS_PER_PROPOSAL = 2001
    }
}
