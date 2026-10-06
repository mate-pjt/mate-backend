package kr.co.mate.mate_api.global.config.runtime

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.mail.autoconfigure.MailProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Import

@ExtendWith(OutputCaptureExtension::class)
class RuntimeBindingSafetyTest {
    @ParameterizedTest
    @ValueSource(strings = ["base-url", "username", "password"])
    fun `missing active Airflow setting never exposes account or password in failure or logs`(
        missing: String,
        output: CapturedOutput,
    ) {
        SsmConfigDataTestSupport("prod").use { fixture ->
            fixture.values["mate.api.airflow.base-url"] = "https://airflow.test.invalid"
            fixture.values["mate.api.airflow.username"] = "SECRET-AIRFLOW-USER"
            fixture.values["mate.api.airflow.password"] = "SECRET-AIRFLOW-PASSWORD"
            fixture.values.remove("mate.api.airflow.$missing")
            assertThatThrownBy { fixture.run(BindingProbeConfiguration::class.java).close() }
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(
                        it.stackTraceToString(),
                    ).doesNotContain("SECRET-AIRFLOW-USER", "SECRET-AIRFLOW-PASSWORD", "https://airflow.test.invalid")
                }
            assertThat(output.all).doesNotContain("SECRET-AIRFLOW-USER", "SECRET-AIRFLOW-PASSWORD", "https://airflow.test.invalid")
        }
    }

    @Test
    fun `invalid real Airflow duration does not leak value through Binder cause or FailureAnalyzer`(output: CapturedOutput) {
        SsmConfigDataTestSupport().use { fixture ->
            fixture.values["mate.api.airflow.connect-timeout"] = "SECRET-INVALID-DURATION"
            assertThatThrownBy { fixture.run(BindingProbeConfiguration::class.java).close() }
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-INVALID-DURATION")
                }
            assertThat(output.all).doesNotContain("SECRET-INVALID-DURATION")
            assertThat(output.all).contains("런타임 설정 바인딩 오류", "mate.api.airflow")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["spring.mail.jndiName", "spring.mail.jndi_name", "spring.mail.user-name", "spring.mail.pass-word"])
    fun `MailProperties relaxed aliases cannot bypass non production mail guard`(key: String) {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy {
                fixture.run(BindingProbeConfiguration::class.java, listOf("$key=SECRET-MAIL-ALIAS")).close()
            }.isInstanceOfSatisfying(Throwable::class.java) {
                assertThat(it.stackTraceToString()).doesNotContain("SECRET-MAIL-ALIAS")
            }
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import(RuntimeConfigurationBindingSafety::class)
    @EnableConfigurationProperties(AirflowProperties::class, MailProperties::class)
    class BindingProbeConfiguration
}
