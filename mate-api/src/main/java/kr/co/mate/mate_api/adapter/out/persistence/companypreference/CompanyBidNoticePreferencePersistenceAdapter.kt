package kr.co.mate.mate_api.adapter.out.persistence.companypreference

import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferencePersistencePort
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferenceReadModel
import kr.co.mate.mate_api.application.port.out.companypreference.UpdateCompanyBidNoticePreferencePersistenceCommand
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record1
import org.springframework.stereotype.Repository

/** companies의 희망 입찰공고 금액대 단건 조회와 atomic update-returning을 구현한다. */
@Repository
class CompanyBidNoticePreferencePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyBidNoticePreferencePersistencePort {
    /** soft-delete되지 않은 회사 row와 nullable 설정을 함께 읽는다. */
    override fun findActive(companyId: Long): CompanyBidNoticePreferenceReadModel? =
        dsl
            .select(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .fetchOne()
            ?.toReadModel()

    /** 같은 값도 성공시키며 DB에 마지막으로 commit된 값을 반환한다. */
    override fun updateActive(command: UpdateCompanyBidNoticePreferencePersistenceCommand): CompanyBidNoticePreferenceReadModel? =
        dsl
            .update(COMPANIES)
            .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, command.preferredBidNoticeAmountRange.name)
            .set(COMPANIES.UPDATED_AT, command.updatedAt)
            .where(COMPANIES.ID.eq(command.companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .returningResult(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE)
            .fetchOne()
            ?.toReadModel()

    private fun Record1<String?>.toReadModel(): CompanyBidNoticePreferenceReadModel =
        CompanyBidNoticePreferenceReadModel(value1()?.toPreference())

    /** DB CHECK가 보장한 이름을 domain enum으로 복원하고 schema drift는 내부 오류로 격리한다. */
    private fun String.toPreference(): PreferredBidNoticeAmountRange =
        try {
            PreferredBidNoticeAmountRange.valueOf(this)
        } catch (_: IllegalArgumentException) {
            throw MateException(
                GlobalErrorCode.INTERNAL_SERVER_ERROR,
                "회사 희망 공고 금액대 저장값이 올바르지 않습니다.",
            )
        }
}
