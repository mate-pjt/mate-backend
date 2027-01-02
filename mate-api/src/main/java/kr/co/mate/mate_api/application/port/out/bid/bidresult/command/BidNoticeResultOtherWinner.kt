package kr.co.mate.mate_api.application.port.out.bid.bidresult.command

import java.math.BigDecimal
import java.time.LocalDate

/** 같은 분류에서 대표 낙찰자와 함께 낙찰된 업체다. */
data class BidNoticeResultOtherWinner(
    val name: String,
    val businessNo: String,
    val ceoName: String?,
    val address: String?,
    val phone: String?,
    val successfulBidAmount: BigDecimal?,
    val successfulBidRate: BigDecimal?,
    val successfulBidDate: LocalDate?,
)
