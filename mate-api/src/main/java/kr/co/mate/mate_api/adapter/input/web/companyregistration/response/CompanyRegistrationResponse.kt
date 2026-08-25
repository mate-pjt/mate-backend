package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredCompanyResult

/** 생성하거나 인증 전환한 회사와 현재 구성원의 등록 결과를 반환한다. */
data class CompanyRegistrationResponse(
    val companyId: Long,
    val membershipId: Long,
    val role: String,
    val documentStatus: String,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
    val verificationStatus: String,
    val registrationMode: String,
)

fun RegisteredCompanyResult.toResponse(): CompanyRegistrationResponse =
    CompanyRegistrationResponse(
        companyId,
        membershipId,
        role.name,
        documentStatus.name,
        positionId,
        positionName,
        representative,
        verificationStatus.name,
        registrationMode.name,
    )
