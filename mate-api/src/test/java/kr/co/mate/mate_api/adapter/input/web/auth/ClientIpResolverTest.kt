package kr.co.mate.mate_api.adapter.input.web.auth

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class ClientIpResolverTest {
    private val resolver = ClientIpResolver()

    @Test
    fun `untrusted forwarded header is not parsed by application code`() {
        val request =
            MockHttpServletRequest().apply {
                remoteAddr = "127.0.0.1"
                addHeader("X-Forwarded-For", "203.0.113.10")
            }

        assertThat(resolver.resolve(request)).isEqualTo("127.0.0.1")
    }
}
