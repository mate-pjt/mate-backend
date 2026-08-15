package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import org.jooq.Condition
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/** 공개 조회와 관리자 업종 조건이 동일한 최신 직접·snapshot 집합을 사용하게 한다. */
@Component
class BidNoticeFinalIndustryConditionBuilder {
    fun codeExists(industryCodes: Set<String>): Condition = activeIndexCodeExists(industryCodes).or(normalizedCodeExists(industryCodes))

    fun keywordExists(keyword: String): Condition {
        val escaped = keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        val pattern = "%$escaped%"
        val groups = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("industry_keyword_groups")
        val latest = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("industry_keyword_latest_groups")
        val requirements = BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.`as`("industry_keyword_requirements")
        val allowed = BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.`as`("industry_keyword_allowed")
        val snapshots = BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.`as`("industry_keyword_snapshots")
        return DSL
            .exists(
                DSL
                    .selectOne()
                    .from(groups)
                    .join(requirements)
                    .on(requirements.GROUP_ID.eq(groups.ID))
                    .leftJoin(allowed)
                    .on(allowed.REQUIREMENT_ID.eq(requirements.ID).and(allowed.DELETED_AT.isNull))
                    .leftJoin(snapshots)
                    .on(snapshots.REQUIREMENT_ID.eq(requirements.ID).and(snapshots.DELETED_AT.isNull))
                    .where(groups.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                    .and(groups.DELETED_AT.isNull)
                    .and(requirements.DELETED_AT.isNull)
                    .and(
                        groups.SOURCE_PAYLOAD_ID.eq(
                            DSL
                                .select(DSL.max(latest.SOURCE_PAYLOAD_ID))
                                .from(latest)
                                .where(latest.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                                .and(latest.DELETED_AT.isNull),
                        ),
                    ).and(
                        requirements.RAW_LICENSE_NAME
                            .likeIgnoreCase(pattern, '!')
                            .or(requirements.PARSED_LICENSE_NAME.likeIgnoreCase(pattern, '!'))
                            .or(requirements.PARSED_LICENSE_CODE.likeIgnoreCase(pattern, '!'))
                            .or(allowed.RAW_INDUSTRY_NAME.likeIgnoreCase(pattern, '!'))
                            .or(allowed.PARSED_INDUSTRY_NAME.likeIgnoreCase(pattern, '!'))
                            .or(allowed.PARSED_INDUSTRY_CODE.likeIgnoreCase(pattern, '!'))
                            .or(snapshots.INDUSTRY_NAME.likeIgnoreCase(pattern, '!'))
                            .or(snapshots.INDUSTRY_CODE.likeIgnoreCase(pattern, '!')),
                    ),
            ).or(activeIndexKeywordExists(pattern))
    }

    private fun activeIndexCodeExists(codes: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_INDUSTRIES)
                .join(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(BID_NOTICE_INDUSTRIES.INDUSTRY_ID))
                .where(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.CODE.`in`(codes)),
        )

    private fun normalizedCodeExists(codes: Set<String>): Condition {
        val groups = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("industry_code_groups")
        val latest = BID_NOTICE_LICENSE_LIMIT_GROUPS.`as`("industry_code_latest_groups")
        val requirements = BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.`as`("industry_code_requirements")
        val allowed = BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.`as`("industry_code_allowed")
        val snapshots = BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.`as`("industry_code_snapshots")
        return DSL.exists(
            DSL
                .selectOne()
                .from(groups)
                .join(requirements)
                .on(requirements.GROUP_ID.eq(groups.ID))
                .leftJoin(allowed)
                .on(allowed.REQUIREMENT_ID.eq(requirements.ID).and(allowed.DELETED_AT.isNull))
                .leftJoin(snapshots)
                .on(snapshots.REQUIREMENT_ID.eq(requirements.ID).and(snapshots.DELETED_AT.isNull))
                .where(groups.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(groups.DELETED_AT.isNull)
                .and(requirements.DELETED_AT.isNull)
                .and(
                    groups.SOURCE_PAYLOAD_ID.eq(
                        DSL
                            .select(DSL.max(latest.SOURCE_PAYLOAD_ID))
                            .from(latest)
                            .where(latest.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                            .and(latest.DELETED_AT.isNull),
                    ),
                ).and(
                    requirements.PARSED_LICENSE_CODE
                        .`in`(codes)
                        .or(allowed.PARSED_INDUSTRY_CODE.`in`(codes))
                        .or(snapshots.INDUSTRY_CODE.`in`(codes)),
                ),
        )
    }

    private fun activeIndexKeywordExists(pattern: String): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(BID_NOTICE_INDUSTRIES)
                .join(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(BID_NOTICE_INDUSTRIES.INDUSTRY_ID))
                .where(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.CODE.likeIgnoreCase(pattern, '!').or(INDUSTRIES.NAME.likeIgnoreCase(pattern, '!'))),
        )
}
