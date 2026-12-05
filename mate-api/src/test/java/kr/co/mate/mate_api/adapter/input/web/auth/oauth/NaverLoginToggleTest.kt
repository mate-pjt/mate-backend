package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.adapter.out.http.auth.naver.NaverOAuthHttpAdapter
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.CompleteGoogleOAuthUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.StartGoogleOAuthUseCase
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class NaverLoginToggleTest {
    private val context =
        ApplicationContextRunner()
            .withBean(StartGoogleOAuthUseCase::class.java, { mock(StartGoogleOAuthUseCase::class.java) })
            .withBean(CompleteGoogleOAuthUseCase::class.java, { mock(CompleteGoogleOAuthUseCase::class.java) })
            .withBean(InitialBrowserSessionCompletionUseCase::class.java, { mock(InitialBrowserSessionCompletionUseCase::class.java) })
            .withBean(OAuthAttemptCookieWriter::class.java, { mock(OAuthAttemptCookieWriter::class.java) })
            .withBean(OAuthAttemptCookieReader::class.java, { OAuthAttemptCookieReader() })
            .withBean(AuthenticationRequestOriginValidator::class.java, { mock(AuthenticationRequestOriginValidator::class.java) })
            .withBean(RefreshTokenCookieWriter::class.java, { mock(RefreshTokenCookieWriter::class.java) })
            .withBean(JwtProperties::class.java, { mock(JwtProperties::class.java) })
            .withUserConfiguration(NaverOAuthController::class.java, NaverOAuthSessionCompletionController::class.java)

    @Test
    fun `설정이 없거나 꺼져 있어도 앱은 뜨고 네이버 경로는 남지만 연동 adapter는 만들지 않는다`() {
        for (values in listOf(emptyArray<String>(), arrayOf("mate.auth.naver.enabled=false"))) {
            context.withUserConfiguration(NaverOAuthHttpAdapter::class.java).withPropertyValues(*values).run { app ->
                assertThat(app).hasNotFailed()
                assertThat(app).hasSingleBean(NaverOAuthController::class.java)
                assertThat(app).hasSingleBean(NaverOAuthSessionCompletionController::class.java)
                assertThat(app).doesNotHaveBean(NaverOAuthHttpAdapter::class.java)
            }
        }
    }
}
