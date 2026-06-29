package kr.co.mate.mate_api.application.port.out.bid.notice.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * `bid_notices` 목록 row를 application service로 넘기기 위한 read model이다.
 *
 * jOOQ generated record 대신 이 타입을 반환해 persistence 구현 세부사항을 adapter 밖으로 숨긴다.
 */
data class BidNoticeSummaryReadModel(
    val id: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val bidType: BidType,
    val status: BidNoticeStatus,
    val noticeAgencyName: String?,
    val demandAgencyName: String?,
    val bidBeginAt: LocalDateTime?,
    val bidCloseAt: LocalDateTime?,
    val openAt: LocalDateTime?,
    val budgetAmount: Money?,
    val estimatedPrice: Money?,
    val basePrice: Money?,
    val lowerBoundRate: BigDecimal?,
)
