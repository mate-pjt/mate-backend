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

    private fun properties(required: Boolean) = AuthenticationHttpProperties(FRONTEND_ORIGIN, true, required)

    private companion object {
        const val FRONTEND_ORIGIN = "https://mate.example"
    }
}
