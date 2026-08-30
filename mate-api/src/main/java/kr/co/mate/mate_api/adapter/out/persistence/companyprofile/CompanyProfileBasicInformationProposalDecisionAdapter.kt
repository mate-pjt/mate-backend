package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.CompanyRegionAddressCandidateReader
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationAcceptedChange
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationProposalAcceptPreparation
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposal
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionSelectionPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationCertificate
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationValuePolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime

/** 증명서 BASIC_INFORMATION ACCEPT batch를 현재 회사값과 대조하고 회사 row 한 번으로 적용한다. */
@Repository
class CompanyProfileBasicInformationProposalDecisionAdapter(
    private val dsl: DSLContext,
    private val sourceVerifier: CompanyProfileBasicInformationProposalSourceVerifier,
    private val regionCandidateReader: CompanyRegionAddressCandidateReader,
) : CompanyProfileBasicInformationProposalDecisionPort {
    private val addressRegionSelectionPolicy = CompanyAddressRegionSelectionPolicy()

    override fun prepare(
        proposal: LockedCompanyProfileProposal,
        items: List<LockedCompanyProfileProposalItem>,
        decisionTime: OffsetDateTime,
    ): CompanyProfileBasicInformationProposalAcceptPreparation {
        if (items.isEmpty()) persistenceError()
        val certificate = sourceVerifier.verify(proposal)
        val current = lockCurrent(proposal.companyId)
        val changes =
            items
                .sortedBy(LockedCompanyProfileProposalItem::id)
                .map { item -> prepareChange(item, current, certificate) ?: return targetConflict() }
        if (changes.distinctBy(CompanyProfileBasicInformationAcceptedChange::field).size != changes.size) persistenceError()

        val address = changes.singleOrNull { change -> change.field == CompanyProfileBasicInformationField.BASE_ADDRESS }
        val regionId = address?.let { change -> resolveRegion(change.afterValue, decisionTime) }
        return CompanyProfileBasicInformationProposalAcceptPreparation.Ready(
            companyId = proposal.companyId,
            changes = changes,
            addressRegionId = regionId,
        )
    }

    override fun apply(
        preparation: CompanyProfileBasicInformationProposalAcceptPreparation.Ready,
        decisionTime: OffsetDateTime,
    ) {
        if (preparation.changes.isEmpty()) persistenceError()
        val update = dsl.update(COMPANIES).set(COMPANIES.UPDATED_AT, decisionTime)
        preparation.changes.forEach { change ->
            when (change.field) {
                CompanyProfileBasicInformationField.COMPANY_NAME -> update.set(COMPANIES.COMPANY_NAME, change.afterValue)
                CompanyProfileBasicInformationField.REPRESENTATIVE_NAME ->
                    update.set(COMPANIES.REPRESENTATIVE_NAME, change.afterValue)
                CompanyProfileBasicInformationField.OPENING_DATE ->
                    update.set(COMPANIES.OPENING_DATE, parseIsoDate(change.afterValue))
                CompanyProfileBasicInformationField.BASE_ADDRESS -> {
                    update
                        .set(COMPANIES.BASE_ADDRESS, requiredNormalizedAddress(change.afterValue))
                        .set(COMPANIES.DETAIL_ADDRESS, null as String?)
                        .set(COMPANIES.ZIP_CODE, null as String?)
                        .set(COMPANIES.REGION_ID, preparation.addressRegionId)
                }
            }
        }
        val updated =
            update
                .where(COMPANIES.ID.eq(preparation.companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .execute()
        if (updated != 1) persistenceError()
    }

    /** service가 먼저 잠근 회사 row를 같은 transaction에서 읽어 모든 before 비교의 단일 기준으로 사용한다. */
    private fun lockCurrent(companyId: Long): Record =
        dsl
            .select(
                COMPANIES.COMPANY_NAME,
                COMPANIES.REPRESENTATIVE_NAME,
                COMPANIES.OPENING_DATE,
                COMPANIES.BASE_ADDRESS,
                COMPANIES.DETAIL_ADDRESS,
            ).from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?: persistenceError()

    private fun prepareChange(
        item: LockedCompanyProfileProposalItem,
        current: Record,
        certificate: CompanyProfileBasicInformationCertificate,
    ): CompanyProfileBasicInformationAcceptedChange? {
        if (item.fieldType != CompanyProfileProposalFieldType.BASIC_INFORMATION || item.expectedTargetVersion != 0L) persistenceError()
        val field = item.basicField ?: persistenceError()
        val beforeValue = item.beforeTextValue
        val afterValue = item.afterTextValue ?: persistenceError()
        if (afterValue != certificateValue(certificate, field)) persistenceError()
        if (item.action != expectedAction(beforeValue)) persistenceError()
        if (beforeValue != currentValue(current, field)) return null
        return CompanyProfileBasicInformationAcceptedChange(field, beforeValue, afterValue)
    }

    private fun currentValue(
        current: Record,
        field: CompanyProfileBasicInformationField,
    ): String? =
        when (field) {
            CompanyProfileBasicInformationField.COMPANY_NAME -> current[COMPANIES.COMPANY_NAME]?.takeIf(String::isNotBlank)
            CompanyProfileBasicInformationField.REPRESENTATIVE_NAME ->
                current[COMPANIES.REPRESENTATIVE_NAME]?.takeIf(String::isNotBlank)
            CompanyProfileBasicInformationField.OPENING_DATE -> current[COMPANIES.OPENING_DATE]?.toString()
            CompanyProfileBasicInformationField.BASE_ADDRESS ->
                CompanyProfileBasicInformationValuePolicy.fullAddress(
                    current[COMPANIES.BASE_ADDRESS],
                    current[COMPANIES.DETAIL_ADDRESS],
                )
        }

    private fun certificateValue(
        certificate: CompanyProfileBasicInformationCertificate,
        field: CompanyProfileBasicInformationField,
    ): String =
        when (field) {
            CompanyProfileBasicInformationField.COMPANY_NAME -> certificate.companyName
            CompanyProfileBasicInformationField.REPRESENTATIVE_NAME -> certificate.representativeName
            CompanyProfileBasicInformationField.OPENING_DATE -> certificate.openingDate.toString()
            CompanyProfileBasicInformationField.BASE_ADDRESS -> requiredNormalizedAddress(certificate.fullAddress)
        }

    /** 승인 주소를 현재 지역명 snapshot과 대조하고 가장 구체적인 단일 지역만 선택한다. */
    private fun resolveRegion(
        fullAddress: String,
        decisionTime: OffsetDateTime,
    ): Long? {
        val normalizedAddress = addressRegionSelectionPolicy.normalizeAddress(fullAddress) ?: persistenceError()
        return addressRegionSelectionPolicy.select(
            regionCandidateReader.find(dsl, normalizedAddress, decisionTime.toLocalDate()),
        )
    }

    private fun requiredNormalizedAddress(value: String): String =
        CompanyProfileBasicInformationValuePolicy.normalizeAddress(value) ?: persistenceError()

    private fun expectedAction(beforeValue: String?): CompanyProfileChangeAction =
        if (beforeValue == null) CompanyProfileChangeAction.ADD else CompanyProfileChangeAction.UPDATE

    private fun parseIsoDate(value: String): LocalDate = runCatching { LocalDate.parse(value) }.getOrElse { persistenceError() }

    private fun targetConflict() = CompanyProfileBasicInformationProposalAcceptPreparation.TargetConflict

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "회사 기본정보 proposal source 또는 target 상태가 올바르지 않습니다.")
}
