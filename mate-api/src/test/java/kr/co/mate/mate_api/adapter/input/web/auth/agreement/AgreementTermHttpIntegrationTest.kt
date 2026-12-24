package kr.co.mate.mate_api.adapter.input.web.auth.agreement

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional

/** 로그인하지 않은 사람이 현재 약관 전문을 읽는 경로를 실제 보안·DB로 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class AgreementTermHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    private val path = "/api/v1/agreement-terms"

    @Test
    fun `로그인 없이 현재 필수 약관의 코드 버전 제목 전문을 조회한다`() {
        mvc
            .perform(get(path))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data", hasSize<Any>(2)))
            .andExpect(jsonPath("$.data[0].code").value("PRIVACY_POLICY"))
            .andExpect(jsonPath("$.data[0].version").value("v1"))
            .andExpect(jsonPath("$.data[0].title").value("개인정보 처리방침"))
            .andExpect(jsonPath("$.data[0].content", containsString("\n\n제1조 (개인정보의 처리 목적)\n")))
            .andExpect(jsonPath("$.data[1].code").value("TERMS_OF_SERVICE"))
            .andExpect(jsonPath("$.data[1].version").value("v1"))
            .andExpect(jsonPath("$.data[1].title").value("서비스 이용약관"))
            .andExpect(jsonPath("$.data[1].content", startsWith("제1조 (목적)\n")))
    }

    @Test
    fun `전문이 등록되지 않은 약관은 content를 null로 내보낸다`() {
        jdbc.update("UPDATE agreement_terms SET content = NULL WHERE code = 'TERMS_OF_SERVICE' AND is_current")

        mvc
            .perform(get(path))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[1].code").value("TERMS_OF_SERVICE"))
            .andExpect(jsonPath("$.data[1]").value(hasKey<String>("content")))
            .andExpect(jsonPath("$.data[1].content").value(null as Any?))
    }

    @Test
    fun `조회가 아닌 메서드와 하위 경로는 로그인 없이 열리지 않는다`() {
        for (method in listOf(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            mvc
                .perform(request(method, path).contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.isSuccess").value(false))
        }
        mvc.perform(get("$path/TERMS_OF_SERVICE")).andExpect(status().isUnauthorized)
    }
}
