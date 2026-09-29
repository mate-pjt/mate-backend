package kr.co.mate.mate_api.adapter.out.mail.transport

/** 외부 서버의 접수 근거다. UNKNOWN은 미접수를 뜻하지 않으며 자동 재제출 근거로 쓸 수 없다. */
enum class MailSubmissionOutcome {
    ACCEPTED,
    TEMPORARY_NOT_ACCEPTED,
    PERMANENT_NOT_ACCEPTED,
    UNKNOWN,
}

/** 전송 경계가 공개할 수 있는 고정 실패 사유와 그 접수 의미다. 공급자의 원문은 저장하지 않는다. */
enum class MailSubmissionReason(
    val outcome: MailSubmissionOutcome,
) {
    SMTP_TEMPORARY_REJECTION(MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED),
    SMTP_PERMANENT_REJECTION(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED),
    SMTP_RESULT_UNKNOWN(MailSubmissionOutcome.UNKNOWN),
    SES_THROTTLED(MailSubmissionOutcome.TEMPORARY_NOT_ACCEPTED),
    SES_INPUT_REJECTED(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED),
    SES_ACCESS_DENIED(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED),
    SES_CONFIGURATION_REJECTED(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED),
    SES_SENDING_DISABLED(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED),
    SES_LIMIT_EXCEEDED(MailSubmissionOutcome.PERMANENT_NOT_ACCEPTED),
    SES_RESULT_UNKNOWN(MailSubmissionOutcome.UNKNOWN),
}

/** 외부 예외나 개인 정보를 포함하지 않는 접수 결과다. 성공만 사유가 없고 실패는 일치하는 사유를 요구한다. */
data class MailSubmissionResult(
    val outcome: MailSubmissionOutcome,
    val reason: MailSubmissionReason? = null,
    /** 실제 HTTP 응답에서 확인한 상태 코드. SMTP 또는 응답을 받지 못한 경우 null이다. */
    val httpStatus: Int? = null,
) {
    init {
        require(httpStatus == null || httpStatus in 100..599)
        require(if (outcome == MailSubmissionOutcome.ACCEPTED) reason == null else reason?.outcome == outcome)
    }

    /**
     * 반환값이 없는 기능별 port가 접수 실패를 기존 예외 처리 흐름에 전달하도록 변환한다.
     * @throws IllegalStateException 접수 성공이 아닌 경우. 고정 문구만 포함하고 외부 오류 cause는 포함하지 않는다.
     */
    fun requireAccepted() {
        check(outcome == MailSubmissionOutcome.ACCEPTED) { "Mail submission failed" }
    }
}
