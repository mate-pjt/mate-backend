package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionService
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class BidNoticeListSourcePayloadUniqueConflictIntegrationTest {
    @Autowired
    private lateinit var service: BidNoticeListSourcePayloadIngestionService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @AfterEach
    fun cleanUp() {
        jdbcTemplate.update(
            "DELETE FROM bid_notice_source_payloads WHERE request_key = ?",
            REQUEST_KEY,
        )
    }

    @DisplayName("같은 requestKey 동시 요청은 예외 없이 한 row만 저장하고 duplicate 성공으로 수렴한다")
    @Test
    fun ingest_concurrentSameRequestKey_returnsDuplicateAndKeepsSingleRow() {
        val executor = Executors.newFixedThreadPool(2)
        val startGate = CountDownLatch(1)

        try {
            val futures =
                List(2) {
                    executor.submit(
                        Callable<BidNoticeListSourcePayloadIngestResult> {
                            check(startGate.await(10, TimeUnit.SECONDS)) {
                                "동시 요청 시작 신호를 기다리다 timeout이 발생했습니다."
                            }
                            service.ingest(createCommand())
                        },
                    )
                }

            startGate.countDown()
            val responses = futures.map { it.get(30, TimeUnit.SECONDS) }

            assertThat(responses.map { it.id }.distinct()).hasSize(1)
            assertThat(responses.map { it.requestKey }.distinct()).containsExactly(REQUEST_KEY)
            assertThat(responses.map { it.duplicate }).containsExactlyInAnyOrder(false, true)
            assertThat(countRowsByRequestKey()).isOne()
        } finally {
            executor.shutdownNow()
        }
    }

    private fun countRowsByRequestKey(): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payloads WHERE request_key = ?",
            Int::class.java,
            REQUEST_KEY,
        ) ?: 0

    private fun createCommand(): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = SourceCollectionMode.INCREMENTAL,
            requestKey = REQUEST_KEY,
            requestParams = jsonMapper.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":100}"""),
            payloadJson = jsonMapper.readTree("""{"response":{"body":{"items":{"item":[]}}}}"""),
            fetchedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00"),
        )

    companion object {
        private const val REQUEST_KEY = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:unique-conflict"
    }
}
