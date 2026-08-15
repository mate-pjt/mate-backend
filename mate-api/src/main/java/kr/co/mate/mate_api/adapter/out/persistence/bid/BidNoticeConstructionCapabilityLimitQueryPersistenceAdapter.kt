package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReadModel
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_REFERENCE_MAPPINGS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL.field
import org.springframework.stereotype.Repository
import java.math.BigDecimal

/** 활성 공고와 current 시공능력 제한을 한 query snapshot에서 bounded 조회한다. */
@Repository
class BidNoticeConstructionCapabilityLimitQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeConstructionCapabilityLimitQueryPort {
    private val requiredAmountKrw: Field<BigDecimal> =
        field(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.REQUIRED_AMOUNT_KRW.qualifiedName, BigDecimal::class.java)

    override fun findByBidNoticeId(bidNoticeId: Long): BidNoticeConstructionCapabilityLimitReadModel? {
        val rows =
            dsl
                .select(
                    BID_NOTICES.ID,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.ID,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.GROUP_NO,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.SEQUENCE_NO,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_INDUSTRY_NAME,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_INDUSTRY_CODE,
                    requiredAmountKrw,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.MAPPING_STATUS,
                    INDUSTRIES.ID,
                    INDUSTRIES.CODE,
                    INDUSTRIES.NAME,
                    INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME,
                ).from(BID_NOTICES)
                .leftJoin(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS)
                .on(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.BID_NOTICE_ID.eq(BID_NOTICES.ID))
                .and(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.DELETED_AT.isNull)
                .leftJoin(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.MATCHED_INDUSTRY_ID))
                .leftJoin(INDUSTRY_REFERENCE_MAPPINGS)
                .on(INDUSTRY_REFERENCE_MAPPINGS.ID.eq(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.INDUSTRY_REFERENCE_MAPPING_ID))
                .where(BID_NOTICES.ID.eq(bidNoticeId))
                .and(BID_NOTICES.DELETED_AT.isNull)
                .orderBy(
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.GROUP_NO,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.SEQUENCE_NO,
                    BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.ID,
                ).limit(RESULT_LIMIT + 1)
                .fetch()
        if (rows.isEmpty()) return null

        val limitRows = rows.filter { it[BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.ID] != null }
        if (limitRows.size > RESULT_LIMIT) {
            persistenceError("공고별 시공능력 제한 current 행이 허용 범위를 초과했습니다. bidNoticeId=$bidNoticeId")
        }
        return BidNoticeConstructionCapabilityLimitReadModel(
            bidNoticeId = required(rows.first()[BID_NOTICES.ID], "시공능력 제한 공고 ID가 없습니다."),
            limits = limitRows.map(::toItem),
        )
    }

    private fun toItem(record: Record): BidNoticeConstructionCapabilityLimitReadModel.Item =
        BidNoticeConstructionCapabilityLimitReadModel.Item(
            groupNo = required(record[BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.GROUP_NO], "시공능력 제한 그룹이 없습니다."),
            sequenceNo = required(record[BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.SEQUENCE_NO], "시공능력 제한 순번이 없습니다."),
            rawIndustryName =
                required(record[BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_INDUSTRY_NAME], "시공능력 제한 업종명이 없습니다."),
            rawIndustryCode =
                required(record[BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_INDUSTRY_CODE], "시공능력 제한 업종코드가 없습니다."),
            requiredAmountKrw =
                required(record[requiredAmountKrw], "시공능력 제한 금액이 없습니다."),
            mappingStatus = mappingStatus(record[BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.MAPPING_STATUS]),
            matchedIndustryId = record[INDUSTRIES.ID],
            matchedIndustryCode = record[INDUSTRIES.CODE],
            matchedIndustryName = record[INDUSTRIES.NAME],
            displaySubcategoryName = record[INDUSTRY_REFERENCE_MAPPINGS.DISPLAY_SUBCATEGORY_NAME],
        )

    private fun mappingStatus(value: String?): BidNoticeConstructionCapabilityLimitMappingStatus =
        try {
            BidNoticeConstructionCapabilityLimitMappingStatus.valueOf(required(value, "시공능력 제한 mapping 상태가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("시공능력 제한 mapping 상태가 올바르지 않습니다.")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val RESULT_LIMIT = 100
    }
}
