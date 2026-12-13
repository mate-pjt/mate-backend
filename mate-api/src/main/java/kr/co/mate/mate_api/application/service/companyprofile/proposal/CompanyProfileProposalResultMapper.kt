package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalItemResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceType
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalTargetResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalValueResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalItemReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalValueReadModel
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecisionPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** output read model을 공개 application result로 변환하는 경계다. */
@Component
class CompanyProfileProposalResultMapper {
    fun toResult(value: CompanyProfileProposalReadModel): CompanyProfileChangeProposalResult =
        CompanyProfileChangeProposalResult(
            proposalId = value.proposalId,
            status = value.status,
            version = value.version,
            source =
                CompanyProfileProposalSourceResult(
                    type = enumValue(value.sourceType),
                    snapshotId = value.sourceSnapshotId,
                    snapshotDate = value.sourceSnapshotDate,
                    runId = value.sourceRunId,
                ),
            detectedAt = value.detectedAt,
            items = value.items.map(::toItem),
        )

    private fun toItem(value: CompanyProfileProposalItemReadModel): CompanyProfileChangeProposalItemResult =
        CompanyProfileChangeProposalItemResult(
            itemId = value.itemId,
            version = value.version,
            fieldType = value.fieldType,
            industryItemType = value.industryItemType,
            action = value.action,
            status = value.status,
            target = target(value.target),
            beforeValue = value.beforeValue?.let(::proposalValue),
            afterValue = value.afterValue?.let(::proposalValue),
            currentTargetVersion = value.currentTargetVersion,
            currentValue = value.currentValue?.let(::proposalValue),
            decidedAt = value.decidedAt,
            invalidationReason = value.invalidationReason,
            invalidatedAt = value.invalidatedAt,
            canSelectCapabilityFields = canSelectCapabilityFields(value),
        )

    /** 수기 수정 등으로 대상이 이미 바뀌었다면 수락할 수 없으므로 목록과 결정 후 응답에서 모두 선택을 막는다. */
    private fun canSelectCapabilityFields(item: CompanyProfileProposalItemReadModel): Boolean {
        if (item.expectedTargetVersion != item.currentTargetVersion) return false
        val before = item.beforeValue as? CompanyProfileProposalValueReadModel.Capability ?: return false
        val after = item.afterValue as? CompanyProfileProposalValueReadModel.Capability ?: return false
        return CompanyProfileProposalDecisionPolicy.canSelectCapabilityFields(
            item.fieldType,
            item.action,
            item.status,
            before.amountKrw,
            after.amountKrw,
            before.representativeLicense,
            after.representativeLicense,
        )
    }

    private fun target(value: CompanyProfileProposalTargetReadModel): CompanyProfileProposalTargetResult =
        when (value) {
            is CompanyProfileProposalTargetReadModel.Capability ->
                CompanyProfileProposalTargetResult.Capability(
                    value.industryId,
                    value.industryCode,
                    value.industryName,
                    value.assessmentSubjectName,
                )
            is CompanyProfileProposalTargetReadModel.Certification ->
                CompanyProfileProposalTargetResult.Certification(value.type)
            is CompanyProfileProposalTargetReadModel.IndustryMembership ->
                CompanyProfileProposalTargetResult.IndustryMembership(
                    value.industryId,
                    value.industryCode,
                    value.industryName,
                )
            CompanyProfileProposalTargetReadModel.IndustryRepresentative ->
                CompanyProfileProposalTargetResult.IndustryRepresentative
        }

    private fun proposalValue(value: CompanyProfileProposalValueReadModel): CompanyProfileProposalValueResult =
        when (value) {
            is CompanyProfileProposalValueReadModel.Capability ->
                CompanyProfileProposalValueResult.Capability(
                    value.amountKrw,
                    value.representativeLicense,
                    value.assessmentYear,
                )
            is CompanyProfileProposalValueReadModel.Certification ->
                CompanyProfileProposalValueResult.Certification(value.status)
            is CompanyProfileProposalValueReadModel.IndustryMembership ->
                CompanyProfileProposalValueResult.IndustryMembership(value.present)
            is CompanyProfileProposalValueReadModel.IndustryRepresentative ->
                CompanyProfileProposalValueResult.IndustryRepresentative(
                    value.status,
                    value.industryId,
                    value.industryName,
                )
        }

    private fun enumValue(value: String): CompanyProfileProposalSourceType =
        runCatching { enumValueOf<CompanyProfileProposalSourceType>(value) }
            .getOrElse { throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal source type이 올바르지 않습니다.") }
}
