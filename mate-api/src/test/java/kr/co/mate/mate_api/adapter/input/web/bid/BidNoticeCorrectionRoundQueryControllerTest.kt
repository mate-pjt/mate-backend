package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQuery
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundResult
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.hamcrest.Matchers.aMapWithSize
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

@WebMvcTest(BidNoticeCorrectionRoundQueryController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, BidNoticeAuthorizationConfigurer::class)
class BidNoticeCorrectionRoundQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeCorrectionRoundQueryUseCase

    @Test
    @DisplayName("인증 없이 공개 차수 목록을 앞자리 0을 보존한 차수와 KST 시각으로 반환한다")
    fun get_returnsRoundsContract() {
        doReturn(
            BidNoticeCorrectionRoundResult(
                listOf(
                    BidNoticeCorrectionRoundResult.Item(
                        bidNoticeId = 43L,
                        bidNtceNo = "R26BK00000285",
                        bidNtceOrd = "001",
                        noticeChangedAt = LocalDateTime.parse("2026-08-11T14:30:00"),
                        changeReason = "개찰일시 변경",
                        noticePublishedAt = LocalDateTime.parse("2026-08-11T09:00:00"),
                        current = true,
                    ),
                    BidNoticeCorrectionRoundResult.Item(42L, "R26BK00000285", "000", null, null, null, false),
                ),
            ),
        ).`when`(useCase).get(BidNoticeCorrectionRoundQuery(43L))

        mockMvc
            .perform(get("/api/v1/bid-notices/43/correction-rounds"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data", aMapWithSize<String, Any>(1)))
            .andExpect(jsonPath("$.data.items[0]", aMapWithSize<String, Any>(7)))
            .andExpect(jsonPath("$.data.items[0].bidNoticeId").value(43))
            .andExpect(jsonPath("$.data.items[0].bidNtceNo").value("R26BK00000285"))
            .andExpect(jsonPath("$.data.items[0].bidNtceOrd").value("001"))
            .andExpect(jsonPath("$.data.items[0].noticeChangedAt").value("2026-08-11T14:30:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].changeReason").value("개찰일시 변경"))
            .andExpect(jsonPath("$.data.items[0].noticePublishedAt").value("2026-08-11T09:00:00+09:00"))
            .andExpect(jsonPath("$.data.items[0].current").value(true))
            .andExpect(jsonPath("$.data.items[1]", aMapWithSize<String, Any>(7)))
            .andExpect(jsonPath("$.data.items[1].bidNtceOrd").value("000"))
            .andExpect(jsonPath("$.data.items[1].noticeChangedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.items[1].changeReason").value(nullValue()))
            .andExpect(jsonPath("$.data.items[1].current").value(false))
    }

    @Test
    @DisplayName("기준 공고가 없거나 비공개면 공고 상세와 같은 404를 반환한다")
    fun get_missingNotice_returnsNotFound() {
        doThrow(MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다."))
            .`when`(useCase)
            .get(BidNoticeCorrectionRoundQuery(404L))

        mockMvc
            .perform(get("/api/v1/bid-notices/404/correction-rounds"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("C003"))
    }
}
