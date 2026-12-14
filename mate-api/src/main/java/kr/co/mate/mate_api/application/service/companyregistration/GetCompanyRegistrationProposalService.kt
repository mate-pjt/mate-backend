package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationBusinessNumberCorrectionResult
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
import kr.co.mate.mate_api.application.port.out.companyregistration.CurrentCompanyRegistrationContextQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindCompanyRegistrationConflictQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.VerifiedCompanyRegistrationQueryPort
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionDecision
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionPolicy
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoicePolicy
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPublicInformationComparisonPolicy
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationReuseMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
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
    private val currentCompanyContextQueryPort: CurrentCompanyRegistrationContextQueryPort,
) : GetCompanyRegistrationProposalUseCase {
    private val conflictChoicePolicy = CompanyRegistrationConflictChoicePolicy()
    private val publicInformationComparisonPolicy = CompanyRegistrationPublicInformationComparisonPolicy()
    private val businessNumberCorrectionPolicy = CompanyRegistrationBusinessNumberCorrectionPolicy()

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
        val currentCompany = currentCompanyContextQueryPort.find(query.accountId)
        // 이미 인증을 마친 회사에 소속된 사용자는 증명서 번호의 상태와 관계없이 추가 등록을 시작할 수 없다.
        if (currentCompany?.verificationStatus == CompanyVerificationStatus.VERIFIED) {
            throw MateException(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
        }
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
        // 현재 회사 상태와 두 사업자번호를 비교해 그대로 진행할지, 번호 정정 확인을 받을지 결정한다.
        val businessNumberCorrection =
            currentCompany?.let { currentCompany ->
                when (
                    businessNumberCorrectionPolicy.resolve(
                        currentBusinessNumber = currentCompany.businessNumber,
                        certificateBusinessNumber = snapshot.identity.businessNumber,
                        currentVerificationStatus = currentCompany.verificationStatus,
                        canManageVerification = currentCompany.canManageVerification,
                        targetBusinessNumberOccupied = conflict != null,
                    )
                ) {
                    CompanyRegistrationBusinessNumberCorrectionDecision.NotRequired -> null
                    CompanyRegistrationBusinessNumberCorrectionDecision.ConfirmationRequired -> {
                        if (currentCompany.hasRegistrationHistory) {
                            throw MateException(CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CONFLICT)
                        }
                        CompanyRegistrationBusinessNumberCorrectionResult(
                            currentCompanyId = currentCompany.companyId,
                            currentCompanyName = currentCompany.companyName,
                            currentBusinessNumber = currentCompany.businessNumber.value,
                            certificateBusinessNumber = snapshot.identity.businessNumber.value,
                            decisionRequired = true,
                            allowedChoices =
                                setOf(CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED),
                        )
                    }
                    CompanyRegistrationBusinessNumberCorrectionDecision.CurrentCompanyNotUnverified,
                    CompanyRegistrationBusinessNumberCorrectionDecision.TargetBusinessNumberOccupied,
                    -> throw MateException(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
                    CompanyRegistrationBusinessNumberCorrectionDecision.PermissionDenied ->
                        throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
                }
            }
        // 현재 회사 인증에서만 회사 자료로 업종 선택을 열고, 가입 조회 중인 사용자에게는 본인 조회 자료를 유지한다.
        val editableCompany =
            currentCompany?.takeIf {
                conflict?.reuseMode == CompanyRegistrationReuseMode.VERIFY_CURRENT_COMPANY &&
                    conflict.existingCompanyId == it.companyId &&
                    it.businessNumber == snapshot.identity.businessNumber &&
                    it.verificationStatus == CompanyVerificationStatus.UNVERIFIED &&
                    it.canManageVerification &&
                    it.canEditCompanyInformation
            }
        val registeredIndustries =
            editableCompany
                ?.let { reportQueryPort.findCurrentCompanyIndustries(query.accountId, it.companyId, it.businessNumber) }
                .orEmpty()
                .ifEmpty { reportQueryPort.findRegisteredIndustries(query.accountId, snapshot.identity.businessNumber) }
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
            // 이전 가입 조회가 실패했어도 최신 보고서에 평가액이 있으면 그 값을 확인할 수 있다.
            performanceLookupFailed =
                report?.amountKrw == null && reportQueryPort.hasFailedPerformanceLookup(query.accountId, snapshot.identity.businessNumber),
            publicInformationComparison = publicInformationComparison,
            conflict =
                conflict?.let {
                    CompanyRegistrationConflictResult(
                        existingCompanyId = it.existingCompanyId,
                        existingCompanyName = it.existingCompanyName,
                        decisionRequired = true,
                        allowedChoices = it.allowedChoices,
                        reuseMode = it.reuseMode,
                        currentCompanyIndustrySelectionAllowed = editableCompany != null,
                    )
                },
            businessNumberCorrection = businessNumberCorrection,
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
                        registeredIndustries = registeredIndustries,
                        telephoneNumberSource =
                            snapshot.profile.telephoneNumber?.let { SignupCompanyProfileSource.NARA_COMPANY },
                    ),
                ),
        )
    }
}
