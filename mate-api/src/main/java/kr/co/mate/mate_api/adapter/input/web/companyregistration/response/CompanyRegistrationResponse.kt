package kr.co.mate.mate_api.adapter.input.web.companyregistration.response

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisteredCompanyResult
import java.time.OffsetDateTime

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
    val conflict: RegisteredCompanyConflictResponse? = null,
)

/** 등록과 함께 시작된 회사 검토의 기준·대상·기한을 명시한다. */
data class RegisteredCompanyConflictResponse(
    val caseId: Long,
    val type: String,
    val status: String,
    val verifiedCompanyId: Long,
    val sourceCompanyId: Long,
    val revision: Long,
    val decisionDueAt: OffsetDateTime?,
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
        conflict?.let {
            RegisteredCompanyConflictResponse(
                caseId = it.caseId,
                type = it.type.name,
                status = it.status.name,
                verifiedCompanyId = it.verifiedCompanyId,
                sourceCompanyId = it.sourceCompanyId,
                revision = it.revision,
                decisionDueAt = it.decisionDueAt,
            )
        },
    )
