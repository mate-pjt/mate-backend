package kr.co.mate.mate_api.application.port.out.matchedbidemail

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import java.time.LocalDate

/** 한 번 시작 확정한 메일을 외부에 제출하는 경계다. 재호출 여부는 이 adapter가 결정하지 않는다. */
interface MatchedBidEmailMailPort {
    /**
     * @param payload 시작 transaction에서 고정한 수신처와 모든 표시 카드 및 서비스 원점
     * @param maxMimeBytes 전송 직전 실제 인코딩 MIME의 최대 byte 수. 초과 시 부분 발송하지 않는다.
     * @return 서버 접수 근거에 따른 결과. 일반 오류는 UNKNOWN이며 접수 성공은 수신함 도착 보장이 아니다.
     * 제출 허용 시 실제 외부 호출은 활성 DB transaction 밖에서 최대 한 번 수행한다. 크기·렌더링 실패 시 0회다.
     * 활성 transaction 또는 0 이하 크기 한도는 내부 호출 계약 위반 오류로 거부한다.
     */
    fun send(
        payload: MatchedBidEmailPayload,
        maxMimeBytes: Long,
    ): MatchedBidEmailMailResult
}

/** 저장 가능한 실패 사유만 열거한다. 외부 오류 문구·주소·본문은 받지 않으며 각 사유의 접수 의미는 고정한다. */
enum class MatchedBidEmailMailReason(
    val outcome: MatchedBidEmailSendOutcome,
) {
    MIME_TOO_LARGE(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    MIME_RENDERING_FAILED(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SMTP_TEMPORARY_REJECTION(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED),
    SMTP_PERMANENT_REJECTION(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SMTP_RESULT_UNKNOWN(MatchedBidEmailSendOutcome.UNKNOWN),
    SES_THROTTLED(MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED),
    SES_INPUT_REJECTED(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SES_ACCESS_DENIED(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SES_CONFIGURATION_REJECTED(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SES_SENDING_DISABLED(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SES_LIMIT_EXCEEDED(MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED),
    SES_RESULT_UNKNOWN(MatchedBidEmailSendOutcome.UNKNOWN),
}

/** 접수 판단과 안전한 원인 기록을 분리한다. 성공의 reason은 null이며 실패 사유와 outcome 불일치는 생성 시 거부한다. */
data class MatchedBidEmailMailResult(
    val outcome: MatchedBidEmailSendOutcome,
    val reason: MatchedBidEmailMailReason? =
        when (outcome) {
            MatchedBidEmailSendOutcome.ACCEPTED -> null
            MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED -> MatchedBidEmailMailReason.SMTP_TEMPORARY_REJECTION
            MatchedBidEmailSendOutcome.PERMANENT_NOT_ACCEPTED -> MatchedBidEmailMailReason.SMTP_PERMANENT_REJECTION
            MatchedBidEmailSendOutcome.UNKNOWN -> MatchedBidEmailMailReason.SMTP_RESULT_UNKNOWN
        },
) {
    init {
        require(if (outcome == MatchedBidEmailSendOutcome.ACCEPTED) reason == null else reason?.outcome == outcome)
    }
}

/** 목록과 같은 공고번호·차수와 참가 가능 지역이다. 지역을 아직 확인하지 못한 공고는 '-'로 표시한다. */
data class MatchedBidEmailListing(
    val noticeNumber: String,
    val region: String,
)

/** 실제 시도에 고정할 내용이다. 개인 필터를 다시 계산하지 않으며 진단 문자열에 개인정보를 노출하지 않는다. */
class MatchedBidEmailPayload(
    val recipient: Email,
    val from: Email,
    val origin: MatchedBidEmailOrigin,
    val cards: List<MatchedBidEmailCard>,
    /** 재시도 시각에 관계없이 추천을 준비한 회차의 한국 기준 발송일이다. */
    val deliveryDate: LocalDate,
    /** 발송 직전에 공개 상태를 확인한 공고 ID별 표시 정보다. */
    val listings: Map<Long, MatchedBidEmailListing> = emptyMap(),
) {
    init {
        require(Email.of(recipient.value) == recipient && Email.of(from.value) == from)
        require(cards.isNotEmpty() && cards.map { it.bidNoticeId }.distinct().size == cards.size)
    }
}
