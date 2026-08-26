package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import org.jooq.Condition
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 공개·관리자 업종 필터를 마지막 정상 수집에서 공식 게시된 업종 목록에만 적용한다. */
@Component
class BidNoticeFinalIndustryConditionBuilder {
    /** 공식 업종 목록에 요청 코드 중 하나가 있는 공고만 찾는 조건을 만든다. */
    fun codeExists(industryCodes: Set<String>): Condition =
        currentItemExists(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE.`in`(industryCodes))

    /** 선택 업종으로 참가할 수 있거나 업종 제한이 없는 공고 조건을 만든다. */
    fun eligibleFor(industryCodes: Set<String>): Condition = unrestricted().or(codeExists(industryCodes))

    /** SQL wildcard 문자를 일반 문자로 취급해 공식 업종 코드나 이름에서 검색하는 조건을 만든다. */
    fun keywordExists(keyword: String): Condition {
        val escaped = keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        val pattern = "%$escaped%"
        return currentItemExists(
            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE
                .likeIgnoreCase(pattern, '!')
                .or(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME.likeIgnoreCase(pattern, '!')),
        )
    }

    /** 업종 제한으로 공식 게시되었고 표시할 업종이 한 건 이상인 공고 조건을 만든다. */
    fun itemExists(): Condition = currentItemExists(DSL.trueCondition())

    private fun currentItemExists(itemCondition: Condition): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                .join(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
                .on(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.eq(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID))
                .where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.HAS_ROWS.name))
                .and(itemCondition),
        )

    /** 마지막 정상 수집 결과가 업종 제한 없음으로 발행된 공고인지 확인한다. */
    private fun unrestricted(): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                .where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq(BidNoticeEnrichmentStatus.NO_ROWS.name)),
        )
}
