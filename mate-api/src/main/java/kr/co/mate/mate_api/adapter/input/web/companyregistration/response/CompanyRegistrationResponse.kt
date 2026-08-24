package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredCompanyResult

/** 신규 회사와 최초 ADMIN membership의 공개 식별자만 반환하는 등록 응답이다. */
data class CompanyRegistrationResponse(
    val companyId: Long,
    val membershipId: Long,
    val role: String,
    val documentStatus: String,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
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
    )
