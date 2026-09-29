package kr.co.mate.mate_api.adapter.out.mail.transport

import kr.co.mate.mate_api.global.config.SesMailConfiguration
import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.profiles.ProfileFile
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.TimeUnit

@Timeout(15)
@ExtendWith(OutputCaptureExtension::class)
class SesMailTransportTest {
    private val properties =
        SesMailProperties(
            "ap-northeast-2",
            "synthetic-mail",
            apiCallTimeout = Duration.ofSeconds(3),
            apiCallAttemptTimeout = Duration.ofSeconds(2),
            connectionTimeout = Duration.ofMillis(500),
            connectionAcquisitionTimeout = Duration.ofMillis(300),
            socketTimeout = Duration.ofMillis(800),
        )
    private val credentials =
        StaticCredentialsProvider.create(AwsSessionCredentials.create("SYNTHETIC-ACCESS", "SYNTHETIC-SECRET", "SYNTHETIC-SESSION"))
    private val mail =
        MimeMailComposer(Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneOffset.UTC))
            .compose("sender@example.com", "recipient@example.com", "합성 제목", "SECRET-MIME-MARKER", "<p>합성 본문</p>")

    @Test
    @DisplayName("실제 SDK가 동일 MIME, 한 수신자, 발신 주소와 configuration set을 서명해 한 번 보낸다")
    fun submit_acceptedRawRequest_preservesEnvelopeAndBytes(output: CapturedOutput) {
        withTransport(MockResponse().setBody("""{"MessageId":"synthetic-message-id"}""")) { transport, server ->
            assertThat(transport.submit(mail)).isEqualTo(MailSubmissionResult(MailSubmissionOutcome.ACCEPTED, httpStatus = 200))
            assertThat(server.requestCount).isEqualTo(1)
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertThat(request.method).isEqualTo("POST")
            assertThat(request.path).isEqualTo("/v2/email/outbound-emails")
            assertThat(request.getHeader("Authorization")).contains("Credential=SYNTHETIC-ACCESS/", "/ap-northeast-2/ses/aws4_request")
            assertThat(request.getHeader("X-Amz-Security-Token")).isEqualTo("SYNTHETIC-SESSION")
            val body = JsonMapper.builder().build().readTree(request.body.readUtf8())
            assertThat(body["FromEmailAddress"].asString()).isEqualTo(mail.from)
            assertThat(body["Destination"]["ToAddresses"].size()).isEqualTo(1)
            assertThat(body["Destination"]["ToAddresses"][0].asString()).isEqualTo(mail.recipient)
            assertThat(body["Destination"].path("CcAddresses").isMissingNode).isTrue()
            assertThat(body["Destination"].path("BccAddresses").isMissingNode).isTrue()
            assertThat(body["ConfigurationSetName"].asString()).isEqualTo("synthetic-mail")
            assertThat(Base64.getDecoder().decode(body["Content"]["Raw"]["Data"].asString())).isEqualTo(mail.copyMimeBytes())
            assertThat(body["Content"].path("Simple").isMissingNode).isTrue()
        }
        assertNoSensitiveOutput(output)
    }

    @ParameterizedTest
    @CsvSource(
        "429,TooManyRequestsException,SES_THROTTLED",
        "400,ThrottlingException,SES_THROTTLED",
        "403,AccessDeniedException,SES_ACCESS_DENIED",
        "403,ExpiredTokenException,SES_ACCESS_DENIED",
        "403,UnrecognizedClientException,SES_ACCESS_DENIED",
        "401,NotAuthorized,SES_ACCESS_DENIED",
        "400,BadRequestException,SES_INPUT_REJECTED",
        "400,MessageRejected,SES_INPUT_REJECTED",
        "400,ValidationError,SES_INPUT_REJECTED",
        "413,RequestEntityTooLargeException,SES_INPUT_REJECTED",
        "400,MailFromDomainNotVerifiedException,SES_CONFIGURATION_REJECTED",
        "404,NotFoundException,SES_CONFIGURATION_REJECTED",
        "400,AccountSuspendedException,SES_SENDING_DISABLED",
        "400,SendingPausedException,SES_SENDING_DISABLED",
        "400,LimitExceededException,SES_LIMIT_EXCEEDED",
        "500,InternalFailure,SES_RESULT_UNKNOWN",
        "500,ThrottlingException,SES_RESULT_UNKNOWN",
        "503,ServiceUnavailable,SES_RESULT_UNKNOWN",
        "503,TooManyRequestsException,SES_RESULT_UNKNOWN",
        "429,UnrecognizedError,SES_RESULT_UNKNOWN",
        "400,UnrecognizedError,SES_RESULT_UNKNOWN",
        "403,UnrecognizedError,SES_RESULT_UNKNOWN",
        "408,RequestTimeoutException,SES_RESULT_UNKNOWN",
    )
    @DisplayName("명확한 SES 거절만 분류하고 외부 retry 설정에도 HTTP 재제출과 오류 원문 노출이 없다")
    fun submit_serviceError_classifiesWithoutResubmission(
        status: Int,
        code: String,
        reason: MailSubmissionReason,
        output: CapturedOutput,
    ) {
        val response =
            MockResponse()
                .setResponseCode(status)
                .setHeader("x-amzn-errortype", code)
                .setBody("""{"message":"SECRET-ERROR-MARKER","code":"$code"}""")
        withTransport(response) { transport, server ->
            val result = transport.submit(mail)
            assertThat(result).isEqualTo(MailSubmissionResult(reason.outcome, reason, status))
            assertThat(server.requestCount).isEqualTo(1)
            val failure = assertThrows<IllegalStateException> { result.requireAccepted() }
            assertThat(failure.cause).isNull()
            assertThat(failure.stackTraceToString()).doesNotContain("SECRET-ERROR-MARKER", "SECRET-MIME-MARKER", "recipient@example.com")
        }
        assertNoSensitiveOutput(output)
        assertThat(output.all).contains("transport=SES", "reason=$reason", "status=$status")
    }

    @ParameterizedTest
    @ValueSource(strings = ["{}", "{\"MessageId\":\"\"}", "{\"MessageId\":\" \"}"])
    @DisplayName("MessageId 없는 성공 응답은 접수로 확정하지 않고 재제출하지 않는다")
    fun submit_incompleteSuccess_preservesUnknown(body: String) {
        withTransport(MockResponse().setBody(body)) { transport, server ->
            assertThat(transport.submit(mail)).isEqualTo(
                MailSubmissionResult(MailSubmissionOutcome.UNKNOWN, MailSubmissionReason.SES_RESULT_UNKNOWN, 200),
            )
            assertThat(server.requestCount).isEqualTo(1)
        }
    }

    @ParameterizedTest
    @EnumSource(value = SocketPolicy::class, names = ["NO_RESPONSE", "DISCONNECT_AFTER_REQUEST"])
    @DisplayName("서버가 요청을 받은 뒤 응답이 없거나 연결이 끊겨도 SDK가 다시 제출하지 않는다")
    fun submit_responseLost_preservesUnknownWithoutRetry(policy: SocketPolicy) {
        withTransport(MockResponse().setSocketPolicy(policy)) { transport, server ->
            assertThat(transport.submit(mail)).isEqualTo(
                MailSubmissionResult(MailSubmissionOutcome.UNKNOWN, MailSubmissionReason.SES_RESULT_UNKNOWN),
            )
            assertThat(server.requestCount).isEqualTo(1)
        }
    }

    @Test
    @DisplayName("자격 증명 조회 실패는 HTTP 호출 없이 안전한 UNKNOWN으로 종료한다")
    fun submit_credentialsFail_hidesCauseWithoutHttp(output: CapturedOutput) {
        val failing =
            AwsCredentialsProvider { throw SdkClientException.create("SECRET-ERROR-MARKER", IllegalStateException("SECRET-CAUSE")) }
        withTransport(MockResponse(), failing) { transport, server ->
            assertThat(transport.submit(mail)).isEqualTo(
                MailSubmissionResult(MailSubmissionOutcome.UNKNOWN, MailSubmissionReason.SES_RESULT_UNKNOWN),
            )
            assertThat(server.requestCount).isZero()
        }
        assertNoSensitiveOutput(output)
    }

    private fun withTransport(
        response: MockResponse,
        provider: AwsCredentialsProvider = credentials,
        check: (SesMailTransport, MockWebServer) -> Unit,
    ) {
        MockWebServer().use { server ->
            server.start(InetAddress.getLoopbackAddress(), 0)
            server.enqueue(response)
            server.enqueue(MockResponse().setBody("""{"MessageId":"unexpected-retry"}"""))
            // SDK 설정 조회도 합성 profile만 사용한다. profile의 재시도 설정은 production client의 1회를 덮어쓰면 안 된다.
            val profile =
                ProfileFile
                    .builder()
                    .type(ProfileFile.Type.CONFIGURATION)
                    .content("[profile synthetic]\nretry_mode=adaptive\nmax_attempts=7\n".byteInputStream())
                    .build()
            val builder = SesMailConfiguration().clientBuilder(properties, provider)
            builder.endpointOverride(server.url("/").toUri())
            builder.overrideConfiguration(
                builder
                    .overrideConfiguration()
                    .toBuilder()
                    .defaultProfileFile(profile)
                    .defaultProfileName("synthetic")
                    .build(),
            )
            builder.build().use { client ->
                check(SesMailTransport(client, properties, SesOutcomeClassifier()), server)
            }
        }
    }

    private fun assertNoSensitiveOutput(output: CapturedOutput) {
        assertThat(output.all).doesNotContain(
            "SECRET-MIME-MARKER",
            "SECRET-ERROR-MARKER",
            "SECRET-CAUSE",
            "SYNTHETIC-SECRET",
            "SYNTHETIC-SESSION",
            "recipient@example.com",
        )
    }
}
