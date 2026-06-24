package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(
    properties = [
        "mate.internal-api.token-required=false",
        "mate.source-payload.async-concurrency=1",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, SourcePayloadAsyncIntegrationTestConfiguration::class)
class SourcePayloadAsyncIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var recordingProcessingUseCase: RecordingSourcePayloadProcessingUseCase

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        recordingProcessingUseCase.reset()
    }

    @AfterEach
    fun tearDown() {
        recordingProcessingUseCase.release()
    }

    @Test
    @DisplayName("신규 source payload HTTP 저장 요청은 정규화 완료를 기다리지 않고 async executor에서 처리한다")
    fun ingest_newPayload_returnsBeforeAsyncProcessingCompletes() {
        val requestKey = "request-key-${System.nanoTime()}"

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey)),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.requestKey").value(requestKey))
            .andExpect(jsonPath("$.data.status").value(SourcePayloadStatus.RECEIVED.name))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        assertThat(recordingProcessingUseCase.awaitStarted()).isTrue()
        assertThat(recordingProcessingUseCase.completed.get()).isFalse()
        assertThat(recordingProcessingUseCase.processedId.get()).isEqualTo(findSourcePayloadId(requestKey))
        assertThat(recordingProcessingUseCase.threadName.get()).startsWith("source-payload-")
        assertThat(recordingProcessingUseCase.threadName.get()).isNotEqualTo(Thread.currentThread().name)

        recordingProcessingUseCase.release()

        assertThat(recordingProcessingUseCase.awaitCompleted()).isTrue()
    }

    private fun findSourcePayloadId(requestKey: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM bid_notice_source_payloads WHERE request_key = ?",
                Long::class.java,
                requestKey,
            ),
        )

    private fun validRequestJson(requestKey: String): String =
        """
        {
          "source": "NARA",
          "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
          "collectionMode": "INCREMENTAL",
          "requestKey": "$requestKey",
          "requestParams": {"pageNo": 1, "numOfRows": 100},
          "payloadJson": {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}},
          "fetchedAt": "2026-06-18T03:00:00+09:00"
        }
        """.trimIndent()
}

@TestConfiguration(proxyBeanMethods = false)
class SourcePayloadAsyncIntegrationTestConfiguration {
    @Bean
    @Primary
    fun recordingSourcePayloadProcessingUseCase(): RecordingSourcePayloadProcessingUseCase = RecordingSourcePayloadProcessingUseCase()
}

class RecordingSourcePayloadProcessingUseCase : SourcePayloadProcessingUseCase {
    private val started = AtomicReference(CountDownLatch(1))
    private val release = AtomicReference(CountDownLatch(1))
    private val finished = AtomicReference(CountDownLatch(1))
    val processedId = AtomicLong(-1)
    val threadName = AtomicReference("")
    val completed = AtomicBoolean(false)

    override fun process(sourcePayloadId: Long): SourcePayloadProcessResult {
        processedId.set(sourcePayloadId)
        threadName.set(Thread.currentThread().name)
        started.get().countDown()
        release.get().await(2, TimeUnit.SECONDS)
        completed.set(true)
        finished.get().countDown()

        return SourcePayloadProcessResult(
            sourcePayloadId = sourcePayloadId,
            processed = true,
            status = SourcePayloadStatus.PROCESSED,
            succeededItemCount = 0,
            failedItemCount = 0,
        )
    }

    fun reset() {
        processedId.set(-1)
        threadName.set("")
        completed.set(false)
        started.set(CountDownLatch(1))
        release.set(CountDownLatch(1))
        finished.set(CountDownLatch(1))
    }

    fun awaitStarted(): Boolean = started.get().await(2, TimeUnit.SECONDS)

    fun release() {
        release.get().countDown()
    }

    fun awaitCompleted(): Boolean = finished.get().await(2, TimeUnit.SECONDS)
}
