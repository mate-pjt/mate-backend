package kr.co.mate.mate_api.application.port.out.bid.collectionrun.command

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey

/**
 * 수집 실행에서 발견된 공고들을 기록할 때 persistence adapter로 넘기는 값이다.
 */
data class NaraCollectionRunNoticeRecordCommand(
    val collectionRunId: Long,
    val sourcePayloadId: Long,
    val noticeKeys: List<BidNoticeSourceKey>,
)
