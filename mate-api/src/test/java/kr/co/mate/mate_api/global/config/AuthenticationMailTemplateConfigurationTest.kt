package kr.co.mate.mate_api.global.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.context.ApplicationContext
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver
import org.thymeleaf.templatemode.TemplateMode

class AuthenticationMailTemplateConfigurationTest {
    @Test
    fun `authentication mail engine uses its own UTF-8 classpath HTML resolver`() {
        val engine =
            AuthenticationMailTemplateConfiguration()
                .authenticationMailTemplateEngine(mock(ApplicationContext::class.java))

        assertThat(engine.templateResolvers).hasSize(1)
        val resolver = engine.templateResolvers.single() as SpringResourceTemplateResolver
        assertThat(resolver.prefix).isEqualTo("classpath:/mail-templates/")
        assertThat(resolver.suffix).isEqualTo(".html")
        assertThat(resolver.templateMode).isEqualTo(TemplateMode.HTML)
        assertThat(resolver.characterEncoding).isEqualTo("UTF-8")
        assertThat(resolver.isCacheable).isTrue()
    }
}
