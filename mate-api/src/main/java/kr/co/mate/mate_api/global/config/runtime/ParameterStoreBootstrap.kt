package kr.co.mate.mate_api.global.config.runtime

import io.awspring.cloud.autoconfigure.config.parameterstore.SsmClientCustomizer
import org.springframework.boot.bootstrap.BootstrapRegistry
import org.springframework.boot.bootstrap.BootstrapRegistryInitializer
import org.springframework.boot.context.properties.source.ConfigurationPropertyName
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.SdkResponse
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.core.interceptor.Context
import software.amazon.awssdk.core.interceptor.ExecutionAttributes
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor
import software.amazon.awssdk.services.ssm.model.GetParametersByPathRequest
import software.amazon.awssdk.services.ssm.model.GetParametersByPathResponse

/** Spring 설정에 편입되기 전 SSM 응답에서 런타임 정책 변경과 중첩 설정 import를 차단한다. */
class ParameterStoreBootstrap : BootstrapRegistryInitializer {
    /**
     * Config Data 전용 SSM client에 검증기를 추가하고 라이브러리의 기본 인증·리전 선택은 유지한다.
     * @param registry 일반 Spring Bean보다 먼저 생성되는 설정 로딩용 등록소
     */
    override fun initialize(registry: BootstrapRegistry) {
        registry.register(SsmClientCustomizer::class.java) {
            SsmClientCustomizer { builder ->
                builder.overrideConfiguration { it.addExecutionInterceptor(ParameterStoreBoundaryInterceptor()) }
            }
        }
    }
}

/** 각 페이지의 이름을 검증한 뒤에만 Spring이 dotted 속성을 해석하도록 하는 SDK 경계다. */
class ParameterStoreBoundaryInterceptor : ExecutionInterceptor {
    /**
     * 이 백엔드 소유의 두 경로 밖으로 설정 조회를 확장하지 않는다. 환경별 읽기 권한은 IAM이 추가 강제한다.
     * @param context 전송 전 설정 조회 요청
     * @param executionAttributes SDK 호출 내부 상태이며 자격증명을 읽거나 저장하지 않는다
     * @throws IllegalStateException 승인되지 않은 요청 종류·경로인 경우
     */
    override fun beforeExecution(
        context: Context.BeforeExecution,
        executionAttributes: ExecutionAttributes,
    ) {
        val request = context.request() as? GetParametersByPathRequest
        check(request?.path() in paths) { "Parameter Store 설정 경로가 허용되지 않습니다." }
    }

    /**
     * 원격 파라미터가 bootstrap·migration·안전 정책을 바꾸기 전에 페이지 전체의 키 이름을 검사한다.
     * @param context 아직 Spring PropertySource로 변환되지 않은 SSM 응답
     * @param executionAttributes SDK 호출 내부 상태
     * @return 원문을 Spring에서 보존하도록 placeholder escape만 적용한 SSM 응답
     * @throws IllegalStateException 허용되지 않은 키 이름을 발견한 경우
     */
    override fun modifyResponse(
        context: Context.ModifyResponse,
        executionAttributes: ExecutionAttributes,
    ): SdkResponse {
        val path = (context.request() as GetParametersByPathRequest).path()
        val response = context.response() as GetParametersByPathResponse
        response.parameters().forEach { parameter ->
            val name = parameter.name().orEmpty()
            val key = name.removePrefix(path)
            check(name.startsWith(path) && allowedKey(key)) { "Parameter Store에 허용되지 않은 설정 키가 있습니다." }
        }
        return response
            .toBuilder()
            .parameters(
                response.parameters().map { parameter ->
                    parameter.toBuilder().value(ParameterStoreLiteralValues.escape(parameter.value())).build()
                },
            ).build()
    }

    /**
     * 인증 helper 출력이나 AWS 오류 본문이 시작 실패 로그에 전달되지 않도록 원인 예외를 제거한다.
     * @param context 실패한 SDK 호출로, 오류 원문은 출력하지 않는다
     * @param executionAttributes SDK 호출 내부 상태
     * @return 민감한 값·원인 예외를 포함하지 않는 설정 조회 실패
     */
    override fun modifyException(
        context: Context.FailedExecution,
        executionAttributes: ExecutionAttributes,
    ): Throwable {
        val message = "Parameter Store 설정 조회 실패: 인증·권한·경로를 확인하세요."
        // SDK의 modeled exception 타입 계약은 유지하되 서비스 응답 상세와 원인·suppressed는 복사하지 않는다.
        return when (val error = context.exception()) {
            is AwsServiceException ->
                error
                    .toBuilder()
                    .message(message)
                    .cause(null)
                    .awsErrorDetails(null)
                    .build()
            is SdkException ->
                error
                    .toBuilder()
                    .message(message)
                    .cause(null)
                    .build()
            else -> SdkClientException.create(message)
        }
    }

    // '/'와 대문자/배열 별칭을 허용하지 않아 원격 이름의 우회 정규화를 막는다.
    private fun allowedKey(key: String): Boolean {
        if (!key.matches(Regex("[a-z][a-z0-9.-]*"))) return false
        val name = runCatching { ConfigurationPropertyName.of(key) }.getOrNull() ?: return false
        val reserved = ConfigurationPropertyName.of("mate.runtime")
        return key in datasourceKeys ||
            key in mailKeys ||
            (
                key.startsWith("mate.") &&
                    name != reserved &&
                    !reserved.isAncestorOf(name) &&
                    name != ConfigurationPropertyName.of("mate.api.airflow.enabled")
            )
    }

    private companion object {
        val paths = setOf("/mate/test/backend/", "/mate/prod/backend/")
        val datasourceKeys = setOf("spring.datasource.url", "spring.datasource.username", "spring.datasource.password")
        val mailKeys =
            setOf(
                "spring.mail.host",
                "spring.mail.port",
                "spring.mail.username",
                "spring.mail.password",
            )
    }
}
