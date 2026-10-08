package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeListSourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.command.BidNoticeListSourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeListSourcePayloadFailureResolutionStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
// TRUNCATE CASCADE가 업종 seed까지 지우므로 다음 클래스가 이 DB를 재사용하지 않게 한다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BidNoticeListSourcePayloadFailurePersistenceAdapterTest {
    @Autowired
    private lateinit var failurePort: BidNoticeListSourcePayloadFailurePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("항목 실패는 오류 정보와 원문 항목 JSON을 OPEN 상태로 저장한다")
    fun saveFailures_newFailure_persistsErrorDetails() {
        val sourcePayloadId = insertSourcePayload("failure:new")

        failurePort.saveFailures(listOf(failureCommand(sourcePayloadId, "OLD:00", "OLD_ERROR")))

        val failure = findFailure(sourcePayloadId)
        assertThat(failure["source_item_key"]).isEqualTo("OLD:00")
        assertThat(failure["error_code"]).isEqualTo("OLD_ERROR")
        assertThat(failure["error_field"]).isEqualTo("bidNtceOrd")
        assertThat(failure["error_message"]).isEqualTo("공고 항목이 올바르지 않습니다.")
        assertThat(failure["raw_item_json"].toString()).contains("20260715-001")
        assertThat(failure["resolution_status"]).isEqualTo(BidNoticeListSourcePayloadFailureResolutionStatus.OPEN.name)
        assertThat(failure["resolved_at"]).isNull()
    }

    @Test
    @DisplayName("같은 원문 ID와 itemIndex는 기존 실패 row를 갱신하고 OPEN으로 되돌린다")
    fun saveFailures_sameItem_updatesExistingFailureIdempotently() {
        val sourcePayloadId = insertSourcePayload("failure:update")
        failurePort.saveFailures(listOf(failureCommand(sourcePayloadId, "OLD:00", "OLD_ERROR")))
        jdbcTemplate.update(
            """
            UPDATE bid_notice_source_payload_failures
            SET resolution_status = ?, resolved_at = ?
            WHERE source_payload_id = ? AND item_index = 1
            """.trimIndent(),
            BidNoticeListSourcePayloadFailureResolutionStatus.RESOLVED.name,
            OffsetDateTime.parse("2026-07-15T11:00:00+09:00"),
            sourcePayloadId,
        )

        failurePort.saveFailures(listOf(failureCommand(sourcePayloadId, "NEW:01", "NEW_ERROR")))

        val failure = findFailure(sourcePayloadId)
        assertThat(failureCount(sourcePayloadId)).isOne()
        assertThat(failure["source_item_key"]).isEqualTo("NEW:01")
        assertThat(failure["error_code"]).isEqualTo("NEW_ERROR")
        assertThat(failure["resolution_status"]).isEqualTo(BidNoticeListSourcePayloadFailureResolutionStatus.OPEN.name)
        assertThat(failure["resolved_at"]).isNull()
    }

    @Test
    @DisplayName("항목 실패 메시지가 DB 한도를 초과하면 1000자로 제한해 저장한다")
    fun saveFailures_errorMessageOverLimit_truncatesToColumnLimit() {
        val sourcePayloadId = insertSourcePayload("failure:long-message")
        val longMessage = "가".repeat(1_001)

        failurePort.saveFailures(
            listOf(
                failureCommand(
                    sourcePayloadId = sourcePayloadId,
                    sourceItemKey = "LONG:00",
                    errorCode = "LONG_ERROR",
                    errorMessage = longMessage,
                ),
            ),
        )

        assertThat(findFailure(sourcePayloadId)["error_message"])
            .isEqualTo(longMessage.take(1_000))
    }

    @Test
    @DisplayName("실패 row의 원문 FK와 itemIndex 제약은 유지된다")
    fun saveFailures_invalidParentOrIndex_isRejected() {
        assertThatThrownBy { failurePort.saveFailures(listOf(failureCommand(Long.MAX_VALUE, "MISSING", "MISSING_PARENT"))) }
            .isInstanceOf(DataAccessException::class.java)

        val sourcePayloadId = insertSourcePayload("failure:negative-index")
        assertThatThrownBy {
            failurePort.saveFailures(listOf(failureCommand(sourcePayloadId, "NEGATIVE", "NEGATIVE_INDEX", itemIndex = -1)))
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertSourcePayload(requestKey: String): Long {
        val jobId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, business_type, query_type, status, item_count
                )
                VALUES ('BID_NOTICE_LIST', ?, 'CONSTRUCTION', 'REGISTERED_AT', 'RECEIVED', 1)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
            ) ?: error("테스트 공통 Job을 저장할 수 없습니다.")
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_source_payloads (
                processing_job_id, source, operation, collection_mode, request_key,
                request_params, payload_json, fetched_at, item_count
            ) VALUES (?, 'NARA', 'getBidPblancListInfoServc', 'INCREMENTAL', ?, '{}', '{}', ?, 1)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            requestKey,
            OffsetDateTime.parse("2026-07-15T10:00:00+09:00"),
        ) ?: error("테스트 공고 목록 원문을 저장할 수 없습니다.")
    }

    private fun failureCommand(
        sourcePayloadId: Long,
        sourceItemKey: String,
        errorCode: String,
        itemIndex: Int = 1,
        errorMessage: String = "공고 항목이 올바르지 않습니다.",
    ): BidNoticeListSourcePayloadFailureSaveCommand =
        BidNoticeListSourcePayloadFailureSaveCommand(
            sourcePayloadId = sourcePayloadId,
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            errorCode = errorCode,
            errorField = "bidNtceOrd",
            errorMessage = errorMessage,
            rawItemJson = jsonMapper.readTree("""{"bidNtceNo":"20260715-001"}"""),
        )

    private fun findFailure(sourcePayloadId: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_source_payload_failures WHERE source_payload_id = ? AND item_index = 1",
            sourcePayloadId,
        )

    private fun failureCount(sourcePayloadId: Long): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payload_failures WHERE source_payload_id = ?",
            Int::class.java,
            sourcePayloadId,
        ) ?: 0
}
