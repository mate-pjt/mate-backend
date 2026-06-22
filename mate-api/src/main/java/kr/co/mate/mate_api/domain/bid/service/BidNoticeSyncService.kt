package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeRepository
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeUpsertCommand
import kr.co.mate.mate_api.domain.bid.usecase.BidNoticeSyncUseCase
import kr.co.mate.mate_api.domain.bid.vo.Money
import kr.co.mate.mate_api.global.client.nara.NaraMarketClient
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.util.StringUtils
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Service
class BidNoticeSyncService(
    private val naraMarketClient: NaraMarketClient,
    private val bidNoticeRepository: BidNoticeRepository,
) : BidNoticeSyncUseCase {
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

            val upsertResult = bidNoticeRepository.upsertAll(dtos.map { it.toUpsertCommand() })

            savedCount += upsertResult.insertedCount
            updatedCount += upsertResult.updatedCount

            pageNo++
        }

        AppLog.info(log, "BID_SYNC_END", "bid notice sync completed. saved=$savedCount updated=$updatedCount pages=${pageNo - 1}")
    }

    private fun NaraBidNoticeDto.toUpsertCommand(): BidNoticeUpsertCommand =
        BidNoticeUpsertCommand(
            bidNtceNo = bidNtceNo ?: "",
            bidNtceOrd = bidNtceOrd ?: "",
            noticeName = bidNtceNm ?: "",
            bidType = BidType.CONSTRUCTION,
            status = BidNoticeStatus.NORMAL,
            bidBeginDate = parseDate(bidBeginDt),
            bidEndDate = parseDate(bidClseDt),
            openDate = parseDate(opengDt),
            orderAgencyName = ntceInsttNm ?: "",
            demandAgencyName = dminsttNm ?: "",
            orderingRegionName = if (rgnDutyJntcontrctYn != null) "기타(API 추가조회 필요)" else null,
            budgetAmount = if (asignBdgtAmt != null) Money.wons(asignBdgtAmt) else Money.ZERO,
            estimatedPrice = if (presmptPrce != null) Money.wons(presmptPrce) else Money.ZERO,
            isLocalRestricted = "Y" == bidPrtcptLmtYn,
            isPqRequired = "Y" == pqEvalYn,
            isJointVentureMandatory = "Y" == rgnDutyJntcontrctYn,
            isDetailedBid = "Y" == dtlsBidYn,
            bidMethod = bidMethdNm ?: "",
        )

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
