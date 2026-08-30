package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileBasicInformationValueResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalSourceType
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalTargetResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalValueResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationValueReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalItemReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalValueReadModel
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileIndustryProposalItemType
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileProposalResultMapperTest {
    private val mapper = CompanyProfileProposalResultMapper()

    @Test
    fun `report capability와 certification 값을 typed result로 변환하고 금액은 문자열 표현에서 숨긴다`() {
        val capability =
            item(
                fieldType = CompanyProfileProposalFieldType.CAPABILITY_AMOUNT,
                target = CompanyProfileProposalTargetReadModel.Capability(1L, "4989", "지반조성ㆍ포장공사업", "토공사"),
                before = CompanyProfileProposalValueReadModel.Capability(BigDecimal("100"), true, 2025),
                after = CompanyProfileProposalValueReadModel.Capability(BigDecimal("200"), null, 2025),
                current = CompanyProfileProposalValueReadModel.Capability(BigDecimal("150"), false, 2025),
            )
        val certification =
            item(
                fieldType = CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION,
                target = CompanyProfileProposalTargetReadModel.Certification(ProcurementCompanyCertificationType.WOMEN_OWNED),
                before = CompanyProfileProposalValueReadModel.Certification(CompanyProfileCertificationStatus.NO),
                after = CompanyProfileProposalValueReadModel.Certification(CompanyProfileCertificationStatus.YES),
                current = CompanyProfileProposalValueReadModel.Certification(CompanyProfileCertificationStatus.UNKNOWN),
            )

        val result = mapper.toResult(proposal("G2B_REPORT", listOf(capability, certification)))

        assertThat(result.source.type).isEqualTo(CompanyProfileProposalSourceType.G2B_REPORT)
        assertThat(result.source.snapshotDate).isEqualTo(LocalDate.of(2026, 8, 14))
        val capabilityResult = result.items[0]
        assertThat(capabilityResult.target).isInstanceOf(CompanyProfileProposalTargetResult.Capability::class.java)
        assertThat(capabilityResult.beforeValue).isEqualTo(CompanyProfileProposalValueResult.Capability(BigDecimal("100"), true, 2025))
        assertThat(capabilityResult.afterValue).isEqualTo(CompanyProfileProposalValueResult.Capability(BigDecimal("200"), null, 2025))
        assertThat(capabilityResult.currentValue).isEqualTo(CompanyProfileProposalValueResult.Capability(BigDecimal("150"), false, 2025))
        assertThat(capabilityResult.toString())
            .contains("values=[REDACTED]")
            .doesNotContain("amountKrw", "representativeLicense", "assessmentYear")
        assertThat(result.items[1].target).isEqualTo(
            CompanyProfileProposalTargetResult.Certification(ProcurementCompanyCertificationType.WOMEN_OWNED),
        )
        assertThat(result.items[1].currentValue).isEqualTo(
            CompanyProfileProposalValueResult.Certification(CompanyProfileCertificationStatus.UNKNOWN),
        )
    }

    @Test
    fun `NARA membership과 representative 값을 source run과 함께 변환한다`() {
        val membership =
            item(
                fieldType = CompanyProfileProposalFieldType.INDUSTRY,
                industryItemType = CompanyProfileIndustryProposalItemType.MEMBERSHIP,
                target = CompanyProfileProposalTargetReadModel.IndustryMembership(2L, "4991", "금속창호ㆍ지붕건축물조립공사업"),
                before = CompanyProfileProposalValueReadModel.IndustryMembership(false),
                after = CompanyProfileProposalValueReadModel.IndustryMembership(true),
                current = CompanyProfileProposalValueReadModel.IndustryMembership(false),
            )
        val representative =
            item(
                fieldType = CompanyProfileProposalFieldType.INDUSTRY,
                industryItemType = CompanyProfileIndustryProposalItemType.REPRESENTATIVE_STATE,
                target = CompanyProfileProposalTargetReadModel.IndustryRepresentative,
                before = CompanyProfileProposalValueReadModel.IndustryRepresentative(CompanyIndustryRepresentativeStatus.NONE, null, null),
                after =
                    CompanyProfileProposalValueReadModel.IndustryRepresentative(
                        CompanyIndustryRepresentativeStatus.SELECTED,
                        2L,
                        "금속창호ㆍ지붕건축물조립공사업",
                    ),
                current =
                    CompanyProfileProposalValueReadModel.IndustryRepresentative(
                        CompanyIndustryRepresentativeStatus.UNDETERMINED,
                        null,
                        null,
                    ),
            )
        val runId = UUID.randomUUID()

        val result = mapper.toResult(proposal("NARA_REGISTERED_INDUSTRIES", listOf(membership, representative), runId))

        assertThat(result.source.type).isEqualTo(CompanyProfileProposalSourceType.NARA_REGISTERED_INDUSTRIES)
        assertThat(result.source.runId).isEqualTo(runId)
        assertThat(result.items[0].target).isInstanceOf(CompanyProfileProposalTargetResult.IndustryMembership::class.java)
        assertThat(result.items[0].afterValue).isEqualTo(CompanyProfileProposalValueResult.IndustryMembership(true))
        assertThat(result.items[1].target).isEqualTo(CompanyProfileProposalTargetResult.IndustryRepresentative)
        assertThat(result.items[1].afterValue).isEqualTo(
            CompanyProfileProposalValueResult.IndustryRepresentative(
                CompanyIndustryRepresentativeStatus.SELECTED,
                2L,
                "금속창호ㆍ지붕건축물조립공사업",
            ),
        )
    }

    @Test
    fun `증명서 기본정보는 문서 revision과 중첩 문자열 값으로 변환한다`() {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val issueDate = LocalDate.of(2026, 8, 19)
        val basic =
            item(
                fieldType = CompanyProfileProposalFieldType.BASIC_INFORMATION,
                target = CompanyProfileProposalTargetReadModel.BasicInformation(CompanyProfileBasicInformationField.COMPANY_NAME),
                before = basicValue("기존 회사"),
                after = basicValue("새 회사"),
                current = basicValue("기존 회사"),
            )
        val proposal =
            CompanyProfileProposalReadModel(
                proposalId = UUID.randomUUID(),
                status = CompanyProfileProposalStatus.PENDING,
                version = 1L,
                sourceType = "BUSINESS_REGISTRATION_CERTIFICATE",
                sourceSnapshotId = null,
                sourceSnapshotDate = null,
                sourceRunId = null,
                detectedAt = NOW,
                items = listOf(basic),
                sourceDocumentId = documentId,
                sourceDocumentVersionId = versionId,
                sourceDocumentVersionNumber = 2,
                sourceIssueDate = issueDate,
            )

        val result = mapper.toResult(proposal)

        assertThat(result.source.type).isEqualTo(CompanyProfileProposalSourceType.BUSINESS_REGISTRATION_CERTIFICATE)
        assertThat(result.source.documentId).isEqualTo(documentId)
        assertThat(result.source.documentVersionId).isEqualTo(versionId)
        assertThat(result.source.versionNumber).isEqualTo(2)
        assertThat(result.source.issueDate).isEqualTo(issueDate)
        assertThat(result.items.single().target)
            .isEqualTo(CompanyProfileProposalTargetResult.BasicInformation(CompanyProfileBasicInformationField.COMPANY_NAME))
        assertThat(result.items.single().afterValue)
            .isEqualTo(
                CompanyProfileProposalValueResult.BasicInformation(
                    CompanyProfileBasicInformationValueResult("새 회사"),
                ),
            )
    }

    @Test
    fun `알 수 없는 proposal source는 persistence 내부 오류로 축약한다`() {
        val error = assertThrows<MateException> { mapper.toResult(proposal("RAW_SOURCE", emptyList())) }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(error.message).doesNotContain("RAW_SOURCE")
    }

    private fun proposal(
        sourceType: String,
        items: List<CompanyProfileProposalItemReadModel>,
        sourceRunId: UUID? = null,
    ) = CompanyProfileProposalReadModel(
        proposalId = UUID.randomUUID(),
        status = CompanyProfileProposalStatus.PENDING,
        version = 1L,
        sourceType = sourceType,
        sourceSnapshotId = if (sourceRunId == null) UUID.randomUUID() else null,
        sourceSnapshotDate = if (sourceRunId == null) LocalDate.of(2026, 8, 14) else null,
        sourceRunId = sourceRunId,
        detectedAt = NOW,
        items = items,
    )

    private fun item(
        fieldType: CompanyProfileProposalFieldType,
        target: CompanyProfileProposalTargetReadModel,
        before: CompanyProfileProposalValueReadModel,
        after: CompanyProfileProposalValueReadModel,
        current: CompanyProfileProposalValueReadModel,
        industryItemType: CompanyProfileIndustryProposalItemType? = null,
    ) = CompanyProfileProposalItemReadModel(
        itemId = UUID.randomUUID(),
        version = 1L,
        fieldType = fieldType,
        industryItemType = industryItemType,
        action = CompanyProfileChangeAction.UPDATE,
        status = CompanyProfileProposalItemStatus.PENDING,
        target = target,
        beforeValue = before,
        afterValue = after,
        currentTargetVersion = 3L,
        currentValue = current,
        decidedAt = null,
    )

    private fun basicValue(value: String) =
        CompanyProfileProposalValueReadModel.BasicInformation(CompanyProfileBasicInformationValueReadModel(value))

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")
    }
}
