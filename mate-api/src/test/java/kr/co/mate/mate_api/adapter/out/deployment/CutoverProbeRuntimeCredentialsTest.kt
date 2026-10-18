package kr.co.mate.mate_api.adapter.out.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.http.AbortableInputStream
import software.amazon.awssdk.http.ExecutableHttpRequest
import software.amazon.awssdk.http.HttpExecuteRequest
import software.amazon.awssdk.http.HttpExecuteResponse
import software.amazon.awssdk.http.SdkHttpClient
import software.amazon.awssdk.http.SdkHttpResponse
import software.amazon.awssdk.http.apache5.Apache5HttpClient
import software.amazon.awssdk.http.apache5.ProxyConfiguration
import software.amazon.awssdk.profiles.ProfileFile
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.ssm.SsmClient
import software.amazon.awssdk.services.ssm.model.GetParametersResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

class CutoverProbeRuntimeCredentialsTest {
    @TempDir
    lateinit var directory: Path

    private val prefix = "/mate/prod/backend/spring.datasource."
    private val url = "jdbc:postgresql://synthetic.invalid:5432/mate_prod?sslmode=verify-full&sslrootcert=/run/rds-ca-bundle.pem"

    @Test
    fun oneDecryptedRequestReadsExactlyThreeNamesAndNormalizesTimeouts() {
        var calls = 0
        val loader =
            CutoverProbeRuntimeCredentials { request ->
                calls++
                assertThat(request.names()).containsExactly(prefix + "url", prefix + "username", prefix + "password")
                assertThat(request.withDecryption()).isTrue()
                response(url + "&connectTimeout=999&socketTimeout=999&ApplicationName=ignored")
            }
        val result = loader.load()
        assertThat(calls).isEqualTo(1)
        assertThat(result.url).isEqualTo(url)
        assertThat(result.username).isEqualTo("mate_prod_app")
        assertThat(result.password).isEqualTo("synthetic-canary-password")
        assertThat(result.toString()).doesNotContain("synthetic", "password", "jdbc")
    }

    @Test
    fun missingDuplicateUnexpectedBlankAndInvalidParametersFailWithoutCauses() {
        val original = response().parameters()
        val responses =
            listOf(
                GetParametersResponse.builder().parameters(original.take(2)).build(),
                GetParametersResponse.builder().parameters(original.take(2) + original.first()).build(),
                GetParametersResponse.builder().parameters(original + parameter("other", "secret")).build(),
                GetParametersResponse
                    .builder()
                    .parameters(original)
                    .invalidParameters(prefix + "url")
                    .build(),
                response(password = ""),
                response(username = "admin"),
                response(url.replace("mate_prod", "mate_test")),
                response(url.replace("verify-full", "require")),
                response(url.replace("/run/rds-ca-bundle.pem", "/tmp/ca")),
                response(url + "&password=secret"),
                response(url.replace("synthetic.invalid", "one,two")),
            )
        responses.forEach { value ->
            assertThatThrownBy { CutoverProbeRuntimeCredentials { value }.load() }
                .isInstanceOfSatisfying(CutoverProbeFailure::class.java) {
                    assertThat(it.code).isEqualTo(CutoverProbeError.CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE)
                    assertThat(it.cause).isNull()
                    assertThat(it.stackTrace).isEmpty()
                    assertThat(it.message).doesNotContain("synthetic", "secret", "jdbc")
                }
        }
    }

    @Test
    fun sdkErrorPayloadNeverEscapes() {
        assertThatThrownBy { CutoverProbeRuntimeCredentials { throw IllegalStateException("raw-canary-secret") }.load() }
            .hasMessage("CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE")
            .hasNoCause()
    }

    @Test
    fun defaultEntrySelectsFixedProfilePathAndBuildsItsOwnedTransport() =
        withActualSdk { sdk ->
            val file = processProfile()
            val fileBuilder = mock(ProfileFile.Builder::class.java, RETURNS_SELF)
            val httpBuilder = spy(Apache5HttpClient.builder())
            val http = RecordingHttpClient()
            doReturn(file).`when`(fileBuilder).build()
            doReturn(http).`when`(httpBuilder).build()
            // 경로 선택은 production 코드가 수행하고, 파일 읽기/전송 경계만 합성한다.
            mockStatic(ProfileFile::class.java) { invocation ->
                when (invocation.method.returnType) {
                    ProfileFile.Builder::class.java -> fileBuilder
                    ProfileFile::class.java -> file
                    else -> invocation.callRealMethod()
                }
            }.use {
                mockStatic(Apache5HttpClient::class.java).use { apache ->
                    apache.`when`<Apache5HttpClient.Builder> { Apache5HttpClient.builder() }.thenReturn(httpBuilder)
                    val result = CutoverProbeRuntimeCredentials().load()
                    assertThat(result.url).isEqualTo(url)
                    // SDK도 보조 profile 복사를 구성하므로 고정 운영 경로 선택 횟수만 별도로 검산한다.
                    verify(fileBuilder, atLeastOnce()).type(ProfileFile.Type.CONFIGURATION)
                    verify(fileBuilder).content(Path.of("/run/identity/config"))
                    verify(fileBuilder, atLeastOnce()).build()
                    verify(httpBuilder).build()
                    assertThat(http.requests).hasSize(1)
                    assertThat(http.closes).isEqualTo(1)
                    sdk.assertClosed()
                }
            }
        }

    @Test
    fun actualProcessProviderSignsOneFixedSsmRequestAndClosesResources() =
        withActualSdk { sdk ->
            val http = RecordingHttpClient()
            val result =
                CutoverProbeRuntimeCredentials { request ->
                    CutoverProbeRuntimeCredentials.runtimeParameters(request, processProfile(), { http })
                }.load()
            assertThat(result.url).isEqualTo(url)
            assertThat(result.username).isEqualTo("mate_prod_app")
            assertThat(result.password).isEqualTo("synthetic-canary-password")
            val sent = http.requests.single()
            assertThat(sent.httpRequest().getUri()).isEqualTo(URI("https://ssm.ap-northeast-2.amazonaws.com/"))
            assertThat(sent.httpRequest().firstMatchingHeader("Authorization").orElseThrow())
                .contains("/ap-northeast-2/ssm/aws4_request")
            assertThat(sent.httpRequest().firstMatchingHeader("X-Amz-Security-Token").orElseThrow())
                .isEqualTo("synthetic-canary-session")
            val body = JsonMapper().readTree(http.bodies.single())
            assertThat(body.propertyNames().toSet()).containsExactlyInAnyOrder("Names", "WithDecryption")
            assertThat((0 until body["Names"].size()).map { body["Names"][it].asString() })
                .containsExactly(prefix + "url", prefix + "username", prefix + "password")
            assertThat(body["WithDecryption"].asBoolean()).isTrue()
            val configuration = sdk.clients.single().serviceClientConfiguration()
            assertThat(configuration.region()).isEqualTo(Region.AP_NORTHEAST_2)
            assertThat(configuration.endpointOverride()).contains(URI("https://ssm.ap-northeast-2.amazonaws.com"))
            assertThat(configuration.overrideConfiguration().apiCallTimeout()).contains(Duration.ofSeconds(15))
            assertThat(configuration.overrideConfiguration().apiCallAttemptTimeout()).contains(Duration.ofSeconds(5))
            assertThat(
                configuration
                    .overrideConfiguration()
                    .retryStrategy()
                    .orElseThrow()
                    .maxAttempts(),
            ).isEqualTo(1)
            sdk.assertClosed()
            assertThat(http.closes).isEqualTo(1)
        }

    @Test
    fun serverFailureIsNotRetriedAndClosesActualSdkResourcesWithoutLeakingPayload() =
        withActualSdk { sdk ->
            val http = RecordingHttpClient(status = 500)
            assertUnavailable {
                CutoverProbeRuntimeCredentials { request ->
                    CutoverProbeRuntimeCredentials.runtimeParameters(request, processProfile(), { http })
                }.load()
            }
            assertThat(http.requests).hasSize(1)
            sdk.assertClosed()
            assertThat(http.closes).isEqualTo(1)
        }

    @Test
    fun missingOrForbiddenProfilesNeverBuildAProviderOrTransport() =
        withActualSdk { sdk ->
            val forbiddenKeys =
                listOf(
                    "aws_access_key_id",
                    "aws_secret_access_key",
                    "aws_session_token",
                    "source_profile",
                    "credential_source",
                    "role_arn",
                    "web_identity_token_file",
                    "sso_session",
                    "endpoint_url",
                )
            val contents =
                listOf(
                    "[profile other]\ncredential_process = unused",
                    "[profile mate-prod-runtime]\nregion = us-west-2",
                    "[profile mate-prod-runtime]\ncredential_process = ",
                ) + forbiddenKeys.map { "[profile mate-prod-runtime]\ncredential_process = unused\n$it = forbidden-canary" }
            contents.forEach { text ->
                assertUnavailable {
                    CutoverProbeRuntimeCredentials { request ->
                        CutoverProbeRuntimeCredentials.runtimeParameters(request, profile(text)) {
                            error("invalid profile must not build HTTP transport")
                        }
                    }.load()
                }
            }
            assertThat(sdk.providers).isEmpty()
            assertThat(sdk.clients).isEmpty()
        }

    @Test
    fun malformedAndFailedCredentialHelpersHaveNoFallbackAndCloseResources() {
        listOf(
            "printf '%s' 'malformed-canary'",
            "printf '%s' '{\"Version\":1}'",
            "printf '%s' 'failed-helper-canary'; exit 42",
        ).forEach { script ->
            withActualSdk { sdk ->
                val http = RecordingHttpClient()
                assertUnavailable {
                    CutoverProbeRuntimeCredentials { request ->
                        CutoverProbeRuntimeCredentials.runtimeParameters(request, processProfile(script), { http })
                    }.load()
                }
                assertThat(http.requests).isEmpty()
                sdk.assertClosed()
                assertThat(http.closes).isEqualTo(1)
            }
        }
    }

    @Test
    fun transportConstructionFailureStillClosesTheActualProvider() =
        withActualSdk { sdk ->
            assertUnavailable {
                CutoverProbeRuntimeCredentials { request ->
                    CutoverProbeRuntimeCredentials.runtimeParameters(request, processProfile()) {
                        throw IllegalStateException("transport-construction-canary")
                    }
                }.load()
            }
            verify(sdk.providers.single()).close()
            assertThat(sdk.clients).isEmpty()
        }

    @Test
    fun actualApacheBuilderReceivesTimeoutsAndDisablesBothProxySources() {
        val httpBuilder = spy(Apache5HttpClient.builder())
        val proxyBuilder = spy(ProxyConfiguration.builder())
        mockStatic(Apache5HttpClient::class.java).use { apache ->
            mockStatic(ProxyConfiguration::class.java).use { proxy ->
                apache.`when`<Apache5HttpClient.Builder> { Apache5HttpClient.builder() }.thenReturn(httpBuilder)
                proxy.`when`<ProxyConfiguration.Builder> { ProxyConfiguration.builder() }.thenReturn(proxyBuilder)
                val configured = CutoverProbeRuntimeCredentials.runtimeHttpClient()
                assertThat(configured).isSameAs(httpBuilder)
                verify(httpBuilder).connectionTimeout(Duration.ofSeconds(5))
                verify(httpBuilder).socketTimeout(Duration.ofSeconds(5))
                verify(httpBuilder).connectionAcquisitionTimeout(Duration.ofSeconds(5))
                verify(proxyBuilder).useSystemPropertyValues(false)
                verify(proxyBuilder).useEnvironmentVariableValues(false)
                val appliedProxy = ArgumentCaptor.forClass(ProxyConfiguration::class.java)
                verify(httpBuilder).proxyConfiguration(appliedProxy.capture())
                assertThat(appliedProxy.value.host()).isNull()
                assertThat(appliedProxy.value.username()).isNull()
                configured.build().use { assertThat(it.clientName()).contains("Apache") }
            }
        }
    }

    private fun assertUnavailable(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(CutoverProbeFailure::class.java) {
                assertThat(it.code).isEqualTo(CutoverProbeError.CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE)
                assertThat(it.message).isEqualTo("CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE")
                assertThat(it.cause).isNull()
                assertThat(it.stackTrace).isEmpty()
            }
    }

    private fun processProfile(
        script: String =
            "printf '%s' '{\"Version\":1,\"AccessKeyId\":\"synthetic-canary-access\"," +
                "\"SecretAccessKey\":\"synthetic-canary-secret\",\"SessionToken\":\"synthetic-canary-session\"}'",
    ): ProfileFile {
        val helper = Files.createTempFile(directory, "credential-helper-", ".sh")
        Files.writeString(helper, script)
        return profile("[profile mate-prod-runtime]\ncredential_process = /bin/sh \"$helper\"\nregion = us-west-2")
    }

    private fun profile(content: String): ProfileFile =
        ProfileFile
            .builder()
            .type(ProfileFile.Type.CONFIGURATION)
            .content(content.byteInputStream())
            .build()

    private fun withActualSdk(test: (SdkCapture) -> Unit) {
        val capture = SdkCapture()
        val providerBuilder = spy(ProfileCredentialsProvider.builder())
        // SDK의 보조 설정 조회도 메모리로 고정해 개발자 기본 profile 파일에 의존하지 않는다.
        val auxiliaryProfile = profile("[profile sdk-fixture]\nregion = us-west-2")
        val ssmBuilder = spy(SsmClient.builder().overrideConfiguration { it.defaultProfileFileSupplier { auxiliaryProfile } })
        doAnswer { invocation ->
            spy(invocation.callRealMethod() as ProfileCredentialsProvider).also { capture.providers.add(it) }
        }.`when`(providerBuilder).build()
        doAnswer { invocation ->
            spy(invocation.callRealMethod() as SsmClient).also { capture.clients.add(it) }
        }.`when`(ssmBuilder).build()
        mockStatic(ProfileCredentialsProvider::class.java).use { provider ->
            mockStatic(SsmClient::class.java).use { ssm ->
                provider.`when`<ProfileCredentialsProvider.Builder> { ProfileCredentialsProvider.builder() }.thenReturn(providerBuilder)
                ssm.`when`<software.amazon.awssdk.services.ssm.SsmClientBuilder> { SsmClient.builder() }.thenReturn(ssmBuilder)
                test(capture)
            }
        }
    }

    private class SdkCapture {
        val providers = mutableListOf<ProfileCredentialsProvider>()
        val clients = mutableListOf<SsmClient>()

        fun assertClosed() {
            verify(providers.single()).close()
            verify(clients.single()).close()
        }
    }

    private inner class RecordingHttpClient(
        private val status: Int = 200,
    ) : SdkHttpClient {
        val requests = mutableListOf<HttpExecuteRequest>()
        val bodies = mutableListOf<String>()
        var closes = 0

        override fun prepareRequest(request: HttpExecuteRequest): ExecutableHttpRequest {
            requests.add(request)
            val content = request.contentStreamProvider().orElseThrow()
            bodies.add(content.newStream().use { it.readAllBytes().toString(Charsets.UTF_8) })
            return object : ExecutableHttpRequest {
                override fun call(): HttpExecuteResponse {
                    val body =
                        if (status == 200) {
                            JsonMapper().writeValueAsString(
                                mapOf("Parameters" to response().parameters().map { mapOf("Name" to it.name(), "Value" to it.value()) }),
                            )
                        } else {
                            "{\"__type\":\"InternalServerError\",\"message\":\"raw-response-canary\"}"
                        }
                    return HttpExecuteResponse
                        .builder()
                        .response(
                            SdkHttpResponse
                                .builder()
                                .statusCode(status)
                                .putHeader("Content-Type", "application/x-amz-json-1.1")
                                .build(),
                        ).responseBody(AbortableInputStream.create(body.byteInputStream()))
                        .build()
                }

                override fun abort() = Unit
            }
        }

        override fun close() {
            closes++
        }
    }

    private fun response(
        value: String = url,
        username: String = "mate_prod_app",
        password: String = "synthetic-canary-password",
    ) = GetParametersResponse
        .builder()
        .parameters(
            parameter("url", value),
            parameter("username", username),
            parameter("password", password),
        ).build()

    private fun parameter(
        name: String,
        value: String,
    ) = Parameter
        .builder()
        .name(prefix + name)
        .value(value)
        .build()
}
