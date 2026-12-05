package kr.co.mate.mate_api.adapter.input.web.news

import kr.co.mate.mate_api.application.port.input.news.AdminNewsListPage
import kr.co.mate.mate_api.application.port.input.news.AdminNewsListQuery
import kr.co.mate.mate_api.application.port.input.news.NewsWriteUseCase
import kr.co.mate.mate_api.domain.news.AdminNewsListItem
import kr.co.mate.mate_api.domain.news.NewsCategory
import kr.co.mate.mate_api.domain.news.NewsStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime

private const val TOKEN = "admin-news-controller-synthetic"
private const val PATH = "/api/v1/admin/news"

@WebMvcTest(AdminNewsController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=$TOKEN", "mate.internal-api.token-required=true"])
class AdminNewsControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var news: NewsWriteUseCase

    @MockitoBean private lateinit var actors: AdminRequestActorResolver

    @Test
    fun `조건을 생략하면 전체 상태와 분류의 첫 페이지 20건을 요청한다`() {
        val captured = capture(AdminNewsListPage(emptyList(), 0, 20, 0))

        mvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.items").isEmpty)
            .andExpect(jsonPath("$.data.totalPages").value(0))
            .andExpect(jsonPath("$.data.hasNext").value(false))

        assertThat(captured()).isEqualTo(AdminNewsListQuery(null, null, 0, 20))
    }

    @Test
    fun `필터와 페이지를 전달하고 본문 없이 null 시각까지 그대로 내려준다`() {
        val updatedAt = OffsetDateTime.parse("2026-11-24T09:00:00Z")
        val draft = AdminNewsListItem(7, NewsCategory.NOTICE, "점검 안내", "한 줄 요약", NewsStatus.DRAFT, null, null, null, updatedAt)
        val captured = capture(AdminNewsListPage(listOf(draft), 1, 5, 11))

        mvc
            .perform(
                get(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .param("status", "DRAFT")
                    .param("category", "NOTICE")
                    .param("page", "1")
                    .param("size", "5"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.items[0].id").value(7))
            .andExpect(jsonPath("$.data.items[0].category").value("NOTICE"))
            .andExpect(jsonPath("$.data.items[0].title").value("점검 안내"))
            .andExpect(jsonPath("$.data.items[0].summary").value("한 줄 요약"))
            .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"))
            .andExpect(jsonPath("$.data.items[0].firstPublishedAt").value(null as Any?))
            .andExpect(jsonPath("$.data.items[0].publishedAt").value(null as Any?))
            .andExpect(jsonPath("$.data.items[0].unpublishedAt").value(null as Any?))
            .andExpect(jsonPath("$.data.items[0].updatedAt").value("2026-11-24T09:00:00Z"))
            .andExpect(jsonPath("$.data.items[0].body").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].revision").doesNotExist())
            .andExpect(jsonPath("$.data.page").value(1))
            .andExpect(jsonPath("$.data.size").value(5))
            .andExpect(jsonPath("$.data.totalElements").value(11))
            .andExpect(jsonPath("$.data.totalPages").value(3))
            .andExpect(jsonPath("$.data.hasNext").value(true))

        assertThat(captured()).isEqualTo(AdminNewsListQuery(NewsStatus.DRAFT, NewsCategory.NOTICE, 1, 5))
    }

    @Test
    fun `지원하지 않는 상태·분류와 범위를 벗어난 페이지는 use case 전에 C001로 거부한다`() {
        val invalid = listOf("status" to "ARCHIVED", "category" to "EVENT", "page" to "-1", "size" to "0", "size" to "101")
        for ((name, value) in invalid) {
            mvc
                .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN").param(name, value))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("C001"))
        }
        verifyNoInteractions(news)
    }

    @Test
    fun `내부 관리자 토큰이 없으면 목록을 읽지 않는다`() {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        verifyNoInteractions(news)
    }

    private fun capture(result: AdminNewsListPage): () -> AdminNewsListQuery? {
        var captured: AdminNewsListQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            result
        }.`when`(news).listForAdmin(any(AdminNewsListQuery::class.java) ?: AdminNewsListQuery(null, null, 0, 20))
        return { captured }
    }
}
