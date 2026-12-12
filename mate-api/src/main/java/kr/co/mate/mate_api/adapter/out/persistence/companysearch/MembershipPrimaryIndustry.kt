package kr.co.mate.mate_api.adapter.out.persistence.companysearch

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import org.jooq.impl.DSL

/** 신청 준비와 신청 내역에서 회사 기본 정보와 같은 현재 대표 업종을 조회한다. 유효한 선택이 없어도 회사 행은 남긴다. */
internal val membershipPrimaryIndustryName =
    DSL
        .select(INDUSTRIES.NAME)
        .from(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
        .join(COMPANY_INDUSTRIES)
        .on(COMPANY_INDUSTRIES.ID.eq(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID))
        .and(COMPANY_INDUSTRIES.COMPANY_ID.eq(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID))
        .join(INDUSTRIES)
        .on(INDUSTRIES.ID.eq(COMPANY_INDUSTRIES.INDUSTRY_ID))
        .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(COMPANIES.ID))
        .and(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS.eq(CompanyIndustryRepresentativeStatus.SELECTED.name))
        .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
        .and(INDUSTRIES.CODE.isNotNull)
        .and(INDUSTRIES.IS_ACTIVE.isTrue)
        .and(INDUSTRIES.DELETED_AT.isNull)
        .asField<String>()
        .`as`("primary_industry_name")
