package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.OffsetDateTime

/** 삭제되지 않은 회사의 전화번호와 수정 시각만 변경하는 persistence 경계다. */
fun interface CompanyContactInformationUpdatePort {
    /** 정규화된 전화번호를 저장하고 실제 DB 반환값을 돌려준다. */
    fun update(command: UpdateCompanyContactInformationPersistenceCommand): CompanyContactInformationStoredValue?
}

/** 회사 전화번호 단일 필드 갱신에 필요한 정규화 값과 시각이다. */
data class UpdateCompanyContactInformationPersistenceCommand(
    val companyId: Long,
    val telephoneNumber: String?,
    val changedAt: OffsetDateTime,
) {
    override fun toString(): String = "UpdateCompanyContactInformationPersistenceCommand(companyId=$companyId, value=[REDACTED])"
}

/** DB가 반환한 갱신 전화번호와 수정 시각이다. */
data class CompanyContactInformationStoredValue(
    val telephoneNumber: String?,
    val updatedAt: OffsetDateTime,
) {
    override fun toString(): String = "CompanyContactInformationStoredValue(value=[REDACTED], updatedAt=$updatedAt)"
}
