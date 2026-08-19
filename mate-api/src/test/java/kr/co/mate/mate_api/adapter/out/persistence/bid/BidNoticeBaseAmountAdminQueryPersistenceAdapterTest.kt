package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminSort
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminSort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminQueryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminQueryPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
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
import java.util.UUID
import java.util.function.Consumer

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeBaseAmountAdminQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var targetPort: BidNoticeBaseAmountCollectionTargetAdminQueryPort

    @Autowired
    private lateinit var manualPort: BidNoticeBaseAmountManualCollectionAdminQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_base_amount_source_payloads
            WHERE request_key LIKE 'admin-query-test-%'
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_base_amount_manual_collection_requests
            WHERE idempotency_key LIKE 'admin-query-test-%'
            """.trimIndent(),
        )
        jdbcTemplate.update(
            "DELETE FROM nara_source_payload_processing_jobs WHERE request_key LIKE 'admin-query-test-%'",
        )
        jdbcTemplate.update(
            "DELETE FROM bid_notice_base_amount_collection_failure_events WHERE request_key LIKE 'admin-query-test-%'",
        )
        jdbcTemplate.update(
            """
            DELETE FROM bid_notice_base_amount_collection_target_states
            WHERE bid_notice_id IN (SELECT id FROM bid_notices WHERE bid_ntce_no LIKE 'AQ%')
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            DELETE FROM nara_collection_run_operations
            WHERE collection_run_id IN (
                SELECT id FROM nara_collection_runs WHERE collection_run_key LIKE 'admin-query-test-%'
            )
            """.trimIndent(),
        )
        jdbcTemplate.update(
            "DELETE FROM nara_collection_runs WHERE collection_run_key LIKE 'admin-query-test-%'",
        )
        jdbcTemplate.update("DELETE FROM bid_notices WHERE bid_ntce_no LIKE 'AQ%'")
        jdbcTemplate.update("DELETE FROM platform_operators WHERE login_id LIKE 'admin-query-test-%'")
    }

    @DisplayName("대상 목록은 BASE_AMOUNT와 A_VALUE를 함께 정렬·필터링하고 없는 기술 상태는 ACTIVE로 읽는다")
    @Test
    fun findPage_mixedTargets_appliesFiltersAndStableSort() {
        val firstId = insertNotice("AQ001", "서울 도로 공사")
        val secondId = insertNotice("AQ002", "부산 교량 공사")
        insertNeedsReviewState(firstId)

        val all =
            targetPort.findPage(
                targetQuery(
                    keyword = "공사",
                    sort = BidNoticeBaseAmountCollectionTargetAdminSort.LAST_FAILURE_DESC,
                ),
            )
        val baseOnly =
            targetPort.findPage(
                targetQuery(
                    targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                    businessStatus = "UNCHECKED",
                    technicalStatus = BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW,
                    sort = BidNoticeBaseAmountCollectionTargetAdminSort.NEEDS_REVIEW_DESC,
                ),
            )
        val byId =
            targetPort.findPage(
                targetQuery(
                    bidNoticeNo = "AQ002",
                    sort = BidNoticeBaseAmountCollectionTargetAdminSort.BID_NOTICE_ID_ASC,
                ),
            )

        assertThat(all.totalElements).isEqualTo(4)
        assertThat(all.items.first().bidNoticeId).isEqualTo(firstId)
        assertThat(all.items.first().targetType).isEqualTo(BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        assertThat(all.items.last().technicalStatus).isEqualTo(BidNoticeBaseAmountTechnicalStatus.ACTIVE)
        assertThat(baseOnly.items).extracting<Long> { it.bidNoticeId }.containsExactly(firstId)
        assertThat(byId.items).hasSize(2).allMatch { it.bidNoticeId == secondId }
    }

    @DisplayName("대상 상세와 최근 실패 이력은 대상 유형, 최신 시각, 제한 개수를 지킨다")
    @Test
    fun findTargetAndRecentFailures_returnsExactAuditOrder() {
        val bidNoticeId = insertNotice("AQ003", "실패 이력 공사")
        insertNeedsReviewState(bidNoticeId)
        val collectionRunId = insertCollectionRun()
        insertFailure(collectionRunId, bidNoticeId, "admin-query-test-old", NOW.minusMinutes(1))
        insertFailure(collectionRunId, bidNoticeId, "admin-query-test-new", NOW)

        val target = targetPort.findTarget(bidNoticeId, BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT)
        val failures =
            targetPort.findRecentFailures(
                bidNoticeId,
                BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                1,
            )

        assertThat(target?.businessStatus).isEqualTo("UNCHECKED")
        assertThat(target?.consecutiveFailureCount).isEqualTo(4)
        assertThat(failures).hasSize(1)
        assertThat(failures.single().requestKey).isEqualTo("admin-query-test-new")
    }

    @DisplayName("수동 요청 목록과 상세는 Run, Job, 원문 연결 감사 정보를 실제 DB에서 함께 반환한다")
    @Test
    fun findManualPageAndDetail_consistentLinks_returnsAuditGraph() {
        val bidNoticeId = insertNotice("AQ004", "수동 조회 공사")
        val collectionRunId = insertCollectionRun()
        val requestKey = "admin-query-test-manual"
        val jobId = insertJob(collectionRunId, requestKey)
        val operatorId = insertPlatformOperator()
        val requestId = insertSucceededManualRequest(bidNoticeId, collectionRunId, jobId, requestKey, operatorId)
        insertPayload(requestId, bidNoticeId, collectionRunId, jobId, requestKey)

        val page =
            manualPort.findPage(
                manualQuery(
                    status = BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
                    keyword = "수동",
                    requestedBy = "OPER",
                    sort = BidNoticeBaseAmountManualCollectionAdminSort.COMPLETED_DESC,
                ),
            )
        val detail = manualPort.findDetail(requestId)

        assertThat(page.totalElements).isOne()
        assertThat(page.items.single().requestId).isEqualTo(requestId)
        assertThat(page.items.single().requestedByOperatorId).isEqualTo(operatorId)
        assertThat(detail?.request?.requestedByOperatorId).isEqualTo(operatorId)
        assertThat(detail?.job?.jobId).isEqualTo(jobId)
        assertThat(detail?.job?.status).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(detail?.sourcePayload?.manualCollectionRequestId).isEqualTo(requestId)
        assertThat(detail?.sourcePayload?.processingJobId).isEqualTo(jobId)
        assertThat(manualPort.findDetail(Long.MAX_VALUE)).isNull()
    }

    @DisplayName("활성 공고의 기초금액 또는 A 업무 상태 행이 누락되면 조용히 목록에서 숨기지 않고 C006이다")
    @Test
    fun findPage_missingBusinessState_rejectsWithC006() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (
                bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date
            ) VALUES ('AQ005', '000', '불완전 상태 공고', 'CONSTRUCTION', 'NORMAL', ?)
            """.trimIndent(),
            NOW.plusDays(1),
        )

        assertThatThrownBy {
            targetPort.findPage(
                targetQuery(sort = BidNoticeBaseAmountCollectionTargetAdminSort.BID_NOTICE_ID_ASC),
            )
        }.isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { exception ->
                    assertThat((exception as MateException).errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                },
            )
    }

    private fun insertNotice(
        bidNtceNo: String,
        noticeName: String,
    ): Long {
        val id =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_end_date
                ) VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                bidNtceNo,
                noticeName,
                NOW.plusDays(1),
            ) ?: error("관리자 조회 공고를 저장할 수 없습니다.")
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status) VALUES (?, 'UNCHECKED')",
            id,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_values (
                bid_notice_id, acquisition_status, is_applicable, calculation_status
            ) VALUES (?, 'WAITING_BASE_AMOUNT', NULL, 'NOT_REQUESTED')
            """.trimIndent(),
            id,
        )
        return id
    }

    private fun insertNeedsReviewState(bidNoticeId: Long) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_target_states (
                bid_notice_id, target_type, technical_status, consecutive_failure_count,
                last_failure_at, last_failure_code, last_failure_message,
                last_failure_request_key, needs_review_at
            ) VALUES (?, 'BASE_AMOUNT', 'NEEDS_REVIEW', 4, ?, 'NARA-500', '일시 장애', ?, ?)
            """.trimIndent(),
            bidNoticeId,
            NOW,
            "admin-query-test-state-$bidNoticeId",
            NOW,
        )
    }

    private fun insertCollectionRun(): Long {
        val id =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (
                    collection_run_key, collection_mode, window_start, window_end, status, started_at
                ) VALUES (?, 'MANUAL_REPAIR', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "admin-query-test-${UUID.randomUUID()}",
                NOW,
                NOW,
                NOW,
            ) ?: error("관리자 조회 Run을 저장할 수 없습니다.")
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations (collection_run_id, operation, status)
            VALUES (?, 'BASE_AMOUNT', 'PENDING')
            """.trimIndent(),
            id,
        )
        return id
    }

    private fun insertFailure(
        collectionRunId: Long,
        bidNoticeId: Long,
        requestKey: String,
        failedAt: OffsetDateTime,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_failure_events (
                request_key, collection_run_id, bid_notice_id, target_type,
                failure_source, error_code, error_message, failed_at
            ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'NARA_CALL', 'NARA-500', '일시 장애', ?)
            """.trimIndent(),
            requestKey,
            collectionRunId,
            bidNoticeId,
            failedAt,
        )
    }

    private fun insertJob(
        collectionRunId: Long,
        requestKey: String,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type, request_key, collection_run_id, collection_operation,
                business_type, status, item_count, succeeded_item_count, failed_item_count, excluded_item_count
            ) VALUES ('BASE_AMOUNT', ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', 'PROCESSED', 1, 1, 0, 0)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            requestKey,
            collectionRunId,
        ) ?: error("관리자 조회 Job을 저장할 수 없습니다.")

    private fun insertSucceededManualRequest(
        bidNoticeId: Long,
        collectionRunId: Long,
        jobId: Long,
        requestKey: String,
        operatorId: Long,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_base_amount_manual_collection_requests (
                manual_execution_id, idempotency_key, bid_notice_id, target_type, business_type, status,
                collection_run_id, request_key, processing_job_id, processing_token,
                processing_started_at, requested_by_principal, requested_by_operator_id,
                completed_at, created_at, updated_at
            ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', 'SUCCEEDED', ?, ?, ?, ?, ?, 'operator', ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            UUID.randomUUID(),
            "admin-query-test-${UUID.randomUUID()}",
            bidNoticeId,
            collectionRunId,
            requestKey,
            jobId,
            UUID.randomUUID(),
            NOW.minusMinutes(2),
            operatorId,
            NOW,
            NOW.minusMinutes(3),
            NOW,
        ) ?: error("관리자 조회 수동 요청을 저장할 수 없습니다.")

    private fun insertPlatformOperator(): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO platform_operators (login_id, password_hash, name)
            VALUES (?, 'encoded-password', '관리자 조회 운영자')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "admin-query-test-${UUID.randomUUID()}",
        ) ?: error("관리자 조회 PlatformOperator 테스트 데이터를 저장할 수 없습니다.")

    private fun insertPayload(
        requestId: Long,
        bidNoticeId: Long,
        collectionRunId: Long,
        jobId: Long,
        requestKey: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_source_payloads (
                processing_job_id, collection_run_id, collection_operation, source_operation,
                business_type, request_scope, request_key, request_params, target_bid_notice_id,
                requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json,
                fetched_at, manual_collection_request_id
            ) VALUES (?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', 'CONSTRUCTION', 'BID_NOTICE', ?, '{}'::jsonb, ?,
                'AQ004', '000', 1, '{}'::jsonb, ?, ?)
            """.trimIndent(),
            jobId,
            collectionRunId,
            requestKey,
            bidNoticeId,
            NOW,
            requestId,
        )
    }

    private fun targetQuery(
        technicalStatus: BidNoticeBaseAmountTechnicalStatus? = null,
        businessStatus: String? = null,
        targetType: BidNoticeBaseAmountCollectionTargetType? = null,
        bidNoticeNo: String? = null,
        keyword: String? = null,
        sort: BidNoticeBaseAmountCollectionTargetAdminSort,
    ) = BidNoticeBaseAmountCollectionTargetAdminPageQuery(
        technicalStatus,
        businessStatus,
        targetType,
        bidNoticeNo,
        keyword,
        null,
        null,
        0,
        20,
        sort,
    )

    private fun manualQuery(
        status: BidNoticeBaseAmountManualCollectionStatus?,
        keyword: String?,
        requestedBy: String?,
        sort: BidNoticeBaseAmountManualCollectionAdminSort,
    ) = BidNoticeBaseAmountManualCollectionAdminPageQuery(
        status,
        BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
        "AQ004",
        keyword,
        NOW.minusHours(1),
        NOW.plusHours(1),
        requestedBy,
        0,
        20,
        sort,
    )

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
    }
}
