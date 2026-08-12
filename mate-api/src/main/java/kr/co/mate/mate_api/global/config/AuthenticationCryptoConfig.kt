package kr.co.mate.mate_api.global.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.security.SecureRandom

/** 인증번호와 가입 토큰 생성에 사용할 운영체제 기반 난수 생성기를 제공한다. */
@Configuration
class AuthenticationCryptoConfig {
    /** 애플리케이션 전체에서 재사용할 암호학적 SecureRandom bean을 만든다. */
    @Bean
    fun authenticationSecureRandom(): SecureRandom = SecureRandom()
}
