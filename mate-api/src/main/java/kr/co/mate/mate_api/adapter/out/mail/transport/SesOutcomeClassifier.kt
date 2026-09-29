package kr.co.mate.mate_api.adapter.out.mail.transport

import software.amazon.awssdk.services.sesv2.model.SesV2Exception

/** SES의 구조화된 오류 코드와 HTTP 상태가 함께 확인된 경우에만 미접수로 판정한다. 오류 문구는 읽지 않는다. */
class SesOutcomeClassifier {
    /**
     * @param error 단일 SendEmail 호출에서 발생한 오류. SDK 원문·cause를 결과에 담지 않는다.
     * @return 명확한 거절의 제한된 사유 또는 UNKNOWN. timeout·5xx·알 수 없는 오류는 재발송 근거가 아니다.
     */
    fun classify(error: Exception): MailSubmissionResult {
        val ses = error as? SesV2Exception
        val status = ses?.statusCode()?.takeIf { it in 100..599 }
        val code = ses?.awsErrorDetails()?.errorCode()
        val reason =
            when (status to code) {
                // SES 작업별 429와 공통 400 제한 응답은 모두 명시적인 미접수 근거다.
                429 to "TooManyRequestsException",
                400 to "ThrottlingException",
                -> MailSubmissionReason.SES_THROTTLED
                400 to "BadRequestException",
                400 to "MessageRejected",
                400 to "ValidationError",
                400 to "MalformedHttpRequestException",
                413 to "RequestEntityTooLargeException",
                -> MailSubmissionReason.SES_INPUT_REJECTED
                403 to "AccessDeniedException",
                403 to "ExpiredTokenException",
                403 to "IncompleteSignature",
                403 to "UnrecognizedClientException",
                401 to "NotAuthorized",
                -> MailSubmissionReason.SES_ACCESS_DENIED
                400 to "MailFromDomainNotVerifiedException",
                404 to "NotFoundException",
                404 to "UnknownOperationException",
                403 to "OptInRequired",
                -> MailSubmissionReason.SES_CONFIGURATION_REJECTED
                400 to "AccountSuspendedException",
                400 to "SendingPausedException",
                -> MailSubmissionReason.SES_SENDING_DISABLED
                400 to "LimitExceededException" -> MailSubmissionReason.SES_LIMIT_EXCEEDED
                else -> MailSubmissionReason.SES_RESULT_UNKNOWN
            }
        return MailSubmissionResult(reason.outcome, reason, status)
    }
}
