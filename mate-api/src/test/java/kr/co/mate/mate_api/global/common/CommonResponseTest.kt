package kr.co.mate.mate_api.global.common

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class CommonResponseTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("데이터가 있는 성공 응답 생성 시 success=true, data가 포함된다")
    fun success_withData() {
        val testData = "테스트 데이터"
        val response = CommonResponse.success(testData)

        assertThat(response.isSuccess).isTrue()
        assertThat(response.data).isEqualTo(testData)
        assertThat(response.code).isNull()
        assertThat(response.message).isNull()
        assertThat(response.traceId).isNull()

        val json = jsonMapper.writeValueAsString(response)
        assertThat(json).contains("\"success\":true")
        assertThat(json).contains("\"data\":\"테스트 데이터\"")
        assertThat(json).doesNotContain("\"code\"")
        assertThat(json).doesNotContain("\"message\"")
        assertThat(json).doesNotContain("\"traceId\"")
    }

    @Test
    @DisplayName("데이터가 없는 성공 응답 생성 시 success=true, 나머지는 null이다")
    fun success_withoutData() {
        val response = CommonResponse.success()

        assertThat(response.isSuccess).isTrue()
        assertThat(response.data).isNull()

        val json = jsonMapper.writeValueAsString(response)
        assertThat(json).isEqualTo("{\"success\":true}")
    }

    @Test
    @DisplayName("실패 응답 생성 시 success=false, 에러 정보가 포함된다")
    fun fail_withErrorInfo() {
        val code = "C001"
        val message = "잘못된 요청입니다."
        val traceId = "trace-1234"

        val response = CommonResponse.fail<Unit>(code, message, traceId)

        assertThat(response.isSuccess).isFalse()
        assertThat(response.data).isNull()
        assertThat(response.code).isEqualTo(code)
        assertThat(response.message).isEqualTo(message)
        assertThat(response.traceId).isEqualTo(traceId)

        val json = jsonMapper.writeValueAsString(response)
        assertThat(json).contains("\"success\":false")
        assertThat(json).contains("\"code\":\"C001\"")
        assertThat(json).contains("\"message\":\"잘못된 요청입니다.\"")
        assertThat(json).contains("\"traceId\":\"trace-1234\"")
        assertThat(json).doesNotContain("\"data\"")
    }
}
