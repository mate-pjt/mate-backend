package kr.co.mate.mate_api.global.config.properties

import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI

class NaverOAuthPropertiesTest {
    @Test
    fun `꺼진 상태에서는 값이 비어 있어도 서버가 뜬다`() {
        assertThatCode { NaverOAuthProperties() }.doesNotThrowAnyException()
    }

    @Test
    fun `켠 상태에서 HTTPS 전용 콜백과 자격 증명이 있으면 통과한다`() {
        assertThatCode { NaverOAuthProperties(true, "client", "secret", URI(CALLBACK)) }.doesNotThrowAnyException()
        assertThatCode {
            NaverOAuthProperties(true, "client", "secret", URI("http://localhost:8080/api/v1/auth/oauth/naver/callback"))
        }.doesNotThrowAnyException()
    }

    @Test
    fun `켠 상태에서 client id나 secret이 비면 시작을 막는다`() {
        assertThatThrownBy { NaverOAuthProperties(true, "", "secret", URI(CALLBACK)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { NaverOAuthProperties(true, "client", " ", URI(CALLBACK)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { NaverOAuthProperties(true, "client", "secret", null) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "http://mate.example/api/v1/auth/oauth/naver/callback",
            "https://mate.example/api/v1/auth/oauth/google/callback",
            "https://mate.example/api/v1/auth/oauth/naver/callback?x=1",
            "https://mate.example/api/v1/auth/oauth/naver/callback#f",
            "https://user@mate.example/api/v1/auth/oauth/naver/callback",
        ],
    )
    fun `켠 상태에서 콜백이 HTTPS 네이버 전용 경로가 아니면 시작을 막는다`(redirect: String) {
        assertThatThrownBy { NaverOAuthProperties(true, "client", "secret", URI(redirect)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private companion object {
        const val CALLBACK = "https://mate.example/api/v1/auth/oauth/naver/callback"
    }
}
