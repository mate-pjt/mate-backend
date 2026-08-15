package kr.co.mate.mate_api.application.service.bid.adminnotice

import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 공고의 읽기 revision을 persistence 표현과 분리해 만든다. */
@Component
class AdminBidNoticeRevisionPolicy {
    fun create(
        bidNoticeId: Long,
        updatedAt: OffsetDateTime,
    ): String = "$bidNoticeId:${updatedAt.toInstant().toEpochMilli()}"
}
