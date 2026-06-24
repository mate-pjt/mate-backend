package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeSyncUseCase
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.nara.NaraMarketPort
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Service
class BidNoticeSyncService(
    private val naraMarketPort: NaraMarketPort,
    private val bidNoticePersistencePort: BidNoticePersistencePort,
) : BidNoticeSyncUseCase {
    override fun syncNotices(
        from: LocalDateTime,
        to: LocalDateTime,
    ) {
        val inqryBgnDt = from.format(QUERY_DATE_FORMATTER)
        val inqryEndDt = to.format(QUERY_DATE_FORMATTER)

        AppLog.info(log, "BID_SYNC_START", "bid notice sync started. from=$inqryBgnDt to=$inqryEndDt")

        var pageNo = 1
        var savedCount = 0
        var updatedCount = 0
        var hasMoreData = true

        while (hasMoreData) {
            val notices = naraMarketPort.getBidNotices("1", inqryBgnDt, inqryEndDt, pageNo)

            if (notices.isEmpty()) {
                hasMoreData = false
                continue
            }

            val upsertResult = bidNoticePersistencePort.upsertAll(notices.map { it.toUpsertCommand() })

            savedCount += upsertResult.insertedCount
            updatedCount += upsertResult.updatedCount

            pageNo++
        }

        AppLog.info(log, "BID_SYNC_END", "bid notice sync completed. saved=$savedCount updated=$updatedCount pages=${pageNo - 1}")
    }

    companion object {
        private val log = LoggerFactory.getLogger(BidNoticeSyncService::class.java)
        private val QUERY_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmm")
    }
}
