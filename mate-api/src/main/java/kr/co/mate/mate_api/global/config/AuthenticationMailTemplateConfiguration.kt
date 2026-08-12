package kr.co.mate.mate_api.global.config

import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver
import org.thymeleaf.templatemode.TemplateMode
import java.nio.charset.StandardCharsets

/** 웹 view 설정과 분리된 회원가입 인증 메일 전용 Thymeleaf 엔진을 구성한다. */
@Configuration
class AuthenticationMailTemplateConfiguration {
    /** classpath 메일 템플릿을 UTF-8 HTML로만 해석하는 전용 엔진을 제공한다. */
    @Bean("authenticationMailTemplateEngine")
    fun authenticationMailTemplateEngine(applicationContext: ApplicationContext): SpringTemplateEngine {
        val resolver =
            SpringResourceTemplateResolver().apply {
                setApplicationContext(applicationContext)
                prefix = "classpath:/mail-templates/"
                suffix = ".html"
                templateMode = TemplateMode.HTML
                characterEncoding = StandardCharsets.UTF_8.name()
                isCacheable = true
            }

        return SpringTemplateEngine().apply {
            setTemplateResolver(resolver)
        }
    }
}
