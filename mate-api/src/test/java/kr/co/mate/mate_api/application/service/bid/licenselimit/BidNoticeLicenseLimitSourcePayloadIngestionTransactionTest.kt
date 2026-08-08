package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraSourcePayloadErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeLicenseLimitSourcePayloadIngestionTransactionTest {
    @Autowired
    private lateinit var service: BidNoticeLicenseLimitSourcePayloadIngestionService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoBean
    private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    @MockitoBean
    private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @MockitoSpyBean
    private lateinit var processingJobPort: NaraSourcePayloadProcessingJobPort

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("신규 접수는 Job과 원문을 한 번 저장하고 중복 접수는 같은 원문을 반환한다")
    fun ingest_sameRequestKey_persistsOnceAndReturnsDuplicate() {
        val command = command()

        val created = service.ingest(command)
        val duplicate = service.ingest(command)

        assertThat(created.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.sourcePayloadId).isEqualTo(created.sourcePayloadId)
        assertThat(rowCount("nara_source_payload_processing_jobs")).isOne()
        assertThat(rowCount("bid_notice_license_limit_source_payloads")).isOne()
        verify(dispatcher, times(1)).dispatch(anyLong())
    }

    @Test
    @DisplayName("같은 requestKey 동시 접수도 Job과 원문을 한 건만 만든다")
    fun ingest_sameRequestKeyConcurrently_persistsOnce() {
        val command = command(requestKey = "concurrent-${UUID.randomUUID()}")
        val executor = Executors.newFixedThreadPool(2)
        val bothRequestsObservedMissingJob = CountDownLatch(2)
        doAnswer { invocation ->
            val existingJob = invocation.callRealMethod()
            if (existingJob == null) {
                bothRequestsObservedMissingJob.countDown()
                check(bothRequestsObservedMissingJob.await(2, TimeUnit.SECONDS)) {
                    "두 동시 요청이 기존 Job 부재를 함께 확인하지 못했습니다."
                }
            }
            existingJob
        }.`when`(processingJobPort).findByRequestKeyIncludingDeleted(command.requestKey)

        try {
            val results =
                executor
                    .invokeAll(
                        listOf(
                            Callable { service.ingest(command) },
                            Callable { service.ingest(command) },
                        ),
                    ).map { it.get() }

            assertThat(results).extracting<Boolean> { it.duplicate }.containsExactlyInAnyOrder(false, true)
            assertThat(results.map { it.sourcePayloadId }).containsOnly(results.first().sourcePayloadId)
            assertThat(rowCount("nara_source_payload_processing_jobs")).isOne()
            assertThat(rowCount("bid_notice_license_limit_source_payloads")).isOne()
            verify(dispatcher, times(1)).dispatch(anyLong())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    @DisplayName("원문 INSERT 실패는 먼저 저장한 Job까지 rollback하고 이벤트를 제출하지 않는다")
    fun ingest_payloadInsertFailure_rollsBackJob() {
        val requestKey = "rollback-${UUID.randomUUID()}"

        assertThatThrownBy {
            service.ingest(command(requestKey = requestKey, source = "X".repeat(31)))
        }.isInstanceOf(RuntimeException::class.java)

        assertThat(jobCount(requestKey)).isZero()
        assertThat(payloadCount(requestKey)).isZero()
        verify(dispatcher, never()).dispatch(anyLong())
    }

    @Test
    @DisplayName("삭제된 Job의 requestKey는 정상 중복으로 재사용하지 않는다")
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
    }

    private fun command(
        requestKey: String = "ingest-${UUID.randomUUID()}",
        source: String = "NARA",
    ) = BidNoticeLicenseLimitSourcePayloadIngestCommand(
        source = source,
        operation = "getBidPblancListInfoLicenseLimit",
        requestKey = requestKey,
        bidNtceNo = "R25BK00989566",
        bidNtceOrd = "000",
        requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
        payloadJson =
            jsonMapper.readTree(
                """
                {"response":{"header":{"resultCode":"00"},"body":{"items":{"item":{
                  "bidNtceNo":"R25BK00989566","bidNtceOrd":"000","lmtGrpNo":"1","lmtSno":"1"
                }}}}}
                """.trimIndent(),
            ),
        fetchedAt = OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
        requestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
    )

    private fun rowCount(tableName: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java))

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
                "SELECT COUNT(*) FROM bid_notice_license_limit_source_payloads WHERE request_key = ?",
                Int::class.java,
                requestKey,
            ),
        )
}
