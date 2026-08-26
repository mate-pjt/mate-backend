package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.springframework.stereotype.Component

/** 기존 목록과 분류 행 목록이 함께 쓰는 공고 기본 조건을 만든다. */
@Component
class BidNoticeCommonConditionFactory {
    /** 삭제 여부, 검색어, 공고 유형과 계약방법 조건을 한 번만 조립한다. */
    fun condition(
        keyword: String?,
        bidTypes: Set<BidType>,
        contractMethods: Set<ContractMethod>,
    ): Condition {
        var condition = BID_NOTICES.DELETED_AT.isNull
        keyword?.trim()?.takeIf { it.isNotEmpty() }?.let { normalized ->
            condition =
                condition.and(
                    BID_NOTICES.NOTICE_NAME
                        .containsIgnoreCase(normalized)
                        .or(BID_NOTICES.ORDER_AGENCY_NAME.containsIgnoreCase(normalized))
                        .or(BID_NOTICES.DEMAND_AGENCY_NAME.containsIgnoreCase(normalized))
                        .or(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(normalized)),
                )
        }
        if (bidTypes.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.BID_TYPE.`in`(bidTypes.map { it.name }))
        }
        if (contractMethods.isNotEmpty()) {
            condition = condition.and(BID_NOTICES.CONTRACT_METHOD.`in`(contractMethods.map { it.name }))
        }
        return condition
    }
}
