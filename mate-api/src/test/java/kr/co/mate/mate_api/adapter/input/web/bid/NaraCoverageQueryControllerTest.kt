package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageDateSummary
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageDayResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryContext
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageRangeResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageSummary
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageQueryStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate

@WebMvcTest(
    NaraCoverageQueryController::class,
    properties = ["mate.internal-api.ingestion-token=mat225-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraCoverageQueryControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var useCase: NaraCoverageQueryUseCase
    private val date = LocalDate.parse("2026-09-09")
    private val asOf = Instant.parse("2026-09-10T00:00:00Z")
    private val path = "/api/v1/admin/nara/collection-coverage"

    @Test fun `range exposes selected group clock explicit unknown and duration semantics`() {
        doAnswer {
            val query = it.getArgument<NaraCoverageQuery>(0)
            assertThat(query.businessType).isEqualTo(BidType.CONSTRUCTION)
            NaraCoverageRangeResult(
                context(query),
                listOf(
                    NaraCoverageDateSummary(
                        date,
                        NaraCoverageSummary(NaraCoverageQueryStatus.MISSING, 3600, 3600, 0, 3600, 2),
                    ),
                ),
            )
        }.`when`(useCase).getRange(anyQuery())
        mvc
            .perform(
                get(path)
                    .param("startDate", "$date")
                    .param("endDate", "$date")
                    .param("businessType", "CONSTRUCTION")
                    .header("Authorization", "Bearer mat225-test-only"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.timeZone").value("Asia/Seoul"))
            .andExpect(jsonPath("$.data.selection.expectedGroups.length()").value(2))
            .andExpect(jsonPath("$.data.autoRecoveryConfigured").value(false))
            .andExpect(jsonPath("$.data.days[0].listCoverage.operation").value("BID_NOTICE_LIST"))
            .andExpect(jsonPath("$.data.days[0].listCoverage.missingDurationSeconds").value(3600))
            .andExpect(jsonPath("$.data.days[0].detailAcquisition.status").value("UNKNOWN"))
            .andExpect(jsonPath("$.data.days[0].detailAcquisition.counts").isEmpty)
    }

    @Test fun `day binding keeps same inclusive selection and all groups when business absent`() {
        doAnswer {
            val query = it.getArgument<NaraCoverageQuery>(0)
            assertThat(query.startDate).isEqualTo(date)
            assertThat(query.endDate).isEqualTo(date)
            assertThat(query.expectedGroups).hasSize(6)
            NaraCoverageDayResult(context(query), date, emptyList(), emptyList())
        }.`when`(useCase).getDay(anyQuery())
        mvc
            .perform(get("$path/days/$date").header("Authorization", "Bearer mat225-test-only"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.selection.endDate").value("$date"))
            .andExpect(jsonPath("$.data.evidence").isArray)
    }

    @Test fun `missing and invalid credentials never reach query`() {
        mvc.perform(get("$path/days/$date")).andExpect(status().isUnauthorized)
        mvc
            .perform(get("$path/days/$date").header("Authorization", "Bearer invalid-test-only"))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(useCase)
    }

    @Test fun `bad dates reject before use case and bounded query error remains NCC400`() {
        mvc
            .perform(
                get(path)
                    .param("startDate", "$date")
                    .param("endDate", "${date.plusDays(93)}")
                    .header("Authorization", "Bearer mat225-test-only"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("NCC007"))
        verifyNoInteractions(useCase)
        doAnswer { throw MateException(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED) }.`when`(useCase).getDay(anyQuery())
        mvc
            .perform(get("$path/days/$date").header("Authorization", "Bearer mat225-test-only"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("NCC008"))
    }

    private fun context(query: NaraCoverageQuery) =
        NaraCoverageQueryContext(asOf, query.startDate, query.endDate, query.expectedGroups, false, null)

    private fun anyQuery(): NaraCoverageQuery = any(NaraCoverageQuery::class.java) ?: NaraCoverageQuery(date, date)
}
