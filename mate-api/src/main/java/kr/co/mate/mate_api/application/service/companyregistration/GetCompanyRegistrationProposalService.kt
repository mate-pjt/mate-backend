package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationConflictResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationPublicInformationComparisonResult
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileSource
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindCompanyRegistrationConflictQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.VerifiedCompanyRegistrationQueryPort
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoicePolicy
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPublicInformationComparisonPolicy
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** owner의 현재 검증 snapshot만 가입 화면 응답으로 변환하고 stale 확정을 차단한다. */
@Service
class GetCompanyRegistrationProposalService(
    private val queryPort: CompanyRegistrationProposalQueryPort,
    private val reportQueryPort: SignupCompanyProfileReportQueryPort,
    private val profileResultFactory: SignupCompanyProfileResultFactory,
    private val conflictQueryPort: CompanyRegistrationConflictQueryPort,
    private val verifiedCompanyQueryPort: VerifiedCompanyRegistrationQueryPort,
) : GetCompanyRegistrationProposalUseCase {
    private val conflictChoicePolicy = CompanyRegistrationConflictChoicePolicy()
    private val publicInformationComparisonPolicy = CompanyRegistrationPublicInformationComparisonPolicy()

    /** 미존재는 404로 masking하고 current 관계가 깨진 snapshot은 NOT_READY 409로 거부한다. */
    override fun get(query: GetCompanyRegistrationProposalQuery): CompanyRegistrationProposalResult {
        // 로그인 사용자 소유이며 현재 문서 검증 결과와 연결된 제안만 확인 화면에 사용한다.
        val snapshot =
            queryPort.findOwned(
                FindOwnedCompanyRegistrationProposalQuery(query.accountId, query.proposalId),
            ) ?: throw MateException(CompanyRegistrationProposalErrorCode.NOT_FOUND)
        if (snapshot.state != CompanyRegistrationProposalReadState.CURRENT) {
            throw MateException(CompanyRegistrationProposalErrorCode.NOT_READY)
        }
        val revision =
            snapshot.revision ?: throw MateException(CompanyRegistrationProposalErrorCode.NOT_READY)
        val certificateCompanyName =
            snapshot.profile.companyName ?: throw MateException(CompanyRegistrationProposalErrorCode.NOT_READY)
        val certificateBusinessAddress =
            snapshot.profile.baseAddress ?: throw MateException(CompanyRegistrationProposalErrorCode.NOT_READY)
        // 이미 인증된 회사가 있으면 추가 등록 입력을 받지 않고 기존 회사 소속 신청으로 보낸다.
        if (verifiedCompanyQueryPort.exists(snapshot.identity.businessNumber)) {
            throw MateException(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED)
        }
        val primaryIndustry =
            snapshot.primaryIndustry?.let {
                CompanyRegistrationProposalPrimaryIndustryResult(it.code, it.name)
            }
        val conflict =
            conflictQueryPort
                .find(
                    FindCompanyRegistrationConflictQuery(query.accountId, snapshot.identity.businessNumber),
                )?.let {
                    conflictChoicePolicy.resolve(
                        existingCompanyId = it.existingCompanyId,
                        existingCompanyName = it.existingCompanyName,
                        activeMembershipCompanyId = it.activeMembershipCompanyId,
                        canManageVerification = it.canManageVerification,
                    )
                }
        // 문서 검증과 별개인 공개 회사 보고서는 조회 시점의 최신 정상 자료를 선택한다.
        val report = reportQueryPort.findLatest(snapshot.identity.businessNumber)
        val publicInformationComparison =
            snapshot.publicInformation?.let { publicInformation ->
                publicInformationComparisonPolicy
                    .compare(
                        certificateCompanyName = certificateCompanyName,
                        certificateBusinessAddress = certificateBusinessAddress,
                        publicCompanyName = publicInformation.companyName,
                        publicBusinessAddress = publicInformation.businessAddress,
                    )?.let {
                        CompanyRegistrationPublicInformationComparisonResult(
                            source = SignupCompanyProfileSource.NARA_COMPANY,
                            companyNameDiffers = it.companyNameDiffers,
                            businessAddressDiffers = it.businessAddressDiffers,
                        )
                    }
            }
        // 문서에서 검증한 필수값과 나라장터·G2B 공개값을 각 출처를 유지한 채 합친다.
        return CompanyRegistrationProposalResult(
            proposalId = snapshot.proposalId.value,
            revision = revision.value,
            documentId = snapshot.documentId,
            versionId = snapshot.versionId,
            businessNumber = snapshot.identity.businessNumber.value,
            representativeName = snapshot.identity.representativeName,
            openingDate = snapshot.identity.openingDate,
            companyName = certificateCompanyName,
            baseAddress = certificateBusinessAddress,
            detailAddress = snapshot.profile.detailAddress,
            telephoneNumber = snapshot.profile.telephoneNumber,
            primaryIndustry = primaryIndustry,
            primaryIndustrySelectionRequired = primaryIndustry == null,
            publicInformationComparison = publicInformationComparison,
            conflict =
                conflict?.let {
                    CompanyRegistrationConflictResult(
                        existingCompanyId = it.existingCompanyId,
                        existingCompanyName = it.existingCompanyName,
                        decisionRequired = true,
                        allowedChoices = it.allowedChoices,
                    )
                },
            companyProfile =
                profileResultFactory.create(
                    SignupCompanyProfileResultInput(
                        businessNumber = snapshot.identity.businessNumber.value,
                        businessNumberSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                        companyName = certificateCompanyName,
                        representativeName = snapshot.identity.representativeName,
                        representativeNameSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                        openingDate = snapshot.identity.openingDate,
                        openingDateSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                        baseAddress = certificateBusinessAddress,
                        detailAddress = snapshot.profile.detailAddress,
                        telephoneNumber = snapshot.profile.telephoneNumber,
                        companyInformationSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                        companyInformationCheckedAt = null,
                        primaryIndustry =
                            primaryIndustry?.let { SignupCompanyPrimaryIndustryResult(it.code, it.name) },
                        primaryIndustrySource =
                            primaryIndustry?.let { SignupCompanyProfileSource.NARA_COMPANY },
                        report = report,
                        telephoneNumberSource =
                            snapshot.profile.telephoneNumber?.let { SignupCompanyProfileSource.NARA_COMPANY },
                    ),
                ),
        )
    }
}
