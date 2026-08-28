package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyContactInformationStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyContactInformationUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyContactInformationPersistenceCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 회사 공식 정보와 업종을 건드리지 않고 운영 전화번호만 갱신한다. */
@Repository
class CompanyContactInformationUpdatePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyContactInformationUpdatePort {
    /** active 회사의 phone과 updated_at만 변경하고 DB 반환값을 전달한다. */
    override fun update(command: UpdateCompanyContactInformationPersistenceCommand): CompanyContactInformationStoredValue? =
        dsl
            .update(COMPANIES)
            .set(COMPANIES.PHONE, command.telephoneNumber)
            .set(COMPANIES.UPDATED_AT, command.changedAt)
            .where(COMPANIES.ID.eq(command.companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .returning(COMPANIES.PHONE, COMPANIES.UPDATED_AT)
            .fetchOne()
            ?.let { record ->
                CompanyContactInformationStoredValue(
                    telephoneNumber = record[COMPANIES.PHONE],
                    updatedAt = record[COMPANIES.UPDATED_AT] ?: persistenceError(),
                )
            }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "회사 연락처 수정 시각이 없습니다.")
}
