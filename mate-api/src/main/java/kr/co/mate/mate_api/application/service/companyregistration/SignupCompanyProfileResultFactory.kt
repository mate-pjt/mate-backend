package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyCapabilityResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyCertificationResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileSource
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupRegisteredIndustryResult
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupRegisteredIndustryReadModel
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 등록 방식별 기본정보와 같은 G2B 확인값을 하나의 가입 화면 결과로 조립한다. */
@Component
class SignupCompanyProfileResultFactory {
    /** 각 값의 실제 출처를 보존하고 보고서 미확인은 UNKNOWN으로 채운다. */
    fun create(input: SignupCompanyProfileResultInput): SignupCompanyProfileResult {
        val report = input.report
        return SignupCompanyProfileResult(
            businessNumber = input.businessNumber,
            businessNumberSource = input.businessNumberSource,
            companyName = input.companyName,
            representativeName = input.representativeName,
            representativeNameSource = input.representativeNameSource,
            openingDate = input.openingDate,
            openingDateSource = input.openingDateSource,
            baseAddress = input.baseAddress,
            detailAddress = input.detailAddress,
            telephoneNumber = input.telephoneNumber,
            companyInformationSource = input.companyInformationSource,
            companyInformationCheckedAt = input.companyInformationCheckedAt,
            primaryIndustry = input.primaryIndustry,
            primaryIndustrySource = input.primaryIndustrySource,
            registeredIndustries = input.registeredIndustries.map { SignupRegisteredIndustryResult(it.industryId, it.code, it.name) },
            capability =
                SignupCompanyCapabilityResult(
                    amountKrw = report?.amountKrw,
                    assessmentYear = null,
                    representativeLicenseStatus =
                        report?.representativeLicenseStatus ?: SignupCompanyEvidenceStatus.UNKNOWN,
                    source = report?.capabilitySourceSnapshotDate?.let { SignupCompanyProfileSource.G2B_REPORT },
                    sourceSnapshotDate = report?.capabilitySourceSnapshotDate,
                ),
            certifications =
                ProcurementCompanyCertificationType.entries.associateWith { type ->
                    val certification = report?.certifications?.get(type)
                    SignupCompanyCertificationResult(
                        status = certification?.status ?: SignupCompanyEvidenceStatus.UNKNOWN,
                        source = certification?.sourceSnapshotDate?.let { SignupCompanyProfileSource.G2B_REPORT },
                        sourceSnapshotDate = certification?.sourceSnapshotDate,
                    )
                },
            telephoneNumberSource = input.telephoneNumberSource,
        )
    }
}

/** 두 가입 경로가 소유한 기본정보와 선택적 보고서 결과를 조립기에 전달한다. */
data class SignupCompanyProfileResultInput(
    val businessNumber: String,
    val businessNumberSource: SignupCompanyProfileSource,
    val companyName: String?,
    val representativeName: String?,
    val representativeNameSource: SignupCompanyProfileSource?,
    val openingDate: String?,
    val openingDateSource: SignupCompanyProfileSource?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val companyInformationSource: SignupCompanyProfileSource?,
    val companyInformationCheckedAt: OffsetDateTime?,
    val primaryIndustry: SignupCompanyPrimaryIndustryResult?,
    val primaryIndustrySource: SignupCompanyProfileSource?,
    val report: SignupCompanyProfileReportReadModel?,
    val registeredIndustries: List<SignupRegisteredIndustryReadModel> = emptyList(),
    val telephoneNumberSource: SignupCompanyProfileSource? = companyInformationSource,
)
