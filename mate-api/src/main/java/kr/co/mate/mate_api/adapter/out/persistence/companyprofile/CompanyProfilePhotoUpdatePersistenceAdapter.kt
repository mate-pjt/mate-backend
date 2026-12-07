package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoUpdatePort
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 삭제되지 않은 회사의 프로필 사진 key(`logo_url`)와 수정 시각만 바꾼다. */
@Repository
class CompanyProfilePhotoUpdatePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfilePhotoUpdatePort {
    override fun replace(
        companyId: Long,
        storageKey: String,
        changedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(COMPANIES)
            .set(COMPANIES.LOGO_URL, storageKey)
            .set(COMPANIES.UPDATED_AT, changedAt)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .execute() == 1
}
