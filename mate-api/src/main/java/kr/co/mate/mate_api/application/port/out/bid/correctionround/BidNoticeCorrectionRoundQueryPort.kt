package kr.co.mate.mate_api.application.port.out.bid.correctionround

import java.time.OffsetDateTime

/** 같은 원본 공고번호로 저장된 공개 차수 행을 저장소에서 읽는다. */
fun interface BidNoticeCorrectionRoundQueryPort {
    /**
     * 기준 공고와 원본 공고번호(bidNtceNo)가 같고, 사용자 공개 기록이 있으며 삭제되지 않은 공고 행을 모두 읽는다.
     *
     * @param bidNoticeId 원본 공고번호를 꺼낼 기준 공고 ID
     * @return 정렬하지 않은 공개 차수 행. 기준 공고가 없으면 빈 목록
     */
    fun findPublicRounds(bidNoticeId: Long): List<BidNoticeCorrectionRoundReadModel>
}

/** 저장소에서 읽은 공개 차수 한 행이다. 시각은 저장된 시각 그대로다. */
data class BidNoticeCorrectionRoundReadModel(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeChangedAt: OffsetDateTime?,
    val changeReason: String?,
    val noticePublishedAt: OffsetDateTime?,
)
