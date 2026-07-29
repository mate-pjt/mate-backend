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
    /**
     * 나라장터 목록 API를 page 단위로 끝까지 읽고, 각 page의 공고를 `bid_notices`에 upsert한다.
     *
     * 외부 API 호출은 transaction 밖에서 수행하고, 실제 DB write transaction은 persistence port의
     * page 단위 upsert가 소유한다. 빈 page를 받으면 더 이상 가져올 공고가 없다고 보고 동기화를 종료한다.
     */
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

            val upsertResult =
                bidNoticePersistencePort.upsertAll(
                    notices
                        .map { it.toUpsertCommand() }
                        .consolidateBySourceVersion(),
                )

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
