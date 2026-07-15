package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.CollectionTargetMode
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.query.BidNoticeLicenseLimitCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadReason
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeLicenseLimitCollectionTargetPersistenceAdapter::class, TestcontainersConfiguration::class, FixedClockConfiguration::class)
class BidNoticeLicenseLimitCollectionTargetPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeLicenseLimitCollectionTargetPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("RECENT는 마감 전 미수집 공고를 마감일 임박순으로 조회한다")
    fun findTargets_recent_returnsOpenUncollectedNoticesByCloseDate() {
        insertNotice(id = 1L, bidNtceNo = "LATE", bidEndDate = dateTime("2026-07-10T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "URGENT", bidEndDate = dateTime("2026-06-23T10:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "CLOSED", bidEndDate = dateTime("2026-06-21T10:00:00+09:00"))
        insertNotice(id = 4L, bidNtceNo = "SERVICE", bidType = BidType.SERVICE, bidEndDate = dateTime("2026-06-23T09:00:00+09:00"))

        val result = port.findTargets(readQuery(mode = CollectionTargetMode.RECENT, bidType = BidType.CONSTRUCTION, limit = 10))

        assertThat(result.totalCandidateCount).isEqualTo(2)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("URGENT", "LATE")
        assertThat(result.items.first().collectionReason)
            .isEqualTo(BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_NOT_COLLECTED)
    }

    @Test
    @DisplayName("RECENT는 정규화 group이 있거나 0건 정상 응답 payload가 있는 공고를 제외한다")
    fun findTargets_recent_excludesCompletedByGroupOrProcessedPayload() {
        insertNotice(id = 1L, bidNtceNo = "TARGET")
        insertNotice(id = 2L, bidNtceNo = "GROUP-DONE")
        insertNotice(id = 3L, bidNtceNo = "ZERO-DONE")
        insertSourcePayload(id = 10L, bidNtceNo = "GROUP-DONE", status = NaraSourcePayloadJobStatus.PROCESSED)
        insertLicenseLimitGroup(id = 20L, bidNoticeId = 2L, sourcePayloadId = 10L, bidNtceNo = "GROUP-DONE")
        insertSourcePayload(id = 11L, bidNtceNo = "ZERO-DONE", status = NaraSourcePayloadJobStatus.PROCESSED)

        val result = port.findTargets(readQuery(mode = CollectionTargetMode.RECENT, bidType = BidType.CONSTRUCTION, limit = 10))

        assertThat(result.totalCandidateCount).isEqualTo(1)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("TARGET")
    }

    @Test
    @DisplayName("RECENT는 기본적으로 실패 공고를 제외하고 includeFailed=true일 때 함께 반환한다")
    fun findTargets_recent_includeFailedControlsFailedRows() {
        insertNotice(id = 1L, bidNtceNo = "TARGET")
        insertNotice(id = 2L, bidNtceNo = "FAILED")
        insertSourcePayload(
            id = 10L,
            bidNtceNo = "FAILED",
            status = NaraSourcePayloadJobStatus.FAILED,
            failedItemCount = 1,
        )

        val defaultResult =
            port.findTargets(readQuery(mode = CollectionTargetMode.RECENT, includeFailed = false, limit = 10))
        val includeFailedResult =
            port.findTargets(readQuery(mode = CollectionTargetMode.RECENT, includeFailed = true, limit = 10))

        assertThat(defaultResult.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("TARGET")
        assertThat(includeFailedResult.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("TARGET", "FAILED")
        assertThat(includeFailedResult.items.last().collectionReason)
            .isEqualTo(BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_FAILED)
    }

    @Test
    @DisplayName("RETRY_FAILED는 최신 수집 상태가 실패인 공고만 조회한다")
    fun findTargets_retryFailed_returnsOnlyLatestFailedRows() {
        insertNotice(id = 1L, bidNtceNo = "TARGET")
        insertNotice(id = 2L, bidNtceNo = "FAILED")
        insertNotice(id = 3L, bidNtceNo = "DONE")
        insertNotice(id = 4L, bidNtceNo = "PARTIAL-WITH-GROUP")
        insertNotice(id = 5L, bidNtceNo = "RECOVERED")
        insertSourcePayload(
            id = 10L,
            bidNtceNo = "FAILED",
            status = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
            failedItemCount = 1,
        )
        insertSourcePayload(id = 11L, bidNtceNo = "DONE", status = NaraSourcePayloadJobStatus.PROCESSED)
        insertSourcePayload(
            id = 12L,
            bidNtceNo = "PARTIAL-WITH-GROUP",
            status = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
            failedItemCount = 1,
        )
        insertLicenseLimitGroup(id = 20L, bidNoticeId = 4L, sourcePayloadId = 12L, bidNtceNo = "PARTIAL-WITH-GROUP")
        insertSourcePayload(
            id = 13L,
            bidNtceNo = "RECOVERED",
            status = NaraSourcePayloadJobStatus.FAILED,
            failedItemCount = 1,
        )
        insertSourcePayload(id = 14L, bidNtceNo = "RECOVERED", status = NaraSourcePayloadJobStatus.PROCESSED)

        val result = port.findTargets(readQuery(mode = CollectionTargetMode.RETRY_FAILED, bidType = BidType.CONSTRUCTION, onlyOpen = false))

        assertThat(result.totalCandidateCount).isEqualTo(2)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("FAILED", "PARTIAL-WITH-GROUP")
        assertThat(result.items)
            .extracting<BidNoticeLicenseLimitCollectionTargetReadReason> { it.collectionReason }
            .containsOnly(BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_FAILED)
    }

    @Test
    @DisplayName("BACKFILL은 bidBeginDate 기간 안의 미완료 공고를 조회한다")
    fun findTargets_backfill_filtersByBidBeginDateRange() {
        insertNotice(id = 1L, bidNtceNo = "BEFORE", bidBeginDate = dateTime("2026-06-30T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "IN-RANGE", bidBeginDate = dateTime("2026-07-01T10:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "AFTER", bidBeginDate = dateTime("2026-07-03T10:00:00+09:00"))

        val result =
            port.findTargets(
                readQuery(
                    mode = CollectionTargetMode.BACKFILL,
                    fromBidNoticeDate = LocalDate.of(2026, 7, 1),
                    toBidNoticeDate = LocalDate.of(2026, 7, 2),
                    onlyOpen = false,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("IN-RANGE")
    }

    private fun readQuery(
        mode: CollectionTargetMode,
        bidType: BidType? = BidType.CONSTRUCTION,
        fromBidNoticeDate: LocalDate? = null,
        toBidNoticeDate: LocalDate? = null,
        onlyOpen: Boolean = mode == CollectionTargetMode.RECENT,
        includeFailed: Boolean = false,
        limit: Int = 100,
    ): BidNoticeLicenseLimitCollectionTargetReadQuery =
        BidNoticeLicenseLimitCollectionTargetReadQuery(
            mode = mode,
            bidType = bidType,
            fromBidNoticeDate = fromBidNoticeDate,
            toBidNoticeDate = toBidNoticeDate,
            onlyOpen = onlyOpen,
            includeFailed = includeFailed,
            limit = limit,
        )

    private fun insertNotice(
        id: Long,
        bidNtceNo: String,
        bidNtceOrd: String = "00",
        bidType: BidType = BidType.CONSTRUCTION,
        noticeName: String = "테스트 공고",
        bidBeginDate: OffsetDateTime = dateTime("2026-06-20T10:00:00+09:00"),
        bidEndDate: OffsetDateTime = dateTime("2026-06-30T10:00:00+09:00"),
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (
                id,
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status,
                bid_begin_date,
                bid_end_date
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            bidNtceNo,
            bidNtceOrd,
            noticeName,
            bidType.name,
            BidNoticeStatus.NORMAL.name,
            bidBeginDate,
            bidEndDate,
        )
    }

    private fun insertSourcePayload(
        id: Long,
        bidNtceNo: String,
        bidNtceOrd: String = "00",
        status: NaraSourcePayloadJobStatus,
        failedItemCount: Int = 0,
    ) {
        val succeededItemCount = if (status == NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED) 1 else 0
        val itemCount = succeededItemCount + failedItemCount
        val requestKey = "request:$bidNtceNo:$bidNtceOrd:$id"

        jdbcTemplate.update(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                id, payload_type, request_key, status, processing_attempt_count,
                item_count, succeeded_item_count, failed_item_count, excluded_item_count
            ) VALUES (?, 'LICENSE_LIMIT', ?, ?, 1, ?, ?, ?, 0)
            """.trimIndent(),
            id,
            requestKey,
            status.name,
            itemCount,
            succeededItemCount,
            failedItemCount,
        )

        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_source_payloads (
                id,
                processing_job_id,
                source,
                operation,
                request_key,
                raw_bid_ntce_no,
                raw_bid_ntce_ord,
                request_params,
                payload_json,
                fetched_at,
                item_count
            ) VALUES (?, ?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, ?, ?, '{}'::jsonb, '{}'::jsonb, ?, ?)
            """.trimIndent(),
            id,
            id,
            requestKey,
            bidNtceNo,
            bidNtceOrd,
            dateTime("2026-06-22T10:00:00+09:00"),
            itemCount,
        )
    }

    private fun insertLicenseLimitGroup(
        id: Long,
        bidNoticeId: Long,
        sourcePayloadId: Long,
        bidNtceNo: String,
        bidNtceOrd: String = "00",
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_groups (
                id,
                bid_notice_id,
                source_payload_id,
                group_no,
                raw_bid_ntce_no,
                raw_bid_ntce_ord
            ) VALUES (?, ?, ?, 1, ?, ?)
            """.trimIndent(),
            id,
            bidNoticeId,
            sourcePayloadId,
            bidNtceNo,
            bidNtceOrd,
        )
    }

    private fun dateTime(value: String): OffsetDateTime = OffsetDateTime.parse(value)
}
