package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileBasicInformationValueResult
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
                    documentId = value.sourceDocumentId,
                    documentVersionId = value.sourceDocumentVersionId,
                    versionNumber = value.sourceDocumentVersionNumber,
                    issueDate = value.sourceIssueDate,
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
        )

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
            is CompanyProfileProposalTargetReadModel.BasicInformation ->
                CompanyProfileProposalTargetResult.BasicInformation(value.basicField)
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
            is CompanyProfileProposalValueReadModel.BasicInformation ->
                CompanyProfileProposalValueResult.BasicInformation(
                    CompanyProfileBasicInformationValueResult(value.basicInformation.value),
                )
        }

    private fun enumValue(value: String): CompanyProfileProposalSourceType =
        runCatching { enumValueOf<CompanyProfileProposalSourceType>(value) }
            .getOrElse { throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal source type이 올바르지 않습니다.") }
}
