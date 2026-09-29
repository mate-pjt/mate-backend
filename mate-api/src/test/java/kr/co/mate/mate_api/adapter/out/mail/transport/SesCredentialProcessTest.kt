package kr.co.mate.mate_api.adapter.out.mail.transport

import kr.co.mate.mate_api.global.config.SesMailConfiguration
import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.profiles.ProfileFile
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

@Timeout(20)
@ExtendWith(OutputCaptureExtension::class)
class SesCredentialProcessTest {
    @TempDir
    lateinit var directory: Path

    private val mail =
        MimeMailComposer(Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneOffset.UTC))
            .compose("sender@example.invalid", "recipient@example.invalid", "합성 제목", "SECRET-MIME")

    @Test
    @DisplayName("같은 SES client가 credential_process의 만료 전 갱신으로 다음 요청을 새 임시 자격 증명으로 서명한다")
    fun submit_refreshWindow_signsNextRequestWithRefreshedCredentials(output: CapturedOutput) {
        val marker = directory.resolve("first-issued")
        // SDK 2.49.6 process provider의 기본 갱신 구간은 만료 전 15초다. 10초 토큰으로 sleep 없이 갱신을 유발한다.
        val first = credentialsJson("A", Instant.now().plusSeconds(10))
        val second = credentialsJson("B", Instant.now().plusSeconds(3600))
        val script =
            """
            #!/bin/sh
            if [ ! -f ${shellQuote(marker.toString())} ]; then
              : > ${shellQuote(marker.toString())}
              printf '%s' ${shellQuote(first)}
            else
              printf '%s' ${shellQuote(second)}
            fi
            """.trimIndent()
        withTransport(script) { transport, server ->
            assertThat(transport.submit(mail).outcome).isEqualTo(MailSubmissionOutcome.ACCEPTED)
            val firstRequest = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertThat(firstRequest.getHeader("Authorization")).contains("Credential=SYNTHETIC-A/")
            assertThat(firstRequest.getHeader("X-Amz-Security-Token")).isEqualTo("SECRET-SESSION-A")

            assertThat(transport.submit(mail).outcome).isEqualTo(MailSubmissionOutcome.ACCEPTED)
            val secondRequest = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertThat(secondRequest.getHeader("Authorization")).contains("Credential=SYNTHETIC-B/")
            assertThat(secondRequest.getHeader("X-Amz-Security-Token")).isEqualTo("SECRET-SESSION-B")
            assertThat(server.requestCount).isEqualTo(2)
        }
        assertNoSecrets(output)
    }

    @ParameterizedTest
    @ValueSource(strings = ["exit", "invalid-json", "invalid-version"])
    @DisplayName("합성 helper 실행·출력 오류는 HTTP 제출 없이 UNKNOWN이 되고 로그와 예외에 원문이 남지 않는다")
    fun submit_processFails_returnsSafeUnknownWithoutHttp(
        mode: String,
        output: CapturedOutput,
    ) {
        val script =
            when (mode) {
                "exit" -> "printf '%s' 'SECRET-PROCESS-STDOUT'; printf '%s' 'SECRET-PROCESS-STDERR' >&2; exit 1"
                "invalid-json" -> "printf '%s' 'SECRET-PROCESS-STDOUT'"
                else -> "printf '%s' '{\"Version\":\"SECRET-PROCESS-STDOUT\"}'"
            }
        withTransport(script) { transport, server ->
            val result = transport.submit(mail)
            assertThat(result).isEqualTo(MailSubmissionResult(MailSubmissionOutcome.UNKNOWN, MailSubmissionReason.SES_RESULT_UNKNOWN))
            assertThat(server.requestCount).isZero()
            val failure = assertThrows<IllegalStateException> { result.requireAccepted() }
            assertThat(failure.message).isEqualTo("Mail submission failed")
            assertThat(failure.cause).isNull()
            assertThat(failure.suppressed).isEmpty()
        }
        assertNoSecrets(output)
    }

    private fun withTransport(
        script: String,
        check: (SesMailTransport, MockWebServer) -> Unit,
    ) {
        val helper = Files.writeString(directory.resolve("credentials.sh"), script)
        val profile =
            ProfileFile
                .builder()
                .type(ProfileFile.Type.CONFIGURATION)
                .content("[profile synthetic]\ncredential_process = /bin/sh ${shellQuote(helper.toString())}\n".byteInputStream())
                .build()
        // 기본 AWS 체인·실제 ~/.aws 파일은 사용하지 않고 운영 기본 체인 안의 동일 profile/process 구현을 직접 검사한다.
        val credentials =
            ProfileCredentialsProvider
                .builder()
                .profileFile(profile)
                .profileName("synthetic")
                .build()
        credentials.use { provider ->
            MockWebServer().use { server ->
                server.start(InetAddress.getLoopbackAddress(), 0)
                repeat(2) { server.enqueue(MockResponse().setBody("""{"MessageId":"synthetic-message"}""")) }
                val properties = SesMailProperties("ap-northeast-2", "synthetic-mail")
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
                builder.build().use { client -> check(SesMailTransport(client, properties, SesOutcomeClassifier()), server) }
            }
        }
    }

    private fun credentialsJson(
        suffix: String,
        expiration: Instant,
    ): String =
        JsonMapper
            .builder()
            .build()
            .writeValueAsString(
                mapOf(
                    "Version" to 1,
                    "AccessKeyId" to "SYNTHETIC-$suffix",
                    "SecretAccessKey" to "SECRET-KEY-$suffix",
                    "SessionToken" to "SECRET-SESSION-$suffix",
                    "Expiration" to expiration.toString(),
                ),
            )

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

    private fun assertNoSecrets(output: CapturedOutput) {
        assertThat(output.all).doesNotContain(
            "SECRET-KEY-A",
            "SECRET-KEY-B",
            "SECRET-SESSION-A",
            "SECRET-SESSION-B",
            "SECRET-PROCESS-STDOUT",
            "SECRET-PROCESS-STDERR",
            "SECRET-MIME",
            "recipient@example.invalid",
        )
    }
}
