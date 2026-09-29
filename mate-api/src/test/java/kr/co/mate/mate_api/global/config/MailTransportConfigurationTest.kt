package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.adapter.out.mail.companymembership.CompanyMembershipInvitationMailAdapter
import kr.co.mate.mate_api.adapter.out.mail.matchedbidemail.MatchedBidEmailMailAdapter
import kr.co.mate.mate_api.adapter.out.mail.matchedbidemail.MatchedBidEmailRenderer
import kr.co.mate.mate_api.adapter.out.mail.notificationemail.NotificationEmailVerificationMailAdapter
import kr.co.mate.mate_api.adapter.out.mail.transport.MailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.MimeMailComposer
import kr.co.mate.mate_api.adapter.out.mail.transport.SesMailTransport
import kr.co.mate.mate_api.adapter.out.mail.transport.SmtpMailTransport
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailVerificationMailPort
import kr.co.mate.mate_api.application.port.out.notificationemail.SendNotificationEmailVerificationMailCommand
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.CompanyMembershipInvitationMailProperties
import kr.co.mate.mate_api.global.config.properties.NotificationEmailProperties
import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import kr.co.mate.mate_api.global.config.runtime.SsmConfigDataTestSupport
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.parallel.Resources
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.mail.javamail.JavaMailSender
import software.amazon.awssdk.services.sesv2.SesV2Client
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

/** 실제 프로필 YAML·SSM 검증·메일 bean 구성을 함께 사용하고 AWS 경계만 합성 값과 loopback으로 격리한다. */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
@Timeout(30)
class MailTransportConfigurationTest {
    @TempDir
    lateinit var directory: Path

    private val previousProperties = mutableMapOf<String, String?>()
    private lateinit var ses: MockWebServer

    @BeforeEach
    fun isolateAwsSettings() {
        ses = MockWebServer()
        ses.start(InetAddress.getLoopbackAddress(), 0)
        val profile = Files.writeString(directory.resolve("synthetic-config"), "")
        mapOf(
            "aws.configFile" to profile.toString(),
            "aws.sharedCredentialsFile" to profile.toString(),
            "aws.profile" to "synthetic",
            "aws.accessKeyId" to "SYNTHETIC-ACCESS",
            "aws.secretAccessKey" to "SYNTHETIC-SECRET",
            "aws.sessionToken" to "SYNTHETIC-SESSION",
            "aws.endpointUrlSesV2" to ses.url("/").toString(),
            "aws.ignoreConfiguredEndpointUrls" to "false",
        ).forEach { (key, value) ->
            previousProperties[key] = System.getProperty(key)
            System.setProperty(key, value)
        }
    }

    @AfterEach
    fun restoreAwsSettings() {
        try {
            ses.shutdown()
        } finally {
            previousProperties.forEach { (key, value) ->
                if (value == null) System.clearProperty(key) else System.setProperty(key, value)
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun nonProduction_createsOnlySmtpAndAllFeaturePorts(profile: String) {
        SsmConfigDataTestSupport(profile).use { fixture ->
            fixture
                .run(
                    MailFeatureTestConfiguration::class.java,
                    environmentVariables = mapOf("MATE_TRUSTED_PROXY_CIDRS" to "10.10.0.0/24"),
                ).use { context ->
                    assertFeaturePorts(context)
                    assertThat(context.getBeansOfType(MailTransport::class.java).values)
                        .singleElement()
                        .isInstanceOf(SmtpMailTransport::class.java)
                    assertThat(context.getBeansOfType(JavaMailSender::class.java)).hasSize(1)
                    assertThat(context.getBeansOfType(SesV2Client::class.java)).isEmpty()
                    assertThat(context.containsBean("sesMailCredentialsProvider")).isFalse()
                    assertThat(context.getBeansOfType(SesMailProperties::class.java)).isEmpty()
                }
            if (profile == "test") assertThat(fixture.requests).isEmpty()
            assertThat(ses.requestCount).isZero()
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun prod_wiresAllFeaturePortsToSesWithoutSmtpFallback(legacySmtpSettings: Boolean) {
        SsmConfigDataTestSupport("prod").use { fixture ->
            if (legacySmtpSettings) {
                fixture.values.putAll(
                    mapOf(
                        "spring.mail.host" to "smtp.test.invalid",
                        "spring.mail.port" to "587",
                        "spring.mail.username" to "synthetic-user",
                        "spring.mail.password" to "synthetic-password",
                    ),
                )
            }
            ses.enqueue(MockResponse().setBody("""{"MessageId":"synthetic-message"}"""))
            fixture
                .run(
                    MailFeatureTestConfiguration::class.java,
                    environmentVariables = mapOf("MATE_TRUSTED_PROXY_CIDRS" to "10.10.0.0/24"),
                ).use { context ->
                    assertFeaturePorts(context)
                    assertThat(context.getBeansOfType(MailTransport::class.java).values)
                        .singleElement()
                        .isInstanceOf(SesMailTransport::class.java)
                    assertThat(context.getBeansOfType(JavaMailSender::class.java)).isEmpty()
                    assertThat(context.getBeansOfType(SmtpMailTransport::class.java)).isEmpty()
                    val client = context.getBean(SesV2Client::class.java)
                    // 호출 전에 실제 SDK의 목적지가 loopback인지 확인해 테스트 설정 오류도 외부 호출로 이어지지 않게 한다.
                    assertThat(client.serviceClientConfiguration().endpointOverride()).contains(ses.url("/").toUri())
                    context.getBean(NotificationEmailVerificationMailPort::class.java).send(
                        SendNotificationEmailVerificationMailCommand(Email.of("recipient@example.invalid"), "0172"),
                    )
                    val request = requireNotNull(ses.takeRequest(1, TimeUnit.SECONDS))
                    val body = JsonMapper.builder().build().readTree(request.body.readUtf8())
                    assertThat(request.path).isEqualTo("/v2/email/outbound-emails")
                    assertThat(request.getHeader("Authorization")).contains("Credential=SYNTHETIC-ACCESS/")
                    assertThat(body.get("FromEmailAddress").asString()).isEqualTo("notice@example.invalid")
                    assertThat(body.get("ConfigurationSetName").asString()).isEqualTo("synthetic-mail")
                    val rawMime =
                        body
                            .get("Content")
                            .get("Raw")
                            .get("Data")
                            .asString()
                    assertThat(rawMime).isNotBlank()
                    assertThat(ses.requestCount).isEqualTo(1)
                }
        }
    }

    private fun assertFeaturePorts(context: ConfigurableApplicationContext) {
        assertThat(context.getBeansOfType(NotificationEmailVerificationMailPort::class.java)).hasSize(1)
        assertThat(context.getBeansOfType(CompanyMembershipInvitationMailPort::class.java)).hasSize(1)
        assertThat(context.getBeansOfType(MatchedBidEmailMailPort::class.java)).hasSize(1)
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(
        ProfileHealthTestConfiguration::class,
        MailTransportConfiguration::class,
        SesMailConfiguration::class,
        NotificationEmailVerificationMailAdapter::class,
        CompanyMembershipInvitationMailAdapter::class,
        MatchedBidEmailMailAdapter::class,
        MatchedBidEmailRenderer::class,
        MimeMailComposer::class,
    )
    @EnableConfigurationProperties(
        NotificationEmailProperties::class,
        CompanyMembershipInvitationMailProperties::class,
        AuthenticationHttpProperties::class,
    )
    class MailFeatureTestConfiguration {
        @Bean
        fun clock(): Clock = Clock.fixed(Instant.parse("2026-09-29T00:00:00Z"), ZoneOffset.UTC)
    }
}
