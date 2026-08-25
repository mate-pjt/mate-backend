package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredUnverifiedCompanyResult

data class UnverifiedCompanyRegistrationResponse(
    val companyId: Long,
    val membershipId: Long,
    val role: String,
    val verificationStatus: String,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
)

fun RegisteredUnverifiedCompanyResult.toResponse(): UnverifiedCompanyRegistrationResponse =
    UnverifiedCompanyRegistrationResponse(
        companyId,
        membershipId,
        role.name,
        verificationStatus.name,
        positionId,
        positionName,
        representative,
    )
