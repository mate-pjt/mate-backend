package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryPendingProposalItem
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyIndustryProposalCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Record
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.time.OffsetDateTime
import java.util.UUID

/** NARA source header와 INDUSTRY typed items만 저장해 report proposal 책임과 분리한다. */
@Repository
class CompanyIndustryProposalPersistenceAdapter(
    private val dsl: DSLContext,
    private val objectMapper: ObjectMapper,
) : CompanyIndustryProposalPersistencePort {
    override fun findPendingForUpdate(companyId: Long): List<CompanyIndustryPendingProposalItem> {
        val rows =
            dsl
                .select(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY,
                ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE.eq(CompanyProfileProposalFieldType.INDUSTRY.name))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .orderBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID)
                .limit(MAX_PENDING_INDUSTRY_ITEMS + 1)
                .forUpdate()
                .fetch(::toPending)
        if (rows.size > MAX_PENDING_INDUSTRY_ITEMS) persistenceError("회사 업종 pending proposal 허용 건수를 초과했습니다.")
        return rows
    }

    override fun supersedeByRun(
        items: List<CompanyIndustryPendingProposalItem>,
        runId: UUID,
        now: OffsetDateTime,
    ) {
        if (items.isEmpty()) return
        val updated =
            dsl
                .update(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.SUPERSEDED.name)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SUPERSEDED_BY_RUN_ID, runId)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION.plus(1L))
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID.`in`(items.map { it.id }))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE.eq(CompanyProfileProposalFieldType.INDUSTRY.name))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .execute()
        if (updated != items.size) persistenceError("회사 업종 pending proposal supersession 결과가 올바르지 않습니다.")
    }

    override fun insert(command: InsertCompanyIndustryProposalCommand) {
        dsl
            .insertInto(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.ID, command.id)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID, command.companyId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_TYPE, NARA_SOURCE)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_RUN_ID, command.sourceRunId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_STEP_ID, command.sourceStepId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.BASELINE_RUN_ID, command.baselineRunId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, CompanyProfileProposalStatus.PENDING.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, 1L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.DETECTED_AT, command.now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.CREATED_AT, command.now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, command.now)
            .execute()
        command.items.forEach { item ->
            when (item) {
                is CompanyIndustryMembershipProposalItemCreateCommand -> insertMembership(command, item)
                is CompanyIndustryRepresentativeProposalItemCreateCommand -> insertRepresentative(command, item)
            }
        }
    }

    private fun insertMembership(
        command: InsertCompanyIndustryProposalCommand,
        item: CompanyIndustryMembershipProposalItemCreateCommand,
    ) {
        val adding = item.action == CompanyProfileChangeAction.ADD
        dsl
            .insertInto(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID, item.id)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, command.id)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID, command.companyId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE, CompanyProfileProposalFieldType.INDUSTRY.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ACTION, item.action.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY, item.targetKey)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ITEM_TYPE, MEMBERSHIP)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ID, item.industryId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_INDUSTRY_PRESENT, !adding)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_INDUSTRY_PRESENT, adding)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.EXPECTED_TARGET_VERSION, item.expectedTargetVersion)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_INDUSTRY_OBSERVATION_ID, item.sourceObservationId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_VALUE, if (adding) null else membershipDisplay(item.industryId, true))
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_VALUE, if (adding) membershipDisplay(item.industryId, true) else null)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.PENDING.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, 1L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT, command.now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, command.now)
            .execute()
    }

    private fun insertRepresentative(
        command: InsertCompanyIndustryProposalCommand,
        item: CompanyIndustryRepresentativeProposalItemCreateCommand,
    ) {
        dsl
            .insertInto(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID, item.id)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, command.id)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID, command.companyId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE, CompanyProfileProposalFieldType.INDUSTRY.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ACTION, CompanyProfileChangeAction.UPDATE.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY, item.targetKey)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ITEM_TYPE, REPRESENTATIVE_STATE)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_STATUS, item.beforeStatus.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_STATUS, item.afterStatus.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_INDUSTRY_ID, item.beforeIndustryId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_INDUSTRY_ID, item.afterIndustryId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.EXPECTED_TARGET_VERSION, item.expectedTargetVersion)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_INDUSTRY_OBSERVATION_ID, item.sourceObservationId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_VALUE, representativeDisplay(item.beforeStatus.name, item.beforeIndustryId))
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_VALUE, representativeDisplay(item.afterStatus.name, item.afterIndustryId))
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.PENDING.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, 1L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT, command.now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, command.now)
            .execute()
    }

    private fun membershipDisplay(
        industryId: Long,
        present: Boolean,
    ): JSONB = displayJson(mapOf("industryId" to industryId, "present" to present))

    private fun representativeDisplay(
        status: String,
        industryId: Long?,
    ): JSONB = displayJson(mapOf("status" to status, "industryId" to industryId))

    private fun displayJson(value: Map<String, Any?>): JSONB = JSONB.valueOf(objectMapper.writeValueAsString(value))

    private fun toPending(record: Record): CompanyIndustryPendingProposalItem =
        CompanyIndustryPendingProposalItem(
            id = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID], "회사 업종 pending item ID가 없습니다."),
            proposalId = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID], "회사 업종 proposal ID가 없습니다."),
            targetKey = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY], "회사 업종 target key가 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val NARA_SOURCE = "NARA_REGISTERED_INDUSTRIES"
        const val MEMBERSHIP = "MEMBERSHIP"
        const val REPRESENTATIVE_STATE = "REPRESENTATIVE_STATE"
        const val MAX_PENDING_INDUSTRY_ITEMS = 2001
    }
}
