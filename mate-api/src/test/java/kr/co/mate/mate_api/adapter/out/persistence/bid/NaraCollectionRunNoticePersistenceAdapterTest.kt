package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(NaraCollectionRunNoticePersistenceAdapter::class, TestcontainersConfiguration::class, FixedClockConfiguration::class)
class NaraCollectionRunNoticePersistenceAdapterTest {
    @Autowired
    private lateinit var port: NaraCollectionRunNoticePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("수집 실행에서 발견한 공고를 실행-공고 연결 테이블에 저장한다")
    fun recordNotices_savesRunNoticeRows() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId = insertBidNoticeSourcePayload(collectionRunId)
        insertBidNotice("202607070001", "00", "첫 번째 공고")
        insertBidNotice("202607070002", "01", "두 번째 공고")

        val result =
            port.recordNotices(
                NaraCollectionRunNoticeRecordCommand(
                    collectionRunId = collectionRunId,
                    sourcePayloadId = sourcePayloadId,
                    noticeKeys =
                        listOf(
                            BidNoticeSourceKey("202607070001", "00"),
                            BidNoticeSourceKey("202607070002", "01"),
                        ),
                ),
            )

        assertThat(result.requestedCount).isEqualTo(2)
        assertThat(result.recordedCount).isEqualTo(2)
        assertThat(rowCount("nara_collection_run_notices")).isEqualTo(2)
        assertThat(storedNoticeKeys())
            .containsExactlyInAnyOrder("202607070001:00", "202607070002:01")
    }

    @Test
    @DisplayName("수집 실행에 활성 상태로 연결된 공고 key만 조회한다")
    fun findNoticeKeys_activeRunNotices_returnsNoticeKeys() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId = insertBidNoticeSourcePayload(collectionRunId)
        insertBidNotice("202607070001", "00", "첫 번째 공고")
        insertBidNotice("202607070002", "01", "두 번째 공고")
        port.recordNotices(
            NaraCollectionRunNoticeRecordCommand(
                collectionRunId = collectionRunId,
                sourcePayloadId = sourcePayloadId,
                noticeKeys = listOf(BidNoticeSourceKey("202607070001", "00"), BidNoticeSourceKey("202607070002", "01")),
            ),
        )

        val noticeKeys = port.findNoticeKeys(collectionRunId)

        assertThat(noticeKeys)
            .containsExactlyInAnyOrder(
                BidNoticeSourceKey("202607070001", "00"),
                BidNoticeSourceKey("202607070002", "01"),
            )
    }

    @Test
    @DisplayName("연결 공고가 없거나 soft-delete된 수집 실행은 빈 공고 key 집합을 반환한다")
    fun findNoticeKeys_noActiveRunNotices_returnsEmptySet() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId = insertBidNoticeSourcePayload(collectionRunId)
        insertBidNotice("202607070001", "00", "첫 번째 공고")
        port.recordNotices(
            NaraCollectionRunNoticeRecordCommand(
                collectionRunId = collectionRunId,
                sourcePayloadId = sourcePayloadId,
                noticeKeys = listOf(BidNoticeSourceKey("202607070001", "00")),
            ),
        )
        jdbcTemplate.update(
            "UPDATE nara_collection_run_notices SET deleted_at = ? WHERE collection_run_id = ?",
            OffsetDateTime.parse("2026-07-07T11:00:00+09:00"),
            collectionRunId,
        )

        assertThat(port.findNoticeKeys(collectionRunId)).isEmpty()
        assertThat(port.findNoticeKeys(collectionRunId + 1)).isEmpty()
    }

    @Test
    @DisplayName("같은 실행에서 같은 공고를 다시 기록하면 중복 row를 만들지 않는다")
    fun recordNotices_sameRunAndNotice_ignoresDuplicate() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId = insertBidNoticeSourcePayload(collectionRunId)
        insertBidNotice("202607070001", "00", "첫 번째 공고")
        val command =
            NaraCollectionRunNoticeRecordCommand(
                collectionRunId = collectionRunId,
                sourcePayloadId = sourcePayloadId,
                noticeKeys = listOf(BidNoticeSourceKey("202607070001", "00")),
            )

        val first = port.recordNotices(command)
        val duplicate = port.recordNotices(command)

        assertThat(first.recordedCount).isEqualTo(1)
        assertThat(duplicate.requestedCount).isEqualTo(1)
        assertThat(duplicate.recordedCount).isZero()
        assertThat(rowCount("nara_collection_run_notices")).isEqualTo(1)
    }

    @Test
    @DisplayName("기록할 공고 목록이 비어 있으면 저장하지 않고 빈 결과를 반환한다")
    fun recordNotices_emptyNoticeKeys_returnsEmptyResult() {
        val result =
            port.recordNotices(
                NaraCollectionRunNoticeRecordCommand(
                    collectionRunId = 1,
                    sourcePayloadId = 1,
                    noticeKeys = emptyList(),
                ),
            )

        assertThat(result.requestedCount).isZero()
        assertThat(result.recordedCount).isZero()
        assertThat(rowCount("nara_collection_run_notices")).isZero()
    }

    @Test
    @DisplayName("요청한 공고 key 중 DB에 없는 공고가 있으면 연결 row를 저장하지 않는다")
    fun recordNotices_missingBidNoticeKey_throwsMateException() {
        val collectionRunId = insertCollectionRun()
        val sourcePayloadId = insertBidNoticeSourcePayload(collectionRunId)
        insertBidNotice("202607070001", "00", "첫 번째 공고")

        assertThatThrownBy {
            port.recordNotices(
                NaraCollectionRunNoticeRecordCommand(
                    collectionRunId = collectionRunId,
                    sourcePayloadId = sourcePayloadId,
                    noticeKeys =
                        listOf(
                            BidNoticeSourceKey("202607070001", "00"),
                            BidNoticeSourceKey("202607079999", "00"),
                        ),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(rowCount("nara_collection_run_notices")).isZero()
    }

    private fun insertCollectionRun(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key,
                collection_mode,
                window_start,
                window_end,
                status,
                started_at
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "nara-20260707-1000-1029-incremental",
            OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
            OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
            OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        ) ?: error("수집 실행 테스트 데이터 id를 만들 수 없습니다.")

    private fun insertBidNoticeSourcePayload(collectionRunId: Long): Long {
        val requestKey = "request-key-${System.nanoTime()}"
        val jobId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, collection_run_id, collection_operation,
                    business_type, query_type, page_no, status, item_count, succeeded_item_count,
                    failed_item_count, processed_at
                ) VALUES (
                    'BID_NOTICE_LIST', ?, ?, 'BID_NOTICE_LIST', 'CONSTRUCTION',
                    'REGISTERED_AT', 1, 'PROCESSED', 2, 2, 0, ?
                )
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
                collectionRunId,
                OffsetDateTime.parse("2026-07-07T10:01:30+09:00"),
            ) ?: error("공고 목록 공통 Job 테스트 데이터 id를 만들 수 없습니다.")
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_source_payloads (
                processing_job_id,
                source,
                operation,
                collection_mode,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count,
                collection_run_id,
                collection_operation
            ) VALUES (
                ?,
                'NARA',
                'GET_BID_PBLANC_LIST_INFO_CNSTWK',
                'INCREMENTAL',
                ?,
                CAST('{}' AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                2,
                ?,
                'BID_NOTICE_LIST'
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            requestKey,
            OffsetDateTime.parse("2026-07-07T10:01:00+09:00"),
            collectionRunId,
        ) ?: error("공고 목록 원문 JSON 저장 테스트 데이터 id를 만들 수 없습니다.")
    }

    private fun insertBidNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
        noticeName: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status
            ) VALUES (?, ?, ?, 'CONSTRUCTION', 'NORMAL')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidNtceNo,
            bidNtceOrd,
            noticeName,
        ) ?: error("공고 테스트 데이터 id를 만들 수 없습니다.")

    private fun rowCount(tableName: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java) ?: 0

    private fun storedNoticeKeys(): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT bid_ntce_no || ':' || bid_ntce_ord
            FROM nara_collection_run_notices
            ORDER BY id
            """.trimIndent(),
            String::class.java,
        )
}
