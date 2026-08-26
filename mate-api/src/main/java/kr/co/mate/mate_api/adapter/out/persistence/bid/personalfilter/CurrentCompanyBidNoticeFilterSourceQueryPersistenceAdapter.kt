package kr.co.mate.mate_api.adapter.out.persistence.bid.personalfilter

import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSourceQueryPort
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 회사의 현재 지역·업종·희망 금액을 개인 필터 생성에 필요한 형태로 조회한다. */
@Repository
class CurrentCompanyBidNoticeFilterSourceQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CurrentCompanyBidNoticeFilterSourceQueryPort {
    /** 삭제되지 않은 회사와 현재 사용 가능한 지역·업종만 조합해 반환한다. */
    override fun findActive(companyId: Long): CurrentCompanyBidNoticeFilterSource? {
        val company =
            dsl
                .select(COMPANIES.ID, REGIONS.CODE, COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE)
                .from(COMPANIES)
                .leftJoin(REGIONS)
                .on(REGIONS.ID.eq(COMPANIES.REGION_ID))
                .and(REGIONS.IS_ACTIVE.isTrue)
                .and(REGIONS.DELETED_AT.isNull)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .fetchOne()
                ?: return null
        val industryCodes =
            dsl
                .selectDistinct(INDUSTRIES.CODE)
                .from(COMPANY_INDUSTRIES)
                .join(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(COMPANY_INDUSTRIES.INDUSTRY_ID))
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.CODE.isNotNull)
                .orderBy(INDUSTRIES.CODE.asc())
                .fetchSet(INDUSTRIES.CODE)
                .filterNotNull()
                .toSet()
        return CurrentCompanyBidNoticeFilterSource(
            companyId = requireNotNull(company[COMPANIES.ID]),
            regionCode = company[REGIONS.CODE],
            industryCodes = industryCodes,
            preferredAmountRange = company[COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE]?.toPreference(),
        )
    }

    /** 저장된 회사 희망 금액 값이 계약에 없는 값이면 데이터 오류로 처리한다. */
    private fun String.toPreference(): PreferredBidNoticeAmountRange =
        try {
            PreferredBidNoticeAmountRange.valueOf(this)
        } catch (_: IllegalArgumentException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "회사 희망 공고 금액대 저장값이 올바르지 않습니다.")
        }
}
