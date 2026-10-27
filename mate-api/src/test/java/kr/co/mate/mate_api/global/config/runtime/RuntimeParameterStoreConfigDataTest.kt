package kr.co.mate.mate_api.global.config.runtime

import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension

@ExtendWith(OutputCaptureExtension::class)
class RuntimeParameterStoreConfigDataTest {
    @Test
    fun `generic SSM bootstrap binds Airflow service account without fixed token setting`() {
        SsmConfigDataTestSupport("prod").use { fixture ->
            fixture.values["mate.api.airflow.base-url"] = "https://airflow.test.invalid"
            fixture.values["mate.api.airflow.username"] = "synthetic-airflow-user"
            fixture.values["mate.api.airflow.password"] = "synthetic-airflow-password"
            fixture.run(RuntimeBindingSafetyTest.BindingProbeConfiguration::class.java).use { context ->
                val properties = context.getBean(AirflowProperties::class.java)
                assertThat(properties.enabled).isTrue()
                assertThat(properties.username).isEqualTo("synthetic-airflow-user")
                assertThat(properties.password).isEqualTo("synthetic-airflow-password")
                assertThat(context.environment.getProperty("mate.api.airflow.auth-token")).isNull()
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "prod"])
    fun `server config loads every SSM page without dropping classpath imports`(profile: String) {
        SsmConfigDataTestSupport(profile).use { fixture ->
            fixture.run().use { context ->
                val environment = context.environment
                assertThat(environment.getProperty("spring.datasource.password"))
                    .isEqualTo(fixture.values["spring.datasource.password"])
                assertThat(environment.getProperty("mate.internal-api.ingestion-token")).isEqualTo("operations-token")
                if (profile == "prod") {
                    listOf("host", "port", "username", "password", "properties.mail.smtp.connectiontimeout", "properties.mail.smtp.auth")
                        .forEach { assertThat(environment.getProperty("spring.mail.$it")).isNull() }
                    assertThat(environment.getProperty("mate.mail.ses.region")).isEqualTo("ap-northeast-2")
                    assertThat(environment.getProperty("mate.mail.ses.configuration-set-name")).isEqualTo("synthetic-mail")
                } else {
                    assertThat(environment.getProperty("spring.mail.properties.mail.smtp.connectiontimeout")).isEqualTo("5000")
                    assertThat(environment.getProperty("spring.mail.port")).isEqualTo("1025")
                    assertThat(environment.getProperty("spring.mail.properties.mail.smtp.auth")).isEqualTo("false")
                }
                assertThat(environment.getProperty("spring.jooq.sql-dialect")).isEqualTo("postgres")
                assertThat(environment.getProperty("spring.flyway.enabled")).isEqualTo((profile == "prod").toString())
                assertThat(environment.propertySources.map { it.name })
                    .anyMatch { it.contains("application-api.yml") }
                    .anyMatch { it.contains("application-$profile.yml") }
                assertThat(environment.getProperty("spring.datasource.hikari.maximum-pool-size"))
                    .isEqualTo(if (profile == "prod") "10" else "5")
                assertThat(environment.getProperty("spring.datasource.hikari.minimum-idle"))
                    .isEqualTo(if (profile == "prod") "2" else "1")
            }
            assertThat(fixture.requests).hasSizeGreaterThanOrEqualTo(3)
            assertThat(fixture.requests.drop(1)).anyMatch { it.contains("\"NextToken\":") }
            assertThat(fixture.requests).allSatisfy { request ->
                assertThat(request).contains("\"Path\":\"${fixture.path}\"", "\"WithDecryption\":true")
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["host", "port"])
    fun `missing dev SMTP key cannot be hidden by execution input`(suffix: String) {
        SsmConfigDataTestSupport().use { fixture ->
            val key = "spring.mail.$suffix"
            val fallback = requireNotNull(fixture.values.remove(key))
            assertThatThrownBy {
                fixture.run(properties = listOf("$key=$fallback")).close()
            }.hasStackTraceContaining("Parameter Store 필수 설정 누락: $key")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["region", "configuration-set-name"])
    fun `missing prod SES key cannot be hidden by execution input`(suffix: String) {
        SsmConfigDataTestSupport("prod").use { fixture ->
            val key = "mate.mail.ses.$suffix"
            val fallback = requireNotNull(fixture.values.remove(key))
            assertThatThrownBy { fixture.run(properties = listOf("$key=$fallback")).close() }
                .hasStackTraceContaining("Parameter Store 필수 설정 누락: $key")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["region", "configuration-set-name"])
    fun `blank remote SES key fails even with a valid execution override`(suffix: String) {
        SsmConfigDataTestSupport("prod").use { fixture ->
            val key = "mate.mail.ses.$suffix"
            val fallback = requireNotNull(fixture.values.put(key, " "))
            assertThatThrownBy { fixture.run(properties = listOf("$key=$fallback")).close() }
                .hasStackTraceContaining("Parameter Store 필수 설정 누락: $key")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["region", "configuration-set-name"])
    fun `blank effective SES key fails despite a valid remote value`(suffix: String) {
        SsmConfigDataTestSupport("prod").use { fixture ->
            val key = "mate.mail.ses.$suffix"
            assertThatThrownBy { fixture.run(properties = listOf("$key= ")).close() }
                .hasStackTraceContaining("런타임 필수 설정 누락 또는 오류: $key")
        }
    }

    @Test
    fun `unresolved SES execution value is not exposed in failures or logs`(output: CapturedOutput) {
        SsmConfigDataTestSupport("prod").use { fixture ->
            assertThatThrownBy {
                fixture.run(properties = listOf("mate.mail.ses.configuration-set-name=\${SECRET-SES-PLACEHOLDER}")).close()
            }.hasStackTraceContaining("런타임 필수 설정 누락 또는 오류: mate.mail.ses.configuration-set-name")
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-SES-PLACEHOLDER")
                }
            assertThat(output.all).doesNotContain("SECRET-SES-PLACEHOLDER")
        }
    }

    @Test
    @DisplayName("Mac execution settings override remote endpoints without copying secrets")
    fun macExecutionSettings_withAllowedFrontendOverride_bindsRuntimeProperties() {
        SsmConfigDataTestSupport().use { fixture ->
            val origin = "https://local.mate.test.invalid:3000"
            val adminOrigin = "https://local-admin.mate.test.invalid:3001"
            val callback = "https://local-api.mate.test.invalid/api/v1/auth/oauth/google/callback"
            fixture.values["spring.mail.host"] = "remote-mailpit.test.invalid"
            fixture
                .run(
                    AuthenticationHttpBindingConfiguration::class.java,
                    environmentVariables =
                        mapOf(
                            "SPRING_MAIL_HOST" to "mailpit.test.invalid",
                            "MATE_AUTH_HTTP_FRONTENDORIGIN" to origin,
                            "MATE_AUTH_HTTP_ALLOWEDFRONTENDORIGINS" to "$origin,$adminOrigin",
                            "MATE_AUTH_GOOGLE_REDIRECTURI" to callback,
                            "MATE_AUTH_HTTP_FORWARDEDHEADERSENABLED" to "false",
                        ),
                ).use { context ->
                    val environment = context.environment
                    val authenticationHttp = context.getBean(AuthenticationHttpProperties::class.java)
                    assertThat(environment.getProperty("spring.mail.host")).isEqualTo("mailpit.test.invalid")
                    assertThat(authenticationHttp.frontendOrigin).isEqualTo(origin)
                    assertThat(authenticationHttp.allowedFrontendOrigins).containsExactly(origin, adminOrigin)
                    assertThat(authenticationHttp.forwardedHeadersEnabled).isFalse()
                    assertThat(authenticationHttp.trustedProxyCidrs).isEmpty()
                    assertThat(authenticationHttp.refreshCookieSecure).isTrue()
                    assertThat(authenticationHttp.refreshOriginRequired).isTrue()
                    assertThat(environment.getProperty("mate.auth.google.redirect-uri")).isEqualTo(callback)
                    assertThat(environment.getProperty("mate.auth.google.client-secret"))
                        .isEqualTo(fixture.values["mate.auth.google.client-secret"])
                    assertThat(environment.getProperty("spring.datasource.password"))
                        .isEqualTo(fixture.values["spring.datasource.password"])
                }
        }
    }

    @Test
    @DisplayName("Mac frontend origin outside the remote allowlist fails real property binding")
    fun authenticationHttpProperties_withFrontendOutsideAllowlist_failsBinding() {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy {
                fixture
                    .run(
                        AuthenticationHttpBindingConfiguration::class.java,
                        environmentVariables =
                            mapOf(
                                "MATE_AUTH_HTTP_FRONTENDORIGIN" to "https://local.mate.test.invalid:3000",
                                "MATE_AUTH_HTTP_FORWARDEDHEADERSENABLED" to "false",
                            ),
                    ).close()
            }.hasRootCauseMessage("기본 복귀 주소는 허용 프론트 목록에 포함되어야 합니다.")
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "prod"])
    @DisplayName("SSM comma-separated frontend origins bind to the real authentication HTTP properties")
    fun authenticationHttpProperties_withRemoteCsvOrigins_bindsAllowedOrigins(profile: String) {
        SsmConfigDataTestSupport(profile).use { fixture ->
            val frontendOrigin = "https://frontend.test.invalid"
            val adminOrigin = "https://admin.test.invalid"
            val trustedProxyCidrs = "10.10.0.0/24"
            fixture.values["mate.auth.http.allowed-frontend-origins"] = "$frontendOrigin,$adminOrigin"
            fixture
                .run(
                    AuthenticationHttpBindingConfiguration::class.java,
                    environmentVariables = mapOf("MATE_TRUSTED_PROXY_CIDRS" to trustedProxyCidrs),
                ).use { context ->
                    val authenticationHttp = context.getBean(AuthenticationHttpProperties::class.java)
                    assertThat(authenticationHttp.frontendOrigin).isEqualTo(frontendOrigin)
                    assertThat(authenticationHttp.allowedFrontendOrigins).containsExactly(frontendOrigin, adminOrigin)
                    assertThat(authenticationHttp.forwardedHeadersEnabled).isTrue()
                    assertThat(authenticationHttp.trustedProxyCidrs).isEqualTo(trustedProxyCidrs)
                    assertThat(authenticationHttp.refreshCookieSecure).isTrue()
                    assertThat(authenticationHttp.refreshOriginRequired).isTrue()
                }
        }
    }

    @Test
    fun `Mac environment URL wins while remote credentials remain unchanged`() {
        SsmConfigDataTestSupport().use { fixture ->
            val url = "jdbc:postgresql://vm.test.invalid:5432/mate_test"
            fixture.run(environmentVariables = mapOf("SPRING_DATASOURCE_URL" to url)).use { context ->
                assertThat(context.environment.getProperty("spring.datasource.url")).isEqualTo(url)
                assertThat(context.environment.getProperty("spring.datasource.username")).isEqualTo("mate_test_app")
                assertThat(context.environment.getProperty("spring.datasource.password"))
                    .isEqualTo(fixture.values["spring.datasource.password"])
            }
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["\${known}", "\${missing}", "\\\${known}", "\${outer:\${known}}", "\${unfinished", "\${known} and \${unfinished"],
    )
    fun `remote password remains literal rather than becoming a Spring placeholder`(password: String) {
        SsmConfigDataTestSupport().use { fixture ->
            fixture.values["spring.datasource.password"] = password
            fixture.values["mate.literal-probe.password"] = password
            fixture.run(LiteralBindingConfiguration::class.java, properties = listOf("known=WRONG-INTERPOLATED-VALUE")).use { context ->
                assertThat(context.environment.getProperty("spring.datasource.password")).isEqualTo(password)
                assertThat(context.getBean(LiteralProbeProperties::class.java).password).isEqualTo(password)
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "\n\t"])
    fun `blank remote password fails even when a valid execution override exists`(blank: String) {
        SsmConfigDataTestSupport().use { fixture ->
            fixture.values["spring.datasource.password"] = blank
            assertThatThrownBy {
                fixture.run(environmentVariables = mapOf("SPRING_DATASOURCE_PASSWORD" to "synthetic-override")).close()
            }.hasStackTraceContaining("spring.datasource.password")
        }
    }

    @Test
    fun `missing remote password is not hidden by an execution override`() {
        SsmConfigDataTestSupport().use { fixture ->
            fixture.values.remove("spring.datasource.password")
            assertThatThrownBy {
                fixture.run(environmentVariables = mapOf("SPRING_DATASOURCE_PASSWORD" to "synthetic-override")).close()
            }.hasStackTraceContaining("spring.datasource.password")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "spring.config.import", "spring.profiles.active", "spring.flyway.enabled", "logging.level.root",
            "management.endpoints.web.exposure.include", "mate.runtime.mailpit.host", "spring.datasource.hikari.jdbc-url",
            "Spring.datasource.password", "mate/runtime/mailpit/host", "mate.run-time.scheduling-enabled",
            "mate.runtime", "mate.api.air-flow.enabled",
        ],
    )
    fun `remote bootstrap or safety policy keys are rejected before registration`(
        key: String,
        output: CapturedOutput,
    ) {
        SsmConfigDataTestSupport().use { fixture ->
            fixture.values[key] = "SECRET-REMOTE-POLICY-PAYLOAD"
            assertThatThrownBy { fixture.run().close() }
                .hasStackTraceContaining("Parameter Store")
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-REMOTE-POLICY-PAYLOAD")
                }
            assertThat(output.all).doesNotContain("SECRET-REMOTE-POLICY-PAYLOAD")
        }
    }

    @Test
    fun `SSM access denied fails closed without leaking AWS response in cause or logs`(output: CapturedOutput) {
        SsmConfigDataTestSupport(
            failureBody = """{"__type":"AccessDeniedException","message":"SECRET-AWS-ERROR-PAYLOAD"}""",
        ).use { fixture ->
            assertThatThrownBy { fixture.run().close() }
                .hasStackTraceContaining("Parameter Store")
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-AWS-ERROR-PAYLOAD")
                }
            assertThat(output.all).doesNotContain("SECRET-AWS-ERROR-PAYLOAD")
        }
    }

    @Test
    fun `empty SSM path cannot start a server`() {
        SsmConfigDataTestSupport(values = linkedMapOf()).use { fixture ->
            assertThatThrownBy { fixture.run().close() }.isInstanceOf(IllegalStateException::class.java)
        }
    }

    @Test
    fun `parameter returned outside requested path is rejected`() {
        SsmConfigDataTestSupport(responseMutation = { response ->
            response["Parameters"] =
                listOf(mapOf("Name" to "/other/backend/mate.token", "Value" to "SECRET-OUTSIDE-PREFIX", "Type" to "SecureString"))
        }).use { fixture ->
            assertThatThrownBy { fixture.run().close() }
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-OUTSIDE-PREFIX")
                }
        }
    }

    @Test
    fun `SSM service 500 body is not printed`(output: CapturedOutput) {
        SsmConfigDataTestSupport(
            failureBody = """{"__type":"InternalServerError","message":"SECRET-SSM-500-BODY"}""",
            responseStatus = 500,
        ).use { fixture ->
            assertThatThrownBy { fixture.run().close() }
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-SSM-500-BODY")
                }
            assertThat(output.all).doesNotContain("SECRET-SSM-500-BODY")
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "spring.datasource.hikari.jdbc-url",
            "spring.datasource.hikari.username",
            "spring.datasource.hikari.data-source-properties.user",
            "spring.datasource.hikari.jdbcUrl",
            "spring.datasource.hikari.dataSourceProperties.user",
        ],
    )
    fun `Hikari execution aliases cannot replace guarded DB connection`(key: String) {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy { fixture.run(properties = listOf("$key=SECRET-DB-OVERRIDE")).close() }
                .isInstanceOfSatisfying(Throwable::class.java) {
                    assertThat(it.stackTraceToString()).doesNotContain("SECRET-DB-OVERRIDE")
                }
        }
    }

    @Test
    fun `fixed internal autosave policy does not permit external driver options`() {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy {
                fixture.run(properties = listOf("spring.datasource.hikari.data-source-properties.autosave=conservative")).close()
            }.hasStackTraceContaining("별도 DB driver 속성은 허용하지 않습니다")
            assertThatThrownBy {
                fixture
                    .run(
                        environmentVariables = mapOf("SPRING_DATASOURCE_HIKARI_DATASOURCEPROPERTIES_AUTOSAVE" to "conservative"),
                    ).close()
            }.hasStackTraceContaining("별도 DB driver 속성은 허용하지 않습니다")
            fixture.values["spring.datasource.hikari.data-source-properties.autosave"] = "conservative"
            assertThatThrownBy { fixture.run().close() }.hasStackTraceContaining("Parameter Store 설정 조회 실패")
        }
        SsmConfigDataTestSupport().use { fixture ->
            fixture.values["spring.datasource.url"] = fixture.values.getValue("spring.datasource.url") + "?autosave=conservative"
            assertThatThrownBy { fixture.run().close() }.isInstanceOf(IllegalStateException::class.java)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["test"])
    fun `non server profiles never request SSM`(profile: String) {
        SsmConfigDataTestSupport().use { fixture ->
            fixture.run(activeProfiles = arrayOf(profile)).use { context ->
                assertThat(context.environment.propertySources.map { it.name }).noneMatch { it.startsWith("aws-parameterstore:") }
            }
            assertThat(fixture.requests).isEmpty()
        }
    }

    @Test
    fun `removed local profile fails with dev guidance without requesting SSM`() {
        SsmConfigDataTestSupport().use { fixture ->
            assertThatThrownBy { fixture.run(activeProfiles = arrayOf("local")).close() }
                .hasStackTraceContaining("local 프로필은 제거되었습니다")
            assertThat(fixture.requests).isEmpty()
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AuthenticationHttpProperties::class)
    class AuthenticationHttpBindingConfiguration

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LiteralProbeProperties::class)
    class LiteralBindingConfiguration

    @ConfigurationProperties("mate.literal-probe")
    class LiteralProbeProperties(
        val password: String,
    )
}
