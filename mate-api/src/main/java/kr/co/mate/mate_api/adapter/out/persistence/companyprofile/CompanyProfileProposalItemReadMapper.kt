package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationValueReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalItemReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalValueReadModel
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationValuePolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Record
import org.springframework.stereotype.Component

/** proposal item의 target·before·after·latest current를 typed read model로 변환한다. */
@Component
class CompanyProfileProposalItemReadMapper {
    fun toItem(
        record: Record,
        aliases: CompanyProfileProposalQueryAliases,
    ): CompanyProfileProposalItemReadModel {
        val fieldType = enumValue<CompanyProfileProposalFieldType>(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE])
        val action = enumValue<CompanyProfileChangeAction>(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ACTION])
        return CompanyProfileProposalItemReadModel(
            itemId = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID]),
            version = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION]),
            fieldType = fieldType,
            industryItemType =
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ITEM_TYPE]?.let {
                    enumValue<kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryProposalItemType>(it)
                },
            action = action,
            status = enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS]),
            target = target(record, fieldType, aliases),
            beforeValue = proposalValue(record, fieldType, action, true, aliases),
            afterValue = proposalValue(record, fieldType, action, false, aliases),
            currentTargetVersion = currentVersion(record, fieldType),
            currentValue = currentValue(record, fieldType, aliases),
            decidedAt = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.DECIDED_AT],
        )
    }

    private fun target(
        record: Record,
        fieldType: CompanyProfileProposalFieldType,
        aliases: CompanyProfileProposalQueryAliases,
    ): CompanyProfileProposalTargetReadModel =
        when (fieldType) {
            CompanyProfileProposalFieldType.CAPABILITY_AMOUNT ->
                CompanyProfileProposalTargetReadModel.Capability(
                    required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.DISPLAY_INDUSTRY_ID]),
                    required(record[aliases.displayIndustry.CODE]),
                    required(record[aliases.displayIndustry.NAME]),
                    record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME]
                        ?: record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME]
                        ?: required(record[aliases.displayIndustry.NAME]),
                )
            CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION ->
                CompanyProfileProposalTargetReadModel.Certification(
                    enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CERTIFICATION_TYPE]),
                )
            CompanyProfileProposalFieldType.INDUSTRY -> industryTarget(record, aliases)
            CompanyProfileProposalFieldType.BASIC_INFORMATION ->
                CompanyProfileProposalTargetReadModel.BasicInformation(
                    enumValue(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BASIC_FIELD]),
                )
        }

    private fun industryTarget(
        record: Record,
        aliases: CompanyProfileProposalQueryAliases,
    ): CompanyProfileProposalTargetReadModel =
        if (isMembership(record)) {
            CompanyProfileProposalTargetReadModel.IndustryMembership(
                required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ID]),
                required(record[aliases.membershipIndustry.CODE]),
                required(record[aliases.membershipIndustry.NAME]),
            )
        } else {
            CompanyProfileProposalTargetReadModel.IndustryRepresentative
        }

    private fun proposalValue(
        record: Record,
        fieldType: CompanyProfileProposalFieldType,
        action: CompanyProfileChangeAction,
        before: Boolean,
        aliases: CompanyProfileProposalQueryAliases,
    ): CompanyProfileProposalValueReadModel? {
        if ((action == CompanyProfileChangeAction.ADD && before) || (action == CompanyProfileChangeAction.REMOVE && !before)) return null
        return when (fieldType) {
            CompanyProfileProposalFieldType.CAPABILITY_AMOUNT -> capabilityValue(record, before)
            CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION -> certificationValue(record, before)
            CompanyProfileProposalFieldType.INDUSTRY -> industryValue(record, before, aliases)
            CompanyProfileProposalFieldType.BASIC_INFORMATION -> basicInformationValue(record, before)
        }
    }

    /** 제안 row의 회사 기본정보 문자열을 family wrapper가 있는 read model로 변환한다. */
    private fun basicInformationValue(
        record: Record,
        before: Boolean,
    ): CompanyProfileProposalValueReadModel.BasicInformation {
        val value =
            if (before) {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_TEXT_VALUE]
            } else {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_TEXT_VALUE]
            }
        return CompanyProfileProposalValueReadModel.BasicInformation(
            CompanyProfileBasicInformationValueReadModel(required(value)),
        )
    }

    private fun certificationValue(
        record: Record,
        before: Boolean,
    ): CompanyProfileProposalValueReadModel.Certification {
        val status =
            if (before) {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_CERTIFICATION_STATUS]
            } else {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_CERTIFICATION_STATUS]
            }
        return CompanyProfileProposalValueReadModel.Certification(enumValue(status))
    }

    private fun capabilityValue(
        record: Record,
        before: Boolean,
    ): CompanyProfileProposalValueReadModel.Capability {
        val amount =
            if (before) {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_AMOUNT_KRW]
            } else {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_AMOUNT_KRW]
            }
        val representativeLicense =
            if (before) {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_LICENSE]
            } else {
                record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_LICENSE]
            }
        return CompanyProfileProposalValueReadModel.Capability(
            amountKrw = required(amount).toBigDecimal(),
            representativeLicense = representativeLicense,
            assessmentYear = record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR]?.toInt(),
        )
    }

    private fun industryValue(
        record: Record,
        before: Boolean,
        aliases: CompanyProfileProposalQueryAliases,
    ): CompanyProfileProposalValueReadModel =
        if (isMembership(record)) {
            val present =
                if (before) {
                    record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_INDUSTRY_PRESENT]
                } else {
                    record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_INDUSTRY_PRESENT]
                }
            CompanyProfileProposalValueReadModel.IndustryMembership(
                required(present),
            )
        } else {
            val rawStatus =
                if (before) {
                    record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_STATUS]
                } else {
                    record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_STATUS]
                }
            val status =
                enumValue<CompanyIndustryRepresentativeStatus>(rawStatus)
            val industryId =
                if (before) {
                    record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_INDUSTRY_ID]
                } else {
                    record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_INDUSTRY_ID]
                }
            val name = if (before) record[aliases.beforeRepresentativeIndustry.NAME] else record[aliases.afterRepresentativeIndustry.NAME]
            CompanyProfileProposalValueReadModel.IndustryRepresentative(status, industryId, name)
        }

    private fun currentVersion(
        record: Record,
        fieldType: CompanyProfileProposalFieldType,
    ): Long =
        when (fieldType) {
            CompanyProfileProposalFieldType.CAPABILITY_AMOUNT -> record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION] ?: 0L
            CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION -> record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION] ?: 0L
            CompanyProfileProposalFieldType.INDUSTRY ->
                if (isMembership(record)) {
                    record[COMPANY_INDUSTRIES.VERSION] ?: 0L
                } else {
                    record[COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION]
                        ?: 0L
                }
            CompanyProfileProposalFieldType.BASIC_INFORMATION -> 0L
        }

    private fun currentValue(
        record: Record,
        fieldType: CompanyProfileProposalFieldType,
        aliases: CompanyProfileProposalQueryAliases,
    ): CompanyProfileProposalValueReadModel? =
        when (fieldType) {
            CompanyProfileProposalFieldType.CAPABILITY_AMOUNT -> currentCapability(record)
            CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION -> currentCertification(record)
            CompanyProfileProposalFieldType.INDUSTRY ->
                if (isMembership(record)) {
                    CompanyProfileProposalValueReadModel.IndustryMembership(record[COMPANY_INDUSTRIES.VERSION] != null)
                } else {
                    CompanyProfileProposalValueReadModel.IndustryRepresentative(
                        enumValue(record[COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS]),
                        record[aliases.currentRepresentativeIndustry.ID],
                        record[aliases.currentRepresentativeIndustry.NAME],
                    )
                }
            CompanyProfileProposalFieldType.BASIC_INFORMATION -> currentBasicInformation(record)
        }

    /** 회사 row의 최신 기본정보를 proposal target과 같은 문자열 표현으로 읽는다. */
    private fun currentBasicInformation(record: Record): CompanyProfileProposalValueReadModel.BasicInformation? {
        val field = enumValue<CompanyProfileBasicInformationField>(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BASIC_FIELD])
        val value =
            when (field) {
                CompanyProfileBasicInformationField.COMPANY_NAME -> record[COMPANIES.COMPANY_NAME]
                CompanyProfileBasicInformationField.REPRESENTATIVE_NAME -> record[COMPANIES.REPRESENTATIVE_NAME]
                CompanyProfileBasicInformationField.OPENING_DATE -> record[COMPANIES.OPENING_DATE]?.toString()
                CompanyProfileBasicInformationField.BASE_ADDRESS ->
                    CompanyProfileBasicInformationValuePolicy.fullAddress(
                        record[COMPANIES.BASE_ADDRESS],
                        record[COMPANIES.DETAIL_ADDRESS],
                    )
            } ?: return null
        return CompanyProfileProposalValueReadModel.BasicInformation(
            CompanyProfileBasicInformationValueReadModel(value),
        )
    }

    private fun currentCapability(record: Record): CompanyProfileProposalValueReadModel? =
        if (record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE] == true) {
            CompanyProfileProposalValueReadModel.Capability(
                required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW]).toBigDecimal(),
                record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE],
                record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR]?.toInt(),
            )
        } else {
            null
        }

    private fun currentCertification(record: Record): CompanyProfileProposalValueReadModel? =
        if (record[COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE] == true) {
            CompanyProfileProposalValueReadModel.Certification(
                enumValue(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS]),
            )
        } else {
            null
        }

    private fun isMembership(record: Record): Boolean = record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INDUSTRY_ITEM_TYPE] == MEMBERSHIP

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String?): T =
        runCatching {
            enumValueOf<T>(required(value))
        }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal item 조회 상태가 올바르지 않습니다.")

    private companion object {
        const val MEMBERSHIP = "MEMBERSHIP"
    }
}
