package kr.co.mate.mate_api.application.port.out.bid.baseamount.command

import java.time.OffsetDateTime

/** NOTICE scope 공식 값 snapshot과 출처를 조건부 저장하는 명령이다. */
data class BidNoticeBaseAmountOfficialValueSaveCommand(
    val bidNoticeId: Long,
    val sourcePayloadId: Long,
    val snapshot: BidNoticeBaseAmountSnapshot,
    val savedAt: OffsetDateTime,
)
