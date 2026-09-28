package kr.co.mate.mate_api.global.config.runtime

import io.awspring.cloud.autoconfigure.config.parameterstore.SsmClientCustomizer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.springframework.boot.SpringApplication
import org.springframework.boot.WebApplicationType
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.env.SystemEnvironmentPropertySource
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ssm.SsmClient
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** 실제 설정 로더·SDK는 유지하고 네트워크 경계만 localhost의 합성 SSM으로 대체한다. */
class SsmConfigDataTestSupport(
    val profile: String = "dev",
    val values: MutableMap<String, String> = validValues(profile),
    private val pageSize: Int = 10,
    private val failureBody: String? = null,
    private val responseStatus: Int = 400,
    private val responseMutation: (MutableMap<String, Any>) -> Unit = {},
    private val credentials: AwsCredentialsProvider =
        StaticCredentialsProvider.create(AwsBasicCredentials.create("synthetic-access", "synthetic-secret")),
) : AutoCloseable {
    private val mapper = JsonMapper.builder().build()
    private val server = MockWebServer()
    private val clients = mutableListOf<SsmClient>()
    val requests = CopyOnWriteArrayList<String>()
    val path = "/mate/${if (profile == "prod") "prod" else "test"}/backend/"

    init {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    requests.add(body)
                    if (failureBody != null) {
                        return MockResponse()
                            .setResponseCode(responseStatus)
                            .setHeader("Content-Type", "application/x-amz-json-1.1")
                            .setBody(failureBody)
                    }
                    val requestJson = mapper.readTree(body)
                    val requestedPath = requireNotNull(requestJson.get("Path")).asString()
                    val token = requestJson.get("NextToken")?.asString()?.toInt() ?: 0
                    val entries = values.entries.toList()
                    val end = minOf(token + pageSize, entries.size)
                    val response =
                        linkedMapOf<String, Any>(
                            "Parameters" to
                                entries.subList(token, end).map { (key, value) ->
                                    mapOf(
                                        "Name" to "$requestedPath$key",
                                        "Type" to if (key.contains("password") || key.contains("secret")) "SecureString" else "String",
                                        "Value" to value,
                                    )
                                },
                        )
                    if (end < entries.size) response["NextToken"] = end.toString()
                    responseMutation(response)
                    return MockResponse()
                        .setHeader("Content-Type", "application/x-amz-json-1.1")
                        .setBody(mapper.writeValueAsString(response))
                }
            }
        server.start()
    }

    fun run(
        source: Class<*> = EmptyRuntimeTestConfiguration::class.java,
        properties: List<String> = emptyList(),
        environmentVariables: Map<String, Any> = emptyMap(),
        activeProfiles: Array<String> = arrayOf(profile),
    ): ConfigurableApplicationContext {
        val application = SpringApplication(source)
        application.setWebApplicationType(WebApplicationType.NONE)
        application.setLogStartupInfo(false)
        application.setAdditionalProfiles(*activeProfiles)
        application.setEnvironment(
            StandardEnvironment().apply {
                // 개발자의 실제 AWS 프로필·비밀 환경변수를 설정 검증에 사용하지 않는다.
                propertySources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME)
                propertySources.replace(
                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables),
                )
            },
        )
        application.addBootstrapRegistryInitializer { registry ->
            registry.register(SsmClient::class.java) { bootstrap ->
                val builder =
                    SsmClient
                        .builder()
                        .endpointOverride(server.url("/").toUri())
                        .region(Region.AP_NORTHEAST_2)
                        .credentialsProvider(credentials)
                        .overrideConfiguration {
                            it.apiCallTimeout(Duration.ofSeconds(5)).apiCallAttemptTimeout(Duration.ofSeconds(3))
                        }
                // 제품 bootstrap이 등록한 실제 정책 interceptor를 사용한다.
                requireNotNull(bootstrap.get(SsmClientCustomizer::class.java)).customize(builder)
                builder.build().also { clients.add(it) }
            }
        }
        return application.run(
            "--spring.main.banner-mode=off",
            *if ("dev" in activeProfiles) arrayOf("--mate.runtime.mailpit-host=mailpit.test.invalid") else emptyArray(),
            *properties.map { "--$it" }.toTypedArray(),
        )
    }

    override fun close() {
        clients.forEach { it.close() }
        server.shutdown()
    }

    companion object {
        fun validValues(profile: String): MutableMap<String, String> {
            val env = if (profile == "prod") "prod" else "test"
            val key = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
            return linkedMapOf(
                "spring.datasource.url" to
                    "jdbc:postgresql://db.test.invalid:5432/mate_$env${
                        if (profile == "prod") "?sslmode=verify-full&sslrootcert=/synthetic-ca.pem" else ""
                    }",
                "spring.datasource.username" to "mate_${env}_app",
                "spring.datasource.password" to "합성 암호\nquotes'\"&=!+-",
                "spring.mail.host" to if (profile == "prod") "smtp.test.invalid" else "mailpit.test.invalid",
                "spring.mail.port" to if (profile == "prod") "587" else "1025",
                "mate.notification-email.from" to "notice@example.invalid",
                "mate.notification-email.verification-key" to key,
                "mate.company-membership.invitation-mail.from" to "invite@example.invalid",
                "mate.business-verification.nts.service-key" to "synthetic-nts",
                "mate.business-verification.nara.service-key" to "synthetic-nara",
                "mate.api.nara-market.service-key" to "synthetic-market",
                "mate.company-document.ocr.base-url" to "http://ocr.test.invalid",
                "mate.company-document.ocr.internal-token" to "synthetic-ocr",
                "mate.company-document.storage.bucket" to "synthetic-bucket",
                "mate.auth.http.frontend-origin" to "https://frontend.test.invalid",
                "mate.auth.http.allowed-frontend-origins" to "https://frontend.test.invalid",
                "mate.auth.google.client-id" to "synthetic-google",
                "mate.auth.google.client-secret" to "synthetic-oauth-secret",
                "mate.auth.google.redirect-uri" to "https://frontend.test.invalid/oauth",
                "mate.auth.oauth-security.encryption-key" to key,
                "mate.jwt.current-key.id" to "synthetic-key-v1",
                "mate.jwt.current-key.base64-key" to key,
                "mate.internal-api.ingestion-token" to "operations-token",
            ).apply {
                if (profile == "prod") {
                    put("spring.mail.username", "synthetic-mail-user")
                    put("spring.mail.password", "synthetic-mail-password")
                }
            }
        }
    }
}

@TestConfiguration(proxyBeanMethods = false)
class EmptyRuntimeTestConfiguration
