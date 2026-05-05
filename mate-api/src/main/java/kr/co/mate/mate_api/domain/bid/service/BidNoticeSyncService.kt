package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.BidNotice
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeBulkRepository
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeRepository
import kr.co.mate.mate_api.domain.bid.usecase.BidNoticeSyncUseCase
import kr.co.mate.mate_api.domain.bid.vo.Money
import kr.co.mate.mate_api.global.client.nara.NaraMarketClient
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.util.StringUtils
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Service
class BidNoticeSyncService(
    private val naraMarketClient: NaraMarketClient,
    private val bidNoticeRepository: BidNoticeRepository,
    private val bidNoticeBulkRepository: BidNoticeBulkRepository,
    private val transactionTemplate: TransactionTemplate,
) : BidNoticeSyncUseCase {
    private data class BidNoticeKey(
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    override fun syncNotices(
        from: LocalDateTime,
        to: LocalDateTime,
    ) {
        val inqryBgnDt = from.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"))
        val inqryEndDt = to.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm"))

        AppLog.info(log, "BID_SYNC_START", "bid notice sync started. from=$inqryBgnDt to=$inqryEndDt")

        var pageNo = 1
        var savedCount = 0
        var updatedCount = 0
        var hasMoreData = true

        while (hasMoreData) {
            val dtos = naraMarketClient.getBidNotices("1", inqryBgnDt, inqryEndDt, pageNo)

            if (dtos.isEmpty()) {
                hasMoreData = false
                continue
            }

            val counts =
                transactionTemplate.execute { status: org.springframework.transaction.TransactionStatus? ->
                    val bidNtceNos = dtos.mapNotNull { it.bidNtceNo }.distinct()
                    val bidNtceOrds = dtos.mapNotNull { it.bidNtceOrd }.distinct()
                    val existingNotices =
                        bidNoticeRepository
                            .findByBidNtceNoInAndBidNtceOrdIn(bidNtceNos, bidNtceOrds)
                            .associateBy { BidNoticeKey(it.bidNtceNo, it.bidNtceOrd) }

                    val newNotices = mutableListOf<BidNotice>()
                    var updated = 0

                    for (dto in dtos) {
                        val mappedNotice = mapToEntity(dto)
                        val existing = bidNoticeKeyOf(dto)?.let { existingNotices[it] }

                        if (existing != null) {
                            existing.update(mappedNotice)
                            updated++
                        } else {
                            newNotices.add(mappedNotice)
                        }
                    }

                    if (newNotices.isNotEmpty()) {
                        bidNoticeBulkRepository.bulkInsert(newNotices)
                    }

                    intArrayOf(newNotices.size, updated)
                }

            savedCount += counts[0]
            updatedCount += counts[1]

            pageNo++
        }

        AppLog.info(log, "BID_SYNC_END", "bid notice sync completed. saved=$savedCount updated=$updatedCount pages=${pageNo - 1}")
    }

    private fun mapToEntity(dto: NaraBidNoticeDto): BidNotice =
        BidNotice(
            bidNtceNo = dto.bidNtceNo ?: "",
            bidNtceOrd = dto.bidNtceOrd ?: "",
            noticeName = dto.bidNtceNm ?: "",
            bidType = BidType.CONSTRUCTION,
            status = BidNoticeStatus.NORMAL,
            bidBeginDate = parseDate(dto.bidBeginDt),
            bidEndDate = parseDate(dto.bidClseDt),
            openDate = parseDate(dto.opengDt),
            orderAgencyName = dto.ntceInsttNm ?: "",
            demandAgencyName = dto.dminsttNm ?: "",
            orderingRegionName = if (dto.rgnDutyJntcontrctYn != null) "기타(API 추가조회 필요)" else null,
            budgetAmount = if (dto.asignBdgtAmt != null) Money.wons(dto.asignBdgtAmt) else Money.ZERO,
            estimatedPrice = if (dto.presmptPrce != null) Money.wons(dto.presmptPrce) else Money.ZERO,
            isLocalRestricted = "Y" == dto.bidPrtcptLmtYn,
            isPqRequired = "Y" == dto.pqEvalYn,
            isJointVentureMandatory = "Y" == dto.rgnDutyJntcontrctYn,
            isDetailedBid = "Y" == dto.dtlsBidYn,
            bidMethod = dto.bidMethdNm ?: "",
        )

    private fun bidNoticeKeyOf(dto: NaraBidNoticeDto): BidNoticeKey? {
        val bidNtceNo = dto.bidNtceNo ?: return null
        val bidNtceOrd = dto.bidNtceOrd ?: return null
        return BidNoticeKey(bidNtceNo, bidNtceOrd)
    }

    private fun parseDate(dateStr: String?): LocalDateTime? {
        if (!StringUtils.hasText(dateStr)) {
            return null
        }
        return try {
            LocalDateTime.parse(dateStr, NARA_DATE_FORMATTER)
        } catch (e: Exception) {
            AppLog.warn(log, "BID_SYNC_DATE_PARSE_ERROR", "failed to parse bid notice date. value=$dateStr", e)
            null
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(BidNoticeSyncService::class.java)
        private val NARA_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
