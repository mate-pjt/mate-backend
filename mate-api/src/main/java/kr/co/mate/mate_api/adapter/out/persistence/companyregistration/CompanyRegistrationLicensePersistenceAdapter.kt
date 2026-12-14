package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationLicenseWritePort
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 회사 등록과 같은 트랜잭션에서 평가액 없는 대표 면허 답변만 기록한다. */
@Repository
class CompanyRegistrationLicensePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyRegistrationLicenseWritePort {
    override fun save(
        companyId: Long,
        representativeLicense: Boolean,
    ): Boolean =
        dsl
            .update(COMPANIES)
            .set(COMPANIES.REGISTRATION_REPRESENTATIVE_LICENSE, representativeLicense)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .execute() == 1
}
