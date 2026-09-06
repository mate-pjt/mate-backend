package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRulePort
import kr.co.mate.mate_api.application.service.biddeadlinereminder.BidDeadlineReminderRuleService
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderInterval
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.BidDeadlineReminderErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.InternalAdminRequestActorResolver
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@WebMvcTest(BidDeadlineReminderRuleController::class)
@Import(SecurityConfig::class, BidDeadlineReminderRuleService::class, InternalAdminRequestActorResolver::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=binding-test-token", "mate.internal-api.token-required=true"])
class BidDeadlineReminderRuleBindingTest {
    @Autowired
    private lateinit var mvc: MockMvc

    @MockitoBean
    private lateinit var rules: BidDeadlineReminderRulePort

    @MockitoBean
    private lateinit var clock: Clock

    @Autowired
    private lateinit var mapper: JsonMapper

    @Test
    fun `HTTP keeps binding errors separate from interval errors`() {
        val path = "/api/v1/admin/bid-notice-deadline-reminder-rules"
        for ((value, code) in listOf("1.5" to "C001", "null" to "C001", "0" to "BDR001", "2147483648" to "BDR001")) {
            mvc
                .perform(
                    post(path)
                        .header("Authorization", "Bearer binding-test-token")
                        .contentType("application/json")
                        .content("""{"value":$value,"unit":"MINUTE"}"""),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(code))
        }
        mvc
            .perform(
                put("$path/1")
                    .header("Authorization", "Bearer binding-test-token")
                    .contentType("application/json")
                    .content("""{"value":1,"unit":"DAY","expectedRevision":1.5}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        mvc
            .perform(delete("$path/1").header("Authorization", "Bearer binding-test-token"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @Test
    fun `admin rule boundary rejects missing and non internal credentials`() {
        val path = "/api/v1/admin/bid-notice-deadline-reminder-rules"
        mvc.perform(get(path)).andExpect(status().isUnauthorized)
        mvc
            .perform(
                post(path)
                    .header("Authorization", "Bearer ordinary-user-token")
                    .contentType("application/json")
                    .content("""{"value":1,"unit":"DAY"}"""),
            ).andExpect(status().isUnauthorized)
    }

    @Test
    fun `reminder requests reject fractional input without truncation`() {
        assertThatThrownBy {
            mapper.readValue("""{"value":1.9,"unit":"DAY"}""", CreateBidDeadlineReminderRuleRequest::class.java)
        }.isInstanceOf(JacksonException::class.java)
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.9", "1.0", "1e0", "\"1\"", "true", "null", "9223372036854775808"])
    fun `value and revision require JSON integer tokens`(input: String) {
        assertThatThrownBy {
            mapper.readValue("""{"value":$input,"unit":"DAY"}""", CreateBidDeadlineReminderRuleRequest::class.java)
        }.isInstanceOf(JacksonException::class.java)
        assertThatThrownBy {
            mapper.readValue("""{"value":1,"unit":"DAY","expectedRevision":$input}""", UpdateBidDeadlineReminderRuleRequest::class.java)
        }.isInstanceOf(JacksonException::class.java)
    }

    @Test
    fun `missing integers and unsupported unit tokens fail binding`() {
        for (json in listOf("""{"unit":"DAY"}""", """{"value":1,"unit":0}""", """{"value":1,"unit":"WEEK"}""", """{"value":1}""")) {
            assertThatThrownBy { mapper.readValue(json, CreateBidDeadlineReminderRuleRequest::class.java) }
                .isInstanceOf(JacksonException::class.java)
        }
        assertThatThrownBy {
            mapper.readValue("""{"value":1,"unit":"DAY"}""", UpdateBidDeadlineReminderRuleRequest::class.java)
        }.isInstanceOf(JacksonException::class.java)
    }

    @ParameterizedTest
    @ValueSource(longs = [0, -1, 2147483648, 9223372036854775807])
    fun `integer range failures reach the business interval error`(value: Long) {
        val request = mapper.readValue("""{"value":$value,"unit":"MINUTE"}""", CreateBidDeadlineReminderRuleRequest::class.java)
        assertThatThrownBy { BidDeadlineReminderInterval.of(request.value, request.unit) }
            .isInstanceOfSatisfying(
                MateException::class.java,
            ) { assertThat(it.errorCode).isEqualTo(BidDeadlineReminderErrorCode.INVALID_INTERVAL) }
    }

    @Test
    fun `maximum Int32 minutes stays exact while day conversion overflow is rejected`() {
        val request =
            mapper.readValue(
                """{"value":2147483647,"unit":"MINUTE","expectedRevision":1}""",
                UpdateBidDeadlineReminderRuleRequest::class.java,
            )
        assertThat(BidDeadlineReminderInterval.of(request.value, request.unit).offsetMinutes).isEqualTo(Int.MAX_VALUE)
        val days = mapper.readValue("""{"value":2147483647,"unit":"DAY"}""", CreateBidDeadlineReminderRuleRequest::class.java)
        assertThatThrownBy { BidDeadlineReminderInterval.of(days.value, days.unit) }
            .isInstanceOfSatisfying(
                MateException::class.java,
            ) { assertThat(it.errorCode).isEqualTo(BidDeadlineReminderErrorCode.INVALID_INTERVAL) }
    }
}
