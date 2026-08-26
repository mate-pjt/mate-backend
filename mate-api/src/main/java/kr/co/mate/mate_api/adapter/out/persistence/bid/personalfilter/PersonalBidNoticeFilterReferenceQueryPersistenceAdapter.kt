package kr.co.mate.mate_api.adapter.out.persistence.bid.personalfilter

import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterReferenceQueryPort
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 개인 필터에 입력된 지역·업종 코드 중 현재 선택 가능한 코드만 조회한다. */
@Repository
class PersonalBidNoticeFilterReferenceQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : PersonalBidNoticeFilterReferenceQueryPort {
    /** 요청한 코드와 일치하는 활성 지역 코드 집합을 반환한다. */
    override fun findActiveRegionCodes(codes: Set<String>): Set<String> {
        if (codes.isEmpty()) return emptySet()
        return dsl
            .select(REGIONS.CODE)
            .from(REGIONS)
            .where(REGIONS.CODE.`in`(codes))
            .and(REGIONS.IS_ACTIVE.isTrue)
            .and(REGIONS.DELETED_AT.isNull)
            .fetchSet(REGIONS.CODE)
            .filterNotNull()
            .toSet()
    }

    /** 요청한 코드와 일치하는 활성 업종 코드 집합을 반환한다. */
    override fun findActiveIndustryCodes(codes: Set<String>): Set<String> {
        if (codes.isEmpty()) return emptySet()
        return dsl
            .select(INDUSTRIES.CODE)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .fetchSet(INDUSTRIES.CODE)
            .filterNotNull()
            .toSet()
    }
}
