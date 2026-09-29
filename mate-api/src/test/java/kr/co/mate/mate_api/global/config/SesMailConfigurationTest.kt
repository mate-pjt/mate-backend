package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.parallel.Resources
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.config.DestructionAwareBeanPostProcessor
import org.springframework.beans.factory.support.AbstractBeanDefinition
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.services.sesv2.SesV2Client
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class SesMailConfigurationTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    private val originals = mutableMapOf<String, String?>()

    @BeforeEach
    fun isolateProfiles() {
        val empty = Files.writeString(temporaryDirectory.resolve("empty-profile"), "")
        // SDK client 생성 중 설정 조회도 실제 AWS 파일에 닿지 않도록 두 profile 경로를 격리한다.
        mapOf("aws.configFile" to empty.toString(), "aws.sharedCredentialsFile" to empty.toString(), "aws.profile" to "synthetic")
            .forEach { (key, value) ->
                originals[key] = System.getProperty(key)
                System.setProperty(key, value)
            }
    }

    @AfterEach
    fun restoreProfiles() {
        originals.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    @DisplayName("dev와 test에서는 SES client와 자격 증명 공급자를 생성하지 않는다")
    fun configuration_nonProduction_createsNoSesBeans(profile: String) {
        ApplicationContextRunner()
            .withUserConfiguration(SesMailConfiguration::class.java)
            .withPropertyValues("spring.profiles.active=$profile")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(SesV2Client::class.java)
                assertThat(context).doesNotHaveBean(DefaultCredentialsProvider::class.java)
                assertThat(context).doesNotHaveBean(SesMailProperties::class.java)
            }
    }

    @Test
    @DisplayName("prod는 전용 자격 증명으로 singleton을 만들고 context 종료 때 client와 provider를 닫는다")
    fun configuration_production_ownsQualifiedSingletonLifetimes() {
        val destroyed = mutableListOf<String>()
        ApplicationContextRunner()
            .withUserConfiguration(SesMailConfiguration::class.java)
            .withBean("otherAwsCredentials", AwsCredentialsProvider::class.java, {
                StaticCredentialsProvider.create(AwsBasicCredentials.create("OTHER-SYNTHETIC", "OTHER-SECRET"))
            })
            .withInitializer { context ->
                context.beanFactory.addBeanPostProcessor(
                    object : DestructionAwareBeanPostProcessor {
                        override fun postProcessBeforeDestruction(
                            bean: Any,
                            beanName: String,
                        ) {
                            if (beanName in setOf("sesV2Client", "sesMailCredentialsProvider")) destroyed.add(beanName)
                        }
                    },
                )
            }.withPropertyValues(
                "spring.profiles.active=prod",
                "mate.mail.ses.region=ap-northeast-2",
                "mate.mail.ses.configuration-set-name=synthetic-mail",
            ).run { context ->
                assertThat(context).hasNotFailed()
                val client = context.getBean(SesV2Client::class.java)
                val provider = context.getBean("sesMailCredentialsProvider")
                assertThat(provider).isInstanceOf(DefaultCredentialsProvider::class.java)
                assertThat(client).isSameAs(context.getBean("sesV2Client"))
                assertThat(client.serviceClientConfiguration().credentialsProvider()).isSameAs(provider)
                listOf("sesV2Client", "sesMailCredentialsProvider").forEach { name ->
                    val definition = context.sourceApplicationContext.beanFactory.getBeanDefinition(name) as AbstractBeanDefinition
                    assertThat(definition.destroyMethodName).isEqualTo("close")
                }
                assertThat(context.getBean(SesMailProperties::class.java).configurationSetName).isEqualTo("synthetic-mail")
            }
        assertThat(destroyed).containsExactly("sesV2Client", "sesMailCredentialsProvider")
    }

    @ParameterizedTest
    @ValueSource(strings = ["region", "configuration-set-name"])
    @DisplayName("prod의 SES 필수 키 누락은 client 생성 전에 실패한다")
    fun configuration_missingRequiredKey_failsBeforeClient(missing: String) {
        val values =
            mapOf("region" to "ap-northeast-2", "configuration-set-name" to "synthetic-mail")
                .filterKeys { it != missing }
                .map { "mate.mail.ses.${it.key}=${it.value}" }
        ApplicationContextRunner()
            .withUserConfiguration(SesMailConfiguration::class.java)
            .withPropertyValues("spring.profiles.active=prod", *values.toTypedArray())
            .run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("기본 timeout과 양수·순서·HTTP 표현 한도를 검증한다")
    fun properties_timeoutBounds_rejectInvalidLimits() {
        val defaults = SesMailProperties("ap-northeast-2", "synthetic")
        assertThat(defaults.apiCallTimeout).isEqualTo(Duration.ofSeconds(10))
        assertThat(defaults.apiCallAttemptTimeout).isEqualTo(Duration.ofSeconds(8))
        assertThat(defaults.connectionTimeout).isEqualTo(Duration.ofSeconds(2))
        assertThat(defaults.connectionAcquisitionTimeout).isEqualTo(Duration.ofSeconds(1))
        assertThat(defaults.socketTimeout).isEqualTo(Duration.ofSeconds(5))
        assertThrows<IllegalArgumentException> { SesMailProperties(" ", "synthetic") }
        assertThrows<IllegalArgumentException> { SesMailProperties("ap-northeast-2", " ") }
        listOf(Duration.ZERO, Duration.ofMillis(-1), Duration.ofNanos(1), Duration.ofSeconds(Long.MAX_VALUE)).forEach { invalid ->
            assertThrows<IllegalArgumentException> { SesMailProperties("ap-northeast-2", "synthetic", connectionTimeout = invalid) }
        }
        assertThrows<IllegalArgumentException> {
            SesMailProperties("ap-northeast-2", "synthetic", apiCallTimeout = Duration.ofSeconds(7))
        }
        assertThrows<IllegalArgumentException> {
            SesMailProperties("ap-northeast-2", "synthetic", socketTimeout = Duration.ofSeconds(9))
        }
        assertThat(defaults.toString()).doesNotContain("ap-northeast-2", "synthetic")
    }
}
