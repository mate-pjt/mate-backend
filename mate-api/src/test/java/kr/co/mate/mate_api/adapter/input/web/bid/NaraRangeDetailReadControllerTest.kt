package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailReadUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNotice
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(
    NaraRangeDetailReadController::class,
    properties = ["mate.internal-api.ingestion-token=coverage-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraRangeDetailReadControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var useCase: NaraRangeDetailReadUseCase
    private val path = "/internal/v1/nara/range-collection/attempts/3/notices"

    @Test fun `actual MVC forwards exact cursor and preserves final empty page`() {
        val query = NaraRangeNoticesQuery(1, 2, 3, 7, 2)
        doReturn(NaraRangeNoticesResult(4, listOf(NaraRangeNotice(8, "notice", "000", BidType.CONSTRUCTION)), 8, true))
            .`when`(useCase)
            .notices(query)
        mvc
            .perform(
                get(path)
                    .header("Authorization", "Bearer coverage-test-only")
                    .param("requestId", "1")
                    .param("targetId", "2")
                    .param("afterBidNoticeId", "7")
                    .param("limit", "2"),
            ).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.runId").value(4))
            .andExpect(jsonPath("$.data.notices[0].bidNtceNo").value("notice"))
            .andExpect(jsonPath("$.data.nextAfterBidNoticeId").value(8))
            .andExpect(jsonPath("$.data.hasNext").value(true))
        verify(useCase).notices(query)
        val first = NaraRangeNoticesQuery(1, 2, 3)
        doReturn(NaraRangeNoticesResult(4, emptyList(), null, false)).`when`(useCase).notices(first)
        mvc
            .perform(get(path).header("Authorization", "Bearer coverage-test-only").param("requestId", "1").param("targetId", "2"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notices").isEmpty)
            .andExpect(jsonPath("$.data.nextAfterBidNoticeId").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.data.hasNext").value(false))
        verify(useCase).notices(first)
    }

    @Test fun `missing authentication and malformed limits do not invoke the read usecase`() {
        mvc.perform(get(path).param("requestId", "1").param("targetId", "2")).andExpect(status().isUnauthorized)
        for (limit in listOf("0", "1001", "01", "1.0")) {
            mvc
                .perform(
                    get(path)
                        .header("Authorization", "Bearer coverage-test-only")
                        .param("requestId", "1")
                        .param("targetId", "2")
                        .param("limit", limit),
                ).andExpect(status().isBadRequest)
        }
        mvc
            .perform(get(path).header("Authorization", "Bearer coverage-test-only").param("targetId", "2"))
            .andExpect(status().isBadRequest)
        verifyNoInteractions(useCase)
    }
}
