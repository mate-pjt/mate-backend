package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalResult
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalUseCase
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** owner의 현재 검증 snapshot만 가입 화면 응답으로 변환하고 stale 확정을 차단한다. */
@Service
class GetCompanyRegistrationProposalService(
    private val queryPort: CompanyRegistrationProposalQueryPort,
) : GetCompanyRegistrationProposalUseCase {
    /** 미존재는 404로 masking하고 current 관계가 깨진 snapshot은 NOT_READY 409로 거부한다. */
    override fun get(query: GetCompanyRegistrationProposalQuery): CompanyRegistrationProposalResult {
        val snapshot =
            queryPort.findOwned(
                FindOwnedCompanyRegistrationProposalQuery(query.accountId, query.proposalId),
            ) ?: throw MateException(CompanyRegistrationProposalErrorCode.NOT_FOUND)
        if (snapshot.state != CompanyRegistrationProposalReadState.CURRENT) {
            throw MateException(CompanyRegistrationProposalErrorCode.NOT_READY)
        }
        val revision =
            snapshot.revision ?: throw MateException(CompanyRegistrationProposalErrorCode.NOT_READY)
        val primaryIndustry =
            snapshot.primaryIndustry?.let {
                CompanyRegistrationProposalPrimaryIndustryResult(it.code, it.name)
            }
        return CompanyRegistrationProposalResult(
            proposalId = snapshot.proposalId.value,
            revision = revision.value,
            documentId = snapshot.documentId,
            versionId = snapshot.versionId,
            businessNumber = snapshot.identity.businessNumber.value,
            representativeName = snapshot.identity.representativeName,
            openingDate = snapshot.identity.openingDate,
            companyName = snapshot.profile.companyName,
            baseAddress = snapshot.profile.baseAddress,
            detailAddress = snapshot.profile.detailAddress,
            telephoneNumber = snapshot.profile.telephoneNumber,
            primaryIndustry = primaryIndustry,
            primaryIndustrySelectionRequired = primaryIndustry == null,
        )
    }
}
