package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bidanalysis.StoredBidOpeningFixture.Bid
import kr.co.mate.mate_api.application.service.bid.analysis.BidForecastScoringTargetFinder
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 예측 저장과 채점 차례 정리는 서로 다른 연결에서 겹치므로, 실제로 커밋하는 두 트랜잭션으로 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidForecastScoringQueueConcurrencyTest {
    @Autowired
    private lateinit var targets: BidForecastScoringTargetFinder

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        inFixtureTransaction { fixture ->
            fixture.insertAgency(AGENCY, "합성 동시 실행 기관")
            fixture.insertOpening(RESULT, OPENED_AT, listOf(Bid(bidderId = null, openingRank = 1, combinationCount = 1)), agencyId = AGENCY)
        }
        jdbc.update("UPDATE bid_forecast_scoring_queue SET queued_at = queued_at - INTERVAL '61 minutes' WHERE bid_result_id = ?", RESULT)
    }

    @AfterEach
    fun tearDown() {
        inFixtureTransaction {
            jdbc.update("DELETE FROM bid_forecast_scoring_queue WHERE bid_result_id = ?", RESULT)
            jdbc.update("DELETE FROM bid_notice_rate_forecasts WHERE bid_notice_id = ?", NOTICE)
            jdbc.update("DELETE FROM bid_opening_analyses WHERE bid_result_id = ?", RESULT)
            jdbc.update("DELETE FROM bid_notices WHERE id = ?", NOTICE)
            jdbc.update("DELETE FROM bid_opening_agencies WHERE id = ?", AGENCY)
        }
    }

    @Test
    fun `예측을 저장하는 중인 개찰은 기다리지 않고 건너뛰며 저장이 끝나면 채점한다`() {
        inFixtureTransaction { fixture ->
            fixture.insertForecast(NOTICE)

            assertThat(findDueInOtherTransaction()).doesNotContain(RESULT)
        }

        assertThat(findDueInOtherTransaction()).contains(RESULT)
    }

    private fun findDueInOtherTransaction(): List<Long> =
        CompletableFuture
            .supplyAsync { targets.findDue(limit = 10).map { it.bidResultId } }
            .get(10, TimeUnit.SECONDS)

    private fun inFixtureTransaction(action: (StoredBidOpeningFixture) -> Unit) =
        TransactionTemplate(transactionManager).executeWithoutResult { action(StoredBidOpeningFixture(jdbc)) }

    private companion object {
        const val AGENCY = 990_001
        const val RESULT = 990_001L
        const val NOTICE = RESULT + 1_000
        private val OPENED_AT = OffsetDateTime.parse("2026-12-25T00:00:00Z")
    }
}
