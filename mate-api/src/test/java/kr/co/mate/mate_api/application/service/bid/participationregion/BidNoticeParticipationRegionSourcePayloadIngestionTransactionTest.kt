package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeParticipationRegionSourcePayloadIngestionTransactionTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var service: BidNoticeParticipationRegionSourcePayloadIngestionService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    @MockitoBean
    private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("신규 접수는 Job과 원문 JSON을 한 건씩 저장하고 중복 접수는 연결 원문을 반환한다")
    fun ingest_sameRequestKey_persistsOnceAndReturnsDuplicate() {
        val command = command()

        val created = service.ingest(command)
        val duplicate = service.ingest(command)

        assertThat(created.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.sourcePayloadId).isEqualTo(created.sourcePayloadId)
        assertThat(rowCount("nara_source_payload_processing_jobs")).isEqualTo(1)
        assertThat(rowCount("bid_notice_participation_region_source_payloads")).isEqualTo(1)
        verify(dispatcher, times(1)).dispatch(anyJobId())
    }

    @Test
    @DisplayName("같은 requestKey를 동시에 접수해도 한 요청만 저장하고 다른 요청은 기존 원문을 반환한다")
    fun ingest_sameRequestKey_concurrentlyPersistsOnceAndReturnsDuplicate() {
        val command = command(requestKey = "concurrent-${UUID.randomUUID()}")
        val executor = Executors.newFixedThreadPool(2)

        try {
            val results =
                executor
                    .invokeAll(
                        listOf(
                            Callable { service.ingest(command) },
                            Callable { service.ingest(command) },
                        ),
                    ).map { it.get() }

            assertThat(results)
                .extracting<Boolean> { it.duplicate }
                .containsExactlyInAnyOrder(false, true)
            assertThat(results.filter { !it.duplicate }.single().sourcePayloadId)
                .isEqualTo(results.filter { it.duplicate }.single().sourcePayloadId)
            assertThat(rowCount("nara_source_payload_processing_jobs")).isEqualTo(1)
            assertThat(rowCount("bid_notice_participation_region_source_payloads")).isEqualTo(1)
            verify(dispatcher, times(1)).dispatch(anyJobId())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    @DisplayName("원문 JSON INSERT가 실패하면 같은 transaction에서 먼저 저장한 Job도 rollback된다")
    fun ingest_payloadInsertFailure_rollsBackJob() {
        val requestKey = "rollback-${UUID.randomUUID()}"

        assertThatThrownBy {
            service.ingest(command(requestKey = requestKey, source = "X".repeat(31)))
        }.isInstanceOf(RuntimeException::class.java)

        assertThat(jobCount(requestKey)).isZero()
        assertThat(payloadCount(requestKey)).isZero()
        verify(dispatcher, never()).dispatch(anyJobId())
    }

    @Test
    @DisplayName("삭제된 Job의 requestKey는 정상 중복으로 반환하지 않는다")
    fun ingest_deletedJob_throwsReuseConflict() {
        val command = command()
        service.ingest(command)
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = CURRENT_TIMESTAMP WHERE request_key = ?",
            command.requestKey,
        )

        assertThatThrownBy { service.ingest(command) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(NaraSourcePayloadErrorCode.DELETED_REQUEST_KEY_REUSE_NOT_ALLOWED)
            }

        assertThat(rowCount("nara_source_payload_processing_jobs")).isEqualTo(1)
        assertThat(rowCount("bid_notice_participation_region_source_payloads")).isEqualTo(1)
    }

    private fun command(
        requestKey: String = "ingest-${UUID.randomUUID()}",
        source: String = "NARA",
    ): BidNoticeParticipationRegionSourcePayloadIngestCommand =
        BidNoticeParticipationRegionSourcePayloadIngestCommand(
            source = source,
            operation = "getBidPblancListInfoPrtcptPsblRgn",
            requestKey = requestKey,
            bidNtceNo = "R25BK00989566",
            bidNtceOrd = "000",
            requestParams = jsonMapper.readTree("""{"pageNo":"1"}"""),
            payloadJson =
                jsonMapper.readTree(
                    """
                    {"response":{"header":{"resultCode":"00"},"body":{"items":{"item":{
                      "bidNtceNo":"R25BK00989566",
                      "bidNtceOrd":"000",
                      "lmtSno":"1",
                      "prtcptPsblRgnNm":"광주광역시"
                    }}}}}
                    """.trimIndent(),
                ),
            fetchedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
            requestScope = BidNoticeParticipationRegionRequestScope.BID_NOTICE,
            collectionRunId = null,
            collectionOperation = null,
        )

    private fun rowCount(table: String): Int = requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java))

    private fun jobCount(requestKey: String): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM nara_source_payload_processing_jobs WHERE request_key = ?",
                Int::class.java,
                requestKey,
            ),
        )

    private fun payloadCount(requestKey: String): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_participation_region_source_payloads WHERE request_key = ?",
                Int::class.java,
                requestKey,
            ),
        )

    private fun anyJobId(): Long = org.mockito.ArgumentMatchers.anyLong()
}
