package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.generated.jooq.tables.CompanyIndustries
import kr.co.mate.mate_api.generated.jooq.tables.Industries
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Component
import java.util.UUID

/** header mapping과 item join query만 소유하고 typed value mapping을 위임한다. */
@Component
class CompanyProfileProposalQueryRowMapper(
    private val dsl: DSLContext,
    private val itemMapper: CompanyProfileProposalItemReadMapper,
) {
    fun toProposal(record: Record): CompanyProfileProposalReadModel =
        CompanyProfileProposalReadModel(
            proposalId = required(record[COMPANY_PROFILE_CHANGE_PROPOSALS.ID]),
            status = enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS]),
            version = required(record[COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION]),
            sourceType = required(record[COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_TYPE]),
            sourceSnapshotId = record[COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_SNAPSHOT_ID],
            sourceSnapshotDate = record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE],
            sourceRunId = record[COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_RUN_ID],
            detectedAt = required(record[COMPANY_PROFILE_CHANGE_PROPOSALS.DETECTED_AT]),
            items = emptyList(),
            sourceDocumentId = record[COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_ID],
            sourceDocumentVersionId = record[COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID],
            sourceDocumentVersionNumber = record[COMPANY_DOCUMENT_VERSIONS.VERSION_NUMBER],
            sourceIssueDate = record[BUSINESS_REGISTRATION_OCR_RESULTS.ISSUE_DATE],
        )

    fun findItems(proposalId: UUID): List<kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalItemReadModel> {
        val aliases = aliases()
        return dsl
            .select(
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.asterisk(),
                aliases.displayIndustry.CODE,
                aliases.displayIndustry.NAME,
                aliases.membershipIndustry.CODE,
                aliases.membershipIndustry.NAME,
                aliases.beforeRepresentativeIndustry.NAME,
                aliases.afterRepresentativeIndustry.NAME,
                aliases.currentRepresentativeIndustry.ID,
                aliases.currentRepresentativeIndustry.NAME,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE,
                PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE,
                COMPANY_INDUSTRIES.VERSION,
                COMPANY_INDUSTRIES.DELETED_AT,
                COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS,
                COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION,
                COMPANIES.COMPANY_NAME,
                COMPANIES.REPRESENTATIVE_NAME,
                COMPANIES.OPENING_DATE,
                COMPANIES.BASE_ADDRESS,
                COMPANIES.DETAIL_ADDRESS,
            ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .join(COMPANIES)
            .on(COMPANIES.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID))
            .and(COMPANIES.DELETED_AT.isNull)
            .leftJoin(aliases.displayIndustry)
            .on(aliases.displayIndustry.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.DISPLAY_INDUSTRY_ID))
            .leftJoin(aliases.membershipIndustry)
            .on(aliases.membershipIndustry.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ID))
            .leftJoin(aliases.beforeRepresentativeIndustry)
            .on(aliases.beforeRepresentativeIndustry.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_INDUSTRY_ID))
            .leftJoin(aliases.afterRepresentativeIndustry)
            .on(aliases.afterRepresentativeIndustry.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_INDUSTRY_ID))
            .leftJoin(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .on(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.DISPLAY_INDUSTRY_ID))
            .and(
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME.eq(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.NORMALIZED_SOURCE_NAME,
                ),
            ).leftJoin(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
            .on(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_CAPABILITY_OBSERVATION_ID))
            .leftJoin(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .on(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CERTIFICATION_TYPE))
            .leftJoin(COMPANY_INDUSTRIES)
            .on(COMPANY_INDUSTRIES.COMPANY_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID))
            .and(COMPANY_INDUSTRIES.INDUSTRY_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ID))
            .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
            .leftJoin(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
            .on(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID))
            .leftJoin(aliases.currentSelectedMembership)
            .on(aliases.currentSelectedMembership.ID.eq(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID))
            .leftJoin(aliases.currentRepresentativeIndustry)
            .on(aliases.currentRepresentativeIndustry.ID.eq(aliases.currentSelectedMembership.INDUSTRY_ID))
            .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID.eq(proposalId))
            .orderBy(
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE,
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY,
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID,
            ).limit(MAX_ITEMS + 1)
            .fetch { itemMapper.toItem(it, aliases) }
    }

    private fun aliases() =
        CompanyProfileProposalQueryAliases(
            INDUSTRIES.`as`("display_industry"),
            INDUSTRIES.`as`("membership_industry"),
            INDUSTRIES.`as`("before_representative_industry"),
            INDUSTRIES.`as`("after_representative_industry"),
            COMPANY_INDUSTRIES.`as`("current_selected_membership"),
            INDUSTRIES.`as`("current_representative_industry"),
        )

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String?): T =
        runCatching {
            enumValueOf<T>(required(value))
        }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal 조회 상태가 올바르지 않습니다.")

    private companion object {
        const val MAX_ITEMS = 2001
    }
}

data class CompanyProfileProposalQueryAliases(
    val displayIndustry: Industries,
    val membershipIndustry: Industries,
    val beforeRepresentativeIndustry: Industries,
    val afterRepresentativeIndustry: Industries,
    val currentSelectedMembership: CompanyIndustries,
    val currentRepresentativeIndustry: Industries,
)
