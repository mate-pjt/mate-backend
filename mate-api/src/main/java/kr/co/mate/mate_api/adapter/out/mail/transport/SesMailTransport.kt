package kr.co.mate.mate_api.adapter.out.mail.transport

import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.services.sesv2.SesV2Client
import software.amazon.awssdk.services.sesv2.model.Destination
import software.amazon.awssdk.services.sesv2.model.EmailContent
import software.amazon.awssdk.services.sesv2.model.RawMessage
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest

/** 확정된 MIME을 SES v2 Raw SendEmail에 제출한다. client/provider의 생성·종료는 Spring 설정이 소유한다. */
class SesMailTransport(
    private val client: SesV2Client,
    private val properties: SesMailProperties,
    private val classifier: SesOutcomeClassifier,
) : MailTransport {
    private val logger = LoggerFactory.getLogger(SesMailTransport::class.java)

    /** 요청에는 같은 단일 수신처와 원본 MIME을 넣고, 구조화된 결과만 남겨 SDK 오류 원문을 경계 밖으로 보내지 않는다. */
    override fun submit(message: PreparedMail): MailSubmissionResult {
        val result =
            try {
                val request =
                    SendEmailRequest
                        .builder()
                        .fromEmailAddress(message.from)
                        .destination(Destination.builder().toAddresses(message.recipient).build())
                        .configurationSetName(properties.configurationSetName)
                        .content(
                            EmailContent
                                .builder()
                                .raw(RawMessage.builder().data(SdkBytes.fromByteArray(message.copyMimeBytes())).build())
                                .build(),
                        ).build()
                // SDK와 이 transport 모두 재제출하지 않는다. MessageId가 있어야 정상 접수 근거로 사용한다.
                val response = client.sendEmail(request)
                val status = response.sdkHttpResponse()?.statusCode()?.takeIf { it in 100..599 }
                if (status == 200 && !response.messageId().isNullOrBlank()) {
                    MailSubmissionResult(MailSubmissionOutcome.ACCEPTED, httpStatus = status)
                } else {
                    MailSubmissionResult(MailSubmissionOutcome.UNKNOWN, MailSubmissionReason.SES_RESULT_UNKNOWN, status)
                }
            } catch (error: Exception) {
                classifier.classify(error)
            }
        if (result.reason != null) {
            AppLog.warn(
                logger,
                "MAIL_SUBMISSION_FAILED",
                "transport=SES outcome=${result.outcome} reason=${result.reason} status=${result.httpStatus ?: "NONE"}",
            )
        }
        return result
    }
}
