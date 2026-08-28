package kr.co.mate.mate_api.application.port.input.companyprofile

import java.time.OffsetDateTime

/** 회사가 직접 관리하는 운영 연락처를 수정하는 입력 경계다. */
fun interface UpdateCompanyContactInformationUseCase {
    /** 편집 권한과 전화번호 입력을 확인한 뒤 회사 전화번호만 갱신한다. */
    fun update(command: UpdateCompanyContactInformationCommand): CompanyContactInformationUpdateResult
}

/** 권한 확인 뒤 정규화할 raw 전화번호와 요청 주체를 전달한다. */
data class UpdateCompanyContactInformationCommand(
    val accountId: Long,
    val companyId: Long,
    val rawTelephoneNumber: String?,
) {
    override fun toString(): String = "UpdateCompanyContactInformationCommand(accountId=$accountId, companyId=$companyId, value=[REDACTED])"
}

/** 회사 전화번호 갱신 후 공개할 저장값과 수정 시각이다. */
data class CompanyContactInformationUpdateResult(
    val telephoneNumber: String?,
    val updatedAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyContactInformationUpdateResult(value=[REDACTED], updatedAt=$updatedAt)"
}
