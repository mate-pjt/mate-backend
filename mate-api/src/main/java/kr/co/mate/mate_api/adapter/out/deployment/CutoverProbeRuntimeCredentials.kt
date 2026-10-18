package kr.co.mate.mate_api.adapter.out.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.global.config.runtime.RuntimeDatabaseBoundary
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider
import software.amazon.awssdk.http.SdkHttpClient
import software.amazon.awssdk.http.apache5.Apache5HttpClient
import software.amazon.awssdk.http.apache5.ProxyConfiguration
import software.amazon.awssdk.profiles.ProfileFile
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.ssm.SsmClient
import software.amazon.awssdk.services.ssm.model.GetParametersRequest
import software.amazon.awssdk.services.ssm.model.GetParametersResponse
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/** 기존 운영 identity로 DB 설정 세 개만 조회한다. Spring 설정 해석이나 기본 credential chain은 사용하지 않는다. */
internal class CutoverProbeRuntimeCredentials(
    private val parameters: (GetParametersRequest) -> GetParametersResponse = ::runtimeParameters,
) {
    /**
     * SSM의 정확한 세 값과 기존 운영 TLS/DB/계정 경계를 검산한다.
     * @return 메모리에만 유지하는 접속 값이며 자동 문자열 변환에 비밀값이 포함되지 않는다
     * @throws CutoverProbeFailure 설정 누락·중복·예상 밖 이름·identity/SSM 오류 또는 운영 경계 위반
     */
    fun load(): CutoverDatabaseCredentials =
        try {
            val response =
                parameters(
                    GetParametersRequest
                        .builder()
                        .names(NAMES)
                        .withDecryption(true)
                        .build(),
                )
            if (response.invalidParameters().isNotEmpty() || response.parameters().size != NAMES.size) unavailable()
            val values = response.parameters().associate { it.name() to it.value() }
            if (values.keys != NAMES.toSet() || values.values.any { it.isNullOrBlank() }) unavailable()
            val url = values.getValue(NAMES[0])
            val username = values.getValue(NAMES[1])
            RuntimeDatabaseBoundary.validate("prod", url, username)
            val uri = URI(url.removePrefix("jdbc:"))
            val options = uri.rawQuery.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            if (options["sslrootcert"] != "/run/rds-ca-bundle.pem") unavailable()
            // 입력의 timeout/ApplicationName을 버리고 연결 adapter의 고정 값만 적용한다.
            CutoverDatabaseCredentials(
                url.substringBefore('?') + "?sslmode=verify-full&sslrootcert=/run/rds-ca-bundle.pem",
                username,
                values.getValue(NAMES[2]),
            )
        } catch (failure: CutoverProbeFailure) {
            throw failure
        } catch (_: Exception) {
            unavailable()
        }

    companion object {
        private val NAMES =
            listOf(
                "/mate/prod/backend/spring.datasource.url",
                "/mate/prod/backend/spring.datasource.username",
                "/mate/prod/backend/spring.datasource.password",
            )

        /** 고정 profile 파일의 credential_process만 허용하고 client/provider 수명을 요청 하나로 닫는다. */
        private fun runtimeParameters(request: GetParametersRequest): GetParametersResponse {
            val file =
                ProfileFile
                    .builder()
                    .type(ProfileFile.Type.CONFIGURATION)
                    .content(Path.of("/run/identity/config"))
                    .build()
            return runtimeParameters(request, file)
        }

        /**
         * 검산된 process profile로 실제 SDK 요청 하나를 실행하고 생성한 자원을 역순으로 닫는다.
         * @param request 고정 세 parameter와 복호화 옵션을 담은 요청
         * @param file 운영 고정 경로에서 읽은 profile 내용; 별도 credential chain은 허용하지 않는다
         * @param httpClient 요청 전송 자원의 생성 경계이며 소유권은 이 함수에 있다
         * @return SSM 응답이며 값의 운영 DB 경계 검산과 오류 비노출은 load에서 수행한다
         * @throws CutoverProbeFailure 허용된 process profile이 없는 경우
         */
        internal fun runtimeParameters(
            request: GetParametersRequest,
            file: ProfileFile,
            httpClient: () -> SdkHttpClient = { runtimeHttpClient().build() },
        ): GetParametersResponse =
            // identity를 먼저 검산하므로 잘못된 profile은 HTTP 자원도 만들지 않는다.
            runtimeCredentials(file).use { credentials ->
                httpClient().use { http ->
                    runtimeSsmClient(credentials, http).use { client -> client.getParameters(request) }
                }
            }

        /** 기본 provider로 fallback하지 않도록 지정 profile의 credential_process와 선택적인 region만 허용한다. */
        private fun runtimeCredentials(file: ProfileFile): ProfileCredentialsProvider {
            val profile =
                file.profile("mate-prod-runtime").orElseThrow {
                    CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE)
                }
            if (profile.properties()["credential_process"].isNullOrBlank() ||
                profile.properties().keys.any { it !in setOf("credential_process", "region") }
            ) {
                unavailable()
            }
            return ProfileCredentialsProvider
                .builder()
                .profileFile(file)
                .profileName("mate-prod-runtime")
                .build()
        }

        /**
         * 실제 HTTP 전송의 연결·읽기·획득을 각각 5초로 제한하고 주변 proxy 설정을 사용하지 않는다.
         * @return 고정 설정이 적용된 Apache builder이며 생성한 client는 요청 소유자가 닫는다
         */
        internal fun runtimeHttpClient(): Apache5HttpClient.Builder =
            Apache5HttpClient
                .builder()
                .connectionTimeout(Duration.ofSeconds(5))
                .socketTimeout(Duration.ofSeconds(5))
                .connectionAcquisitionTimeout(Duration.ofSeconds(5))
                .proxyConfiguration(
                    ProxyConfiguration
                        .builder()
                        .useSystemPropertyValues(false)
                        .useEnvironmentVariableValues(false)
                        .build(),
                )

        /** SDK의 endpoint·서명 region·요청 예산을 고정한다. 주입된 provider/HTTP 자원은 바깥 요청 범위가 닫는다. */
        private fun runtimeSsmClient(
            credentials: ProfileCredentialsProvider,
            http: SdkHttpClient,
        ): SsmClient =
            SsmClient
                .builder()
                // SDK는 provider도 닫으므로 조회만 위임하고 실제 provider의 종료 소유권은 바깥 use에 둔다.
                .credentialsProvider(AwsCredentialsProvider { credentials.resolveCredentials() })
                .region(Region.AP_NORTHEAST_2)
                .endpointOverride(URI("https://ssm.ap-northeast-2.amazonaws.com"))
                .httpClient(http)
                .overrideConfiguration {
                    it
                        .apiCallTimeout(Duration.ofSeconds(15))
                        .apiCallAttemptTimeout(Duration.ofSeconds(5))
                        .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
                }.build()

        private fun unavailable(): Nothing = throw CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE)
    }
}

/** 비밀값을 data class의 toString/component로 노출하지 않는 process 내부 접속 정보다. */
internal class CutoverDatabaseCredentials(
    val url: String,
    val username: String,
    val password: String,
)
