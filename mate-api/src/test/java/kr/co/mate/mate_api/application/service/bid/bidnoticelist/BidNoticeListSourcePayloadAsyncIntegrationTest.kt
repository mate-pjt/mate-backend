package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadJobHandler
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(
    properties = [
        "mate.internal-api.token-required=false",
        "mate.source-payload.async-concurrency=1",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Isolated("비동기 worker와 TRUNCATE 기반 공유 DB 상태를 다른 통합 테스트에서 격리한다")
class BidNoticeListSourcePayloadAsyncIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var jobHandler: BidNoticeListSourcePayloadJobHandler

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("공통 worker가 처리 중이어도 HTTP 응답은 commit 후 먼저 반환된다")
    fun ingest_workerBlocked_returnsCommittedResponseBeforeProcessingCompletes() {
        val requestKey = "request-key-${System.nanoTime()}"
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val httpExecutor = Executors.newSingleThreadExecutor()
        doAnswer { invocation ->
            workerStarted.countDown()
            check(releaseWorker.await(2, TimeUnit.SECONDS)) { "테스트 worker 대기가 시간 내에 해제되지 않았습니다." }
            invocation.callRealMethod()
        }.`when`(jobHandler).prepare(anyClaim())

        try {
            val response =
                httpExecutor.submit {
                    mockMvc
                        .perform(
                            post("/internal/v1/nara/source-payloads")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validRequestJson(requestKey)),
                        ).andExpect(status().isCreated)
                        .andExpect(jsonPath("$.data.requestKey").value(requestKey))
                        .andExpect(jsonPath("$.data.status").value(NaraSourcePayloadJobStatus.RECEIVED.name))
                        .andExpect(jsonPath("$.data.duplicate").value(false))
                }

            assertThat(workerStarted.await(2, TimeUnit.SECONDS)).isTrue()
            response.get(1, TimeUnit.SECONDS)
            assertThat(findJobStatus(requestKey)).isEqualTo(NaraSourcePayloadJobStatus.PROCESSING.name)
            assertThat(findLinkedPayloadCount(requestKey)).isOne()

            releaseWorker.countDown()
            assertThat(awaitJobStatus(requestKey, NaraSourcePayloadJobStatus.PROCESSED.name)).isTrue()
        } finally {
            releaseWorker.countDown()
            httpExecutor.shutdownNow()
            httpExecutor.awaitTermination(2, TimeUnit.SECONDS)
        }
    }

    @ParameterizedTest
    @EnumSource(NaraSourceOperation::class)
    @DisplayName("HTTP로 받은 공사·물품·용역 공고는 비동기 처리 후 해당 유형으로 저장된다")
    fun ingest_allBusinessTypes_persistsDerivedBusinessType(operation: NaraSourceOperation) {
        val requestKey = "request-key-${operation.name}-${System.nanoTime()}"
        val bidNtceNo = "A-${operation.bidType.ordinal}-${System.nanoTime().toString().takeLast(12)}"

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey, operation, validItemJson(bidNtceNo, operation.bidType))),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.requestKey").value(requestKey))

        assertThat(awaitJobStatus(requestKey, NaraSourcePayloadJobStatus.PROCESSED.name))
            .withFailMessage("비동기 Job 최종 상태=%s", findJobStatus(requestKey))
            .isTrue()
        assertThat(findJobBusinessType(requestKey)).isEqualTo(operation.bidType.name)
        assertThat(findBidNoticeBusinessType(bidNtceNo)).isEqualTo(operation.bidType.name)

        val collectionState = findCollectionState(bidNtceNo)
        assertThat(collectionState["base_amount_count"]).isEqualTo(1L)
        assertThat(collectionState["a_value_count"]).isEqualTo(1L)
        if (operation.bidType == BidType.CONSTRUCTION) {
            assertThat(collectionState["base_amount_next_check_at"]).isNotNull()
        } else {
            assertThat(collectionState["base_amount_next_check_at"]).isNull()
        }
        assertThat(collectionState["a_value_next_check_at"]).isNull()
    }

    @Test
    @DisplayName("변경공고 원문은 비동기 처리 후 상태·변경 시각·원문 사유를 함께 저장한다")
    fun ingest_modifiedNotice_persistsChangeMetadata() {
        val requestKey = "request-key-change-${System.nanoTime()}"
        val bidNtceNo = "CHANGE-${System.nanoTime().toString().takeLast(12)}"
        val itemJson =
            validItemJson(
                bidNtceNo = bidNtceNo,
                businessType = BidType.CONSTRUCTION,
                noticeKindName = "변경공고",
                additionalFields =
                    """
                    "chgDt": "2026-08-11 14:30:00",
                    "chgNtceRsn": "  공동수급협정서 접수 여부 변경  ",
                    """.trimIndent(),
            )

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey, itemJson = itemJson)),
            ).andExpect(status().isCreated)

        assertThat(awaitJobStatus(requestKey, NaraSourcePayloadJobStatus.PROCESSED.name)).isTrue()
        val row = findBidNoticeChangeMetadata(bidNtceNo)
        assertThat(row["status"]).isEqualTo("MODIFIED")
        assertThat((row["notice_changed_at"] as Timestamp).toInstant())
            .isEqualTo(OffsetDateTime.parse("2026-08-11T14:30:00+09:00").toInstant())
        assertThat(row["change_reason"]).isEqualTo("  공동수급협정서 접수 여부 변경  ")
    }

    @Test
    @DisplayName("긴 잘못된 공고 종류와 정상 item이 섞여도 정상 공고를 저장하고 실패를 기록한다")
    fun ingest_longInvalidNoticeKindWithValidItem_partiallyProcessesBatch() {
        val requestKey = "request-key-partial-${System.nanoTime()}"
        val invalidNoticeNo = "INVALID-${System.nanoTime().toString().takeLast(12)}"
        val validNoticeNo = "VALID-${System.nanoTime().toString().takeLast(12)}"
        val invalidNoticeKind = "임의공고".repeat(300)
        val items =
            validItemJson(invalidNoticeNo, BidType.CONSTRUCTION, noticeKindName = invalidNoticeKind) +
                "," +
                validItemJson(validNoticeNo, BidType.CONSTRUCTION)

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey, itemJson = items)),
            ).andExpect(status().isCreated)

        assertThat(awaitJobStatus(requestKey, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED.name)).isTrue()
        assertThat(countBidNotice(invalidNoticeNo)).isZero()
        assertThat(countBidNotice(validNoticeNo)).isOne()
        val failure = findFailure(requestKey)
        assertThat(failure["error_code"]).isEqualTo("INVALID_NOTICE_KIND")
        assertThat(failure["error_field"]).isEqualTo("ntceKindNm")
        assertThat(failure["source_item_key"]).isEqualTo("$invalidNoticeNo:00")
    }

    private fun findJobStatus(requestKey: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM nara_source_payload_processing_jobs WHERE request_key = ?",
            String::class.java,
            requestKey,
        )

    private fun findJobBusinessType(requestKey: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT business_type FROM nara_source_payload_processing_jobs WHERE request_key = ?",
            String::class.java,
            requestKey,
        )

    private fun findBidNoticeBusinessType(bidNtceNo: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT bid_type FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'",
            String::class.java,
            bidNtceNo,
        )

    private fun findBidNoticeChangeMetadata(bidNtceNo: String): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT status, notice_changed_at, change_reason FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'",
            bidNtceNo,
        )

    private fun countBidNotice(bidNtceNo: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'",
            Int::class.java,
            bidNtceNo,
        ) ?: 0

    private fun findFailure(requestKey: String): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT failure.error_code, failure.error_field, failure.source_item_key
            FROM bid_notice_source_payload_failures failure
            JOIN bid_notice_source_payloads payload ON payload.id = failure.source_payload_id
            JOIN nara_source_payload_processing_jobs job ON job.id = payload.processing_job_id
            WHERE job.request_key = ?
            """.trimIndent(),
            requestKey,
        )

    private fun findCollectionState(bidNtceNo: String): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT COUNT(DISTINCT base_amount.id) AS base_amount_count,
                   COUNT(DISTINCT a_value.id) AS a_value_count,
                   MAX(base_amount.next_check_at) AS base_amount_next_check_at,
                   MAX(a_value.next_check_at) AS a_value_next_check_at
            FROM bid_notices notice
            LEFT JOIN bid_notice_base_amount_collection_states base_amount ON base_amount.bid_notice_id = notice.id
            LEFT JOIN bid_notice_a_values a_value ON a_value.bid_notice_id = notice.id
            WHERE notice.bid_ntce_no = ?
              AND notice.bid_ntce_ord = '00'
            """.trimIndent(),
            bidNtceNo,
        )

    private fun anyClaim(): NaraSourcePayloadJobClaimResult =
        any(NaraSourcePayloadJobClaimResult::class.java)
            ?: NaraSourcePayloadJobClaimResult(
                jobId = 0L,
                payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                requestKey = "matcher-placeholder",
                processingToken = UUID(0L, 0L),
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = 1,
                processingStartedAt = OffsetDateTime.parse("2026-07-15T00:00:00Z"),
                itemCount = 0,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )

    private fun awaitJobStatus(
        requestKey: String,
        expectedStatus: String,
    ): Boolean {
        val deadline = Instant.now().plus(Duration.ofSeconds(3))
        while (Instant.now().isBefore(deadline)) {
            val status =
                jdbcTemplate.queryForObject(
                    "SELECT status FROM nara_source_payload_processing_jobs WHERE request_key = ?",
                    String::class.java,
                    requestKey,
                )
            if (status == expectedStatus) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun findLinkedPayloadCount(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM bid_notice_source_payloads payload
            JOIN nara_source_payload_processing_jobs job ON job.id = payload.processing_job_id
            WHERE job.request_key = ?
            """.trimIndent(),
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun validRequestJson(
        requestKey: String,
        operation: NaraSourceOperation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
        itemJson: String? = null,
    ): String {
        val items = itemJson?.let { "[$it]" } ?: "[]"
        return """
            {
              "source": "NARA",
              "operation": "${operation.name}",
              "collectionMode": "INCREMENTAL",
              "requestKey": "$requestKey",
              "requestParams": {"inqryDiv": "1", "pageNo": 1, "numOfRows": 100},
              "payloadJson": {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":$items}}}},
              "fetchedAt": "2026-06-18T03:00:00+09:00"
            }
            """.trimIndent()
    }

    private fun validItemJson(
        bidNtceNo: String,
        businessType: BidType,
        noticeKindName: String = "등록공고",
        additionalFields: String = "",
    ): String =
        """
        {
          "bidNtceNo": "$bidNtceNo",
          "bidNtceOrd": "00",
          "bidNtceNm": "${businessType.description} 비동기 통합 테스트 공고",
          "bidNtceDt": "2026-06-18 02:00:00",
          "bidQlfctRgstDt": "2026-06-18 18:00:00",
          "cntrctCnclsMthdNm": "제한경쟁",
          "sucsfbidMthdNm": "적격심사",
          "bsnsDivNm": "${businessType.description}",
          "ntceKindNm": "$noticeKindName",
          "rgstDt": "2026-06-18 02:00:00",
          $additionalFields
          "bidBeginDt": "2026-06-18 03:00:00",
          "bidClseDt": "2026-06-19 03:00:00",
          "opengDt": "2026-06-20 03:00:00",
          "asignBdgtAmt": "1000",
          "presmptPrce": "2000"
        }
        """.trimIndent()
}
