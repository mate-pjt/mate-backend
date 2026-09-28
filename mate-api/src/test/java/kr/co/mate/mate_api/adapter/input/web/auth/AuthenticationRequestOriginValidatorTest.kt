package kr.co.mate.mate_api.adapter.input.web.auth

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class AuthenticationRequestOriginValidatorTest {
    @Test
    fun `additional configured local origin is accepted`() {
        val validator = AuthenticationRequestOriginValidator(properties(required = true))
        val request = MockHttpServletRequest().apply { addHeader("Origin", LOCAL_ORIGIN) }

        assertThatCode { validator.validate(request) }.doesNotThrowAnyException()
    }

    @Test
    fun `different scheme port lookalike host and null origin are rejected`() {
        val validator = AuthenticationRequestOriginValidator(properties(required = true))
        listOf(
            "http://local.mate.example:3000",
            "https://local.mate.example:3001",
            "https://mate.example.evil.example",
            "null",
        ).forEach { origin ->
            val request = MockHttpServletRequest().apply { addHeader("Origin", origin) }
            assertThatThrownBy { validator.validate(request) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
                }
        }
    }

    @Test
    fun `required origin accepts exactly one configured frontend origin`() {
        val validator = AuthenticationRequestOriginValidator(properties(required = true))
        val request = MockHttpServletRequest().apply { addHeader("Origin", FRONTEND_ORIGIN) }

        assertThatCode { validator.validate(request) }.doesNotThrowAnyException()
    }

    @Test
    fun `required origin rejects missing duplicate combined and different values`() {
        val validator = AuthenticationRequestOriginValidator(properties(required = true))
        listOf(
            MockHttpServletRequest(),
            MockHttpServletRequest().apply {
                addHeader("Origin", FRONTEND_ORIGIN)
                addHeader("Origin", FRONTEND_ORIGIN)
            },
            MockHttpServletRequest().apply { addHeader("Origin", "$FRONTEND_ORIGIN, https://evil.example") },
            MockHttpServletRequest().apply { addHeader("Origin", "https://evil.example") },
        ).forEach { request ->
            assertThatThrownBy { validator.validate(request) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
                }
        }
    }

    @Test
    fun `optional origin allows absence but still rejects a supplied different origin`() {
        val validator = AuthenticationRequestOriginValidator(properties(required = false))

        assertThatCode { validator.validate(MockHttpServletRequest()) }.doesNotThrowAnyException()
        assertThatThrownBy {
            validator.validate(MockHttpServletRequest().apply { addHeader("Origin", "https://evil.example") })
        }.isInstanceOf(MateException::class.java)
    }

    private fun properties(required: Boolean) =
        AuthenticationHttpProperties(
            frontendOrigin = FRONTEND_ORIGIN,
            refreshCookieSecure = true,
            refreshOriginRequired = required,
            allowedFrontendOrigins = listOf(FRONTEND_ORIGIN, LOCAL_ORIGIN),
        )

    private companion object {
        const val LOCAL_ORIGIN = "https://local.mate.example:3000"
        const val FRONTEND_ORIGIN = "https://mate.example"
    }
}
