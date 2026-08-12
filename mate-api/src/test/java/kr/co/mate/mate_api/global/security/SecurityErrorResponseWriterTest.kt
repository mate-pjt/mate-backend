package kr.co.mate.mate_api.global.security

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import tools.jackson.databind.json.JsonMapper
import java.nio.charset.StandardCharsets

class SecurityErrorResponseWriterTest {
    private val mapper = JsonMapper.builder().build()
    private val writer = SecurityErrorResponseWriter(mapper)

    @AfterEach
    fun clearMdc() {
        MDC.clear()
    }

    @Test
    fun `security failure uses MVC common response contract with trace id and utf8`() {
        MDC.put("traceId", "trace-security-42")
        val response = MockHttpServletResponse()

        writer.write(response, AuthenticationErrorCode.ACCESS_TOKEN_INVALID)

        val json = mapper.readTree(response.contentAsString)
        assertThat(response.status).isEqualTo(401)
        assertThat(response.contentType).startsWith(MediaType.APPLICATION_JSON_VALUE)
        assertThat(response.characterEncoding).isEqualTo(StandardCharsets.UTF_8.name())
        assertThat(json["success"].booleanValue()).isFalse()
        assertThat(json["code"].stringValue()).isEqualTo("ACCESS_TOKEN_INVALID")
        assertThat(json["traceId"].stringValue()).isEqualTo("trace-security-42")
        assertThat(json.has("data")).isFalse()
        assertThat(response.contentAsString).doesNotContain("Authorization", "Bearer")
    }
}
