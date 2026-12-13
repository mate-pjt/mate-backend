package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalStoredDecision
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryProposalItemType
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** proposal decision의 company→header→item lock과 optimistic 상태 write를 캡슐화한다. */
@Repository
class CompanyProfileProposalDecisionPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileProposalDecisionPersistencePort {
    override fun lockCompany(companyId: Long): Boolean =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    override fun lockProposal(
        companyId: Long,
        proposalId: UUID,
    ): LockedCompanyProfileProposal? =
        dsl
            .selectFrom(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID.eq(companyId))
            .and(COMPANY_PROFILE_CHANGE_PROPOSALS.ID.eq(proposalId))
            .forUpdate()
            .fetchOne()
            ?.let { record ->
                LockedCompanyProfileProposal(
                    id = required(record.id),
                    companyId = required(record.companyId),
                    status = enumValue(record.status),
                    version = required(record.version),
                    lifecycleFloor = maxOf(required(record.createdAt), required(record.updatedAt)),
                    sourceType = required(record.sourceType),
                    sourceSnapshotId = record.sourceSnapshotId,
                    sourceRunId = record.sourceRunId,
                    sourceStepId = record.sourceStepId,
                )
            }

    override fun lockItems(
        companyId: Long,
        proposalId: UUID,
        itemIds: List<UUID>,
    ): List<LockedCompanyProfileProposalItem> =
        dsl
            .selectFrom(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID.eq(companyId))
            .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID.eq(proposalId))
            .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID.`in`(itemIds))
            .orderBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID)
            .forUpdate()
            .fetch(::toItem)

    override fun currentDatabaseTime(): OffsetDateTime {
        val databaseClock = DSL.function("clock_timestamp", OffsetDateTime::class.java)
        return required(dsl.select(databaseClock).fetchOne(databaseClock))
    }

    override fun applyDecisions(
        decisions: List<CompanyProfileProposalStoredDecision>,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val item = COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
        decisions.forEach { decision ->
            val update =
                dsl
                    .update(item)
                    .set(item.VERSION, decision.expectedItemVersion + 1L)
                    .set(item.UPDATED_AT, now)
            val applied = decision.partialCapability
            if (applied == null) {
                update
                    .set(item.STATUS, if (decision.decision == CompanyProfileProposalDecision.ACCEPT) "ACCEPTED" else "REJECTED")
                    .set(item.DECIDED_BY_ACCOUNT_ID, accountId)
                    .set(item.DECIDED_AT, now)
            } else {
                // 원본 제안과 공종명은 유지하고 비교할 두 값만 덮어쓴다. 미확인 대표면허는 JSON null로 보존한다.
                val amount = required(applied.afterAmountKrw)
                val before =
                    DSL.field(
                        "{0} || jsonb_build_object('amountKrw', {1}, 'representativeLicense', {2})",
                        JSONB::class.java,
                        DSL.coalesce(item.BEFORE_VALUE, JSONB.valueOf("{}")),
                        DSL.`val`(amount.toPlainString()),
                        DSL.`val`(applied.afterRepresentativeLicense, Boolean::class.java),
                    )
                update
                    .set(item.BEFORE_VALUE, before)
                    .set(item.BEFORE_AMOUNT_KRW, amount.toBigIntegerExact())
                    .set(item.BEFORE_REPRESENTATIVE_LICENSE, applied.afterRepresentativeLicense)
                    .set(item.EXPECTED_TARGET_VERSION, applied.resultingVersion)
            }
            val updated =
                update
                    .where(item.ID.eq(decision.itemId))
                    .and(item.VERSION.eq(decision.expectedItemVersion))
                    .and(item.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                    .execute()
            if (updated != 1) persistenceError()
        }
    }

    override fun updateAggregate(
        proposalId: UUID,
        status: CompanyProfileProposalStatus,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_CHANGE_PROPOSALS)
                .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, status.name)
                .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION.plus(1L))
                .set(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_CHANGE_PROPOSALS.ID.eq(proposalId))
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun toItem(record: Record): LockedCompanyProfileProposalItem =
        LockedCompanyProfileProposalItem(
            id = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID]),
            version = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION]),
            lifecycleFloor =
                maxOf(
                    required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT]),
                    required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT]),
                ),
            fieldType = enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE]),
            industryItemType =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ITEM_TYPE]?.let {
                    enumValue<CompanyProfileIndustryProposalItemType>(it)
                },
            action = enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ACTION]),
            status = enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS]),
            expectedTargetVersion = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.EXPECTED_TARGET_VERSION]),
            displayIndustryId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.DISPLAY_INDUSTRY_ID],
            normalizedSourceName = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.NORMALIZED_SOURCE_NAME],
            certificationType =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CERTIFICATION_TYPE]?.let {
                    enumValue<ProcurementCompanyCertificationType>(it)
                },
            beforeAmountKrw = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_AMOUNT_KRW]?.toBigDecimal(),
            afterAmountKrw = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_AMOUNT_KRW]?.toBigDecimal(),
            beforeRepresentativeLicense = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_LICENSE],
            afterRepresentativeLicense = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_LICENSE],
            beforeCertificationStatus =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_CERTIFICATION_STATUS]?.let {
                    enumValue<CompanyProfileCertificationStatus>(it)
                },
            afterCertificationStatus =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_CERTIFICATION_STATUS]?.let {
                    enumValue<CompanyProfileCertificationStatus>(it)
                },
            sourceCapabilityObservationId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_CAPABILITY_OBSERVATION_ID],
            sourceCertificationObservationId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_CERTIFICATION_OBSERVATION_ID],
            industryId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ID],
            beforeIndustryPresent = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_INDUSTRY_PRESENT],
            afterIndustryPresent = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_INDUSTRY_PRESENT],
            beforeRepresentativeStatus =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_STATUS]?.let {
                    enumValue<CompanyIndustryRepresentativeStatus>(it)
                },
            afterRepresentativeStatus =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_STATUS]?.let {
                    enumValue<CompanyIndustryRepresentativeStatus>(it)
                },
            beforeRepresentativeIndustryId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_INDUSTRY_ID],
            afterRepresentativeIndustryId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_INDUSTRY_ID],
            sourceIndustryObservationId = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_INDUSTRY_OBSERVATION_ID],
        )

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String?): T =
        runCatching {
            enumValueOf<T>(required(value))
        }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal decision 상태가 올바르지 않습니다.")
}
