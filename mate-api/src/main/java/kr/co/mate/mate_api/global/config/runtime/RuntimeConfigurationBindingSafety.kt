package kr.co.mate.mate_api.global.config.runtime

import org.springframework.boot.context.properties.ConfigurationPropertiesBindHandlerAdvisor
import org.springframework.boot.context.properties.bind.AbstractBindHandler
import org.springframework.boot.context.properties.bind.BindContext
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.source.ConfigurationPropertyName
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

/** 원격 비밀값을 사용하는 서버의 속성 바인딩 실패만 값 없는 오류로 바꾼다. */
@Configuration(proxyBeanMethods = false)
@Profile("dev", "prod")
class RuntimeConfigurationBindingSafety {
    /**
     * 성공한 바인딩·검증은 그대로 위임하고, 서버의 바인딩 실패는 원인값 없이 즉시 시작 실패로 처리한다.
     * @return dev/prod ConfigurationProperties 바인딩 실패에 적용할 공식 확장점
     */
    @Bean
    fun runtimeConfigurationBindHandlerAdvisor(): ConfigurationPropertiesBindHandlerAdvisor =
        ConfigurationPropertiesBindHandlerAdvisor { parent ->
            object : AbstractBindHandler(parent) {
                /**
                 * 서버 속성의 변환·생성자·검증 실패를 값 없는 시작 실패로 바꾼다.
                 * @param name 바인딩을 실패한 설정 키 또는 속성 묶음 이름
                 * @param target 바인딩 대상 타입이며 실제 값은 출력하지 않는다
                 * @param context 현재 바인딩 상태이며 원격 값과 origin을 복사하지 않는다
                 * @param error 원본 실패이며 메시지·원인·suppressed를 새 오류에 연결하지 않는다
                 * @return 정상 반환하지 않고 시작을 거절한다
                 * @throws RuntimeConfigurationBindingException 설정 키만 포함한 서버 시작 실패
                 */
                override fun onFailure(
                    name: ConfigurationPropertyName,
                    target: Bindable<*>,
                    context: BindContext,
                    error: Exception,
                ): Any? = throw RuntimeConfigurationBindingException(name.toString())
            }
        }
}

/** 바인딩 오류의 값·origin·원인 예외 없이 검사할 설정 키만 보관한다. */
class RuntimeConfigurationBindingException(
    val propertyName: String,
) : IllegalStateException("런타임 설정 바인딩 오류: $propertyName")
