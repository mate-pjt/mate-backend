package kr.co.mate.mate_api.domain.biddeadlinereminder

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 발송 당시 보존할 표시 문구와 공고 내부 이동 경로다. */
data class BidDeadlineReminderMessage(
    val title: String,
    val body: String,
    val actionPath: String,
) {
    companion object {
        /**
         * 지연 복구에도 남은 시간을 단정하지 않고 절대 마감과 기준 간격을 표시한다.
         * @param noticeId 알림에서 열 공고의 양수 식별자
         * @param noticeName 저장 당시 공고명
         * @param deadline DB가 확정한 절대 마감 시각
         * @param interval 전달 당시 표시 간격
         * @return Unicode 문자 경계를 지킨 제목·본문과 서버가 만든 내부 경로
         * @throws IllegalArgumentException 공고 ID가 양수가 아니면 호출 계약 위반
         */
        fun create(
            noticeId: Long,
            noticeName: String,
            deadline: OffsetDateTime,
            interval: BidDeadlineReminderInterval,
        ): BidDeadlineReminderMessage {
            require(noticeId > 0)
            val name = shorten(noticeName.map { if (it.isISOControl()) ' ' else it }.joinToString(""), 1000)
            val unit =
                when (interval.unit) {
                    BidDeadlineReminderUnit.DAY -> "일"
                    BidDeadlineReminderUnit.HOUR -> "시간"
                    BidDeadlineReminderUnit.MINUTE -> "분"
                }
            val absoluteDeadline = deadline.atZoneSameInstant(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            return BidDeadlineReminderMessage(
                shorten("입찰 마감 사전 안내: $name", 300),
                shorten("$name\n입찰 마감: $absoluteDeadline\n알림 기준: ${interval.value}$unit 전", 5000),
                "/bid-notices/$noticeId",
            )
        }

        /** PostgreSQL 문자 길이에 맞추고 하나의 문자를 이루는 UTF-16 쌍의 중간을 자르지 않는다. */
        private fun shorten(
            value: String,
            maxCodePoints: Int,
        ): String = value.substring(0, value.offsetByCodePoints(0, minOf(value.codePointCount(0, value.length), maxCodePoints)))
    }
}
