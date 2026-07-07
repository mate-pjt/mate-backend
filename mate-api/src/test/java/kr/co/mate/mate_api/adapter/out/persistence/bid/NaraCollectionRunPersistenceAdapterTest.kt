package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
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
@Import(NaraCollectionRunPersistenceAdapter::class, TestcontainersConfiguration::class)
class NaraCollectionRunPersistenceAdapterTest {
    @Autowired
    private lateinit var port: NaraCollectionRunPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_enrichment_statuses RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_groups RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_run_operations RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("수집 실행 묶음과 작업 목록을 저장한다")
    fun saveIfAbsent_newKey_savesRunAndOperations() {
        val result = port.saveIfAbsent(saveCommand())

        assertThat(result.duplicate).isFalse()
        assertThat(result.collectionRunId).isEqualTo(1)
        assertThat(result.collectionRunKey).isEqualTo(COLLECTION_RUN_KEY)
        assertThat(result.status).isEqualTo(NaraCollectionRunStatus.RUNNING)
        assertThat(result.operations)
            .extracting<NaraCollectionRunOperation> { it.operation }
            .containsExactly(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(result.operations)
            .extracting<NaraCollectionRunOperationStatus> { it.status }
            .containsOnly(NaraCollectionRunOperationStatus.PENDING)
        assertThat(rowCount("nara_collection_runs")).isEqualTo(1)
        assertThat(rowCount("nara_collection_run_operations")).isEqualTo(2)
    }

    @Test
    @DisplayName("같은 key로 다시 저장하면 기존 수집 실행 묶음을 반환한다")
    fun saveIfAbsent_sameKey_returnsExistingRun() {
        val first = port.saveIfAbsent(saveCommand())
        val duplicate =
            port.saveIfAbsent(
                saveCommand(
                    windowStart = OffsetDateTime.parse("2026-07-07T11:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T11:29:59+09:00"),
                    operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                ),
            )

        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.collectionRunId).isEqualTo(first.collectionRunId)
        assertThat(duplicate.operations)
            .extracting<NaraCollectionRunOperation> { it.operation }
            .containsExactly(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(rowCount("nara_collection_runs")).isEqualTo(1)
        assertThat(rowCount("nara_collection_run_operations")).isEqualTo(2)
    }

    @Test
    @DisplayName("공고 목록 작업 완료는 기준 공고 목록을 확인하고 작업 상태를 COMPLETED로 바꾼다")
    fun completeOperation_bidNoticeList_marksOperationCompleted() {
        val run = port.saveIfAbsent(saveCommand())
        val bidNoticeId = insertBidNotice("RUN-BID-1", "00")
        insertBidNoticeListPayload(run.collectionRunId)
        insertRunNotice(run.collectionRunId, bidNoticeId, "RUN-BID-1", "00")

        val result =
            port.completeOperation(
                completeCommand(
                    collectionRunId = run.collectionRunId,
                    operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                ),
            )

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.totalNoticeCount).isEqualTo(1)
        assertThat(result.duplicate).isFalse()
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .isEqualTo(NaraCollectionRunOperationStatus.COMPLETED.name)
    }

    @Test
    @DisplayName("면허제한 작업 완료는 공고별 HAS_ROWS와 NO_ROWS 상태를 확정한다")
    fun completeOperation_licenseLimit_upsertsEnrichmentStatuses() {
        val run = port.saveIfAbsent(saveCommand())
        val withRowsNoticeId = insertBidNotice("HAS-ROWS", "00")
        val noRowsNoticeId = insertBidNotice("NO-ROWS", "00")
        insertRunNotice(run.collectionRunId, withRowsNoticeId, "HAS-ROWS", "00")
        insertRunNotice(run.collectionRunId, noRowsNoticeId, "NO-ROWS", "00")
        val licensePayloadId = insertLicenseLimitPayload(run.collectionRunId)
        insertLicenseLimitGroup(licensePayloadId, withRowsNoticeId, "HAS-ROWS", "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result =
            port.completeOperation(
                completeCommand(
                    collectionRunId = run.collectionRunId,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )

        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.COMPLETED)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.totalNoticeCount).isEqualTo(2)
        assertThat(result.hasRowsCount).isEqualTo(1)
        assertThat(result.noRowsCount).isEqualTo(1)
        assertThat(enrichmentStatus(withRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(enrichmentStatus(noRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
    }

    @Test
    @DisplayName("면허제한 작업 완료는 공고 목록 작업 완료 전이면 거부한다")
    fun completeOperation_licenseLimitBeforeBidNoticeList_throwsMateException() {
        val run = port.saveIfAbsent(saveCommand())
        val bidNoticeId = insertBidNotice("BEFORE-LIST", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "BEFORE-LIST", "00")

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }.isInstanceOf(MateException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(rowCount("bid_notice_enrichment_statuses")).isZero()
    }

    @Test
    @DisplayName("면허제한 원문 JSON 처리 실패가 있으면 작업과 실행 묶음을 PARTIALLY_FAILED로 완료한다")
    fun completeOperation_licenseLimitWithFailedPayload_marksPartiallyFailed() {
        val run = port.saveIfAbsent(saveCommand())
        val bidNoticeId = insertBidNotice("FAILED-LICENSE", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "FAILED-LICENSE", "00")
        val payloadId =
            insertLicenseLimitPayload(
                collectionRunId = run.collectionRunId,
                status = "PARTIALLY_PROCESSED",
                failedItemCount = 1,
            )
        insertLicenseLimitFailure(
            sourcePayloadId = payloadId,
            bidNtceNo = "FAILED-LICENSE",
            bidNtceOrd = "00",
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.PARTIALLY_FAILED)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(result.noRowsCount).isZero()
        assertThat(operationErrorMessage(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .contains("failedCount=1")
        assertThat(enrichmentStatus(bidNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
    }

    @Test
    @DisplayName("이미 완료된 작업을 다시 완료 요청하면 duplicate 결과를 반환한다")
    fun completeOperation_completedAgain_returnsDuplicate() {
        val run = port.saveIfAbsent(saveCommand())
        val bidNoticeId = insertBidNotice("RUN-BID-1", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "RUN-BID-1", "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val duplicate = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    private fun saveCommand(
        windowStart: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        windowEnd: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
        operations: List<NaraCollectionRunOperation> =
            listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT),
    ): NaraCollectionRunSaveCommand =
        NaraCollectionRunSaveCommand(
            collectionRunKey = COLLECTION_RUN_KEY,
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = windowStart,
            windowEnd = windowEnd,
            operations = operations,
            startedAt = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        )

    private fun completeCommand(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationCompleteSaveCommand =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = collectionRunId,
            operation = operation,
            completedAt = OffsetDateTime.parse("2026-07-07T10:40:00+09:00"),
        )

    private fun insertBidNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, ?, ?, 'CONSTRUCTION', 'NORMAL')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidNtceNo,
            bidNtceOrd,
            "테스트 공고",
        ) ?: error("공고 테스트 데이터 id를 만들 수 없습니다.")

    private fun insertBidNoticeListPayload(collectionRunId: Long): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_source_payloads (
                source,
                operation,
                collection_mode,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                status,
                item_count,
                succeeded_item_count,
                failed_item_count,
                processed_at,
                collection_run_id,
                collection_operation
            ) VALUES (
                'NARA',
                'GET_BID_PBLANC_LIST_INFO_CNSTWK',
                'INCREMENTAL',
                ?,
                CAST('{}' AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                'PROCESSED',
                1,
                1,
                0,
                ?,
                ?,
                'BID_NOTICE_LIST'
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "bid-list-payload-$collectionRunId",
            OffsetDateTime.parse("2026-07-07T10:01:00+09:00"),
            OffsetDateTime.parse("2026-07-07T10:01:30+09:00"),
            collectionRunId,
        ) ?: error("공고 목록 원문 JSON 저장 테스트 데이터 id를 만들 수 없습니다.")

    private fun insertRunNotice(
        collectionRunId: Long,
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices (
                collection_run_id,
                bid_notice_id,
                bid_ntce_no,
                bid_ntce_ord
            ) VALUES (?, ?, ?, ?)
            """.trimIndent(),
            collectionRunId,
            bidNoticeId,
            bidNtceNo,
            bidNtceOrd,
        )
    }

    private fun insertLicenseLimitPayload(
        collectionRunId: Long,
        status: String = "PROCESSED",
        failedItemCount: Int = 0,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_license_limit_source_payloads (
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                processed_at,
                status,
                item_count,
                succeeded_item_count,
                failed_item_count,
                collection_run_id,
                collection_operation,
                request_scope
            ) VALUES (
                'NARA',
                'getBidPblancListInfoLicenseLimit',
                ?,
                CAST('{}' AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                ?,
                ?,
                1,
                ?,
                ?,
                ?,
                'LICENSE_LIMIT',
                'WINDOW'
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "license-limit-payload-$collectionRunId",
            OffsetDateTime.parse("2026-07-07T10:10:00+09:00"),
            OffsetDateTime.parse("2026-07-07T10:10:30+09:00"),
            status,
            1 - failedItemCount,
            failedItemCount,
            collectionRunId,
        ) ?: error("면허제한 원문 JSON 저장 테스트 데이터 id를 만들 수 없습니다.")

    private fun insertLicenseLimitGroup(
        sourcePayloadId: Long,
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_groups (
                bid_notice_id,
                source_payload_id,
                group_no,
                raw_bid_ntce_no,
                raw_bid_ntce_ord
            ) VALUES (?, ?, 1, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            sourcePayloadId,
            bidNtceNo,
            bidNtceOrd,
        )
    }

    private fun insertLicenseLimitFailure(
        sourcePayloadId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_failures (
                source_payload_id,
                item_index,
                source_item_key,
                raw_bid_ntce_no,
                raw_bid_ntce_ord,
                error_code,
                error_field,
                error_message,
                raw_item_json,
                resolution_status
            ) VALUES (
                ?,
                0,
                ?,
                ?,
                ?,
                'INVALID_GROUP_NO',
                'lmtGrpNo',
                '제한그룹번호 lmtGrpNo가 올바르지 않습니다.',
                CAST('{"lmtGrpNo":""}' AS jsonb),
                'OPEN'
            )
            """.trimIndent(),
            sourcePayloadId,
            "$bidNtceNo:$bidNtceOrd:0:1",
            bidNtceNo,
            bidNtceOrd,
        )
    }

    private fun rowCount(tableName: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java) ?: 0

    private fun operationStatus(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT status
            FROM nara_collection_run_operations
            WHERE collection_run_id = ?
              AND operation = ?
            """.trimIndent(),
            String::class.java,
            collectionRunId,
            operation.name,
        )

    private fun operationErrorMessage(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT error_message
            FROM nara_collection_run_operations
            WHERE collection_run_id = ?
              AND operation = ?
            """.trimIndent(),
            String::class.java,
            collectionRunId,
            operation.name,
        )

    private fun enrichmentStatus(bidNoticeId: Long): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT status
            FROM bid_notice_enrichment_statuses
            WHERE bid_notice_id = ?
              AND enrichment_type = 'LICENSE_LIMIT'
              AND deleted_at IS NULL
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private companion object {
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
    }
}
