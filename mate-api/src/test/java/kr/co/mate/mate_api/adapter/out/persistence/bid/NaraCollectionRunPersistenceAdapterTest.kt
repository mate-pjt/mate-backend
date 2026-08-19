package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
    private lateinit var readinessContextPort: NaraCollectionRunOperationReadinessContextPort

    @Autowired
    private lateinit var readinessUseCase: NaraCollectionRunOperationReadinessUseCase

    private var nextParticipationRegionPageNo = 1

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_enrichment_statuses RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_regions RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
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
    @DisplayName("완료 준비 context는 현재 실행의 삭제되지 않은 기준 공고만 집계한다")
    fun findContext_activeRunAndOperation_countsOnlyActiveRunNotices() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-context-main"))
        val otherRun = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-context-other"))
        val activeNoticeId = insertBidNotice("CONTEXT-ACTIVE", "00")
        val deletedNoticeId = insertBidNotice("CONTEXT-DELETED", "00")
        val otherRunNoticeId = insertBidNotice("CONTEXT-OTHER", "00")
        insertRunNotice(run.collectionRunId, activeNoticeId, "CONTEXT-ACTIVE", "00")
        insertRunNotice(run.collectionRunId, deletedNoticeId, "CONTEXT-DELETED", "00")
        insertRunNotice(otherRun.collectionRunId, otherRunNoticeId, "CONTEXT-OTHER", "00")
        jdbcTemplate.update(
            "UPDATE nara_collection_run_notices SET deleted_at = ? WHERE collection_run_id = ? AND bid_notice_id = ?",
            OffsetDateTime.parse("2026-07-07T10:20:00+09:00"),
            run.collectionRunId,
            deletedNoticeId,
        )

        val context = readinessContextPort.findContext(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)

        assertThat(context?.collectionRunId).isEqualTo(run.collectionRunId)
        assertThat(context?.operation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(context?.noticeCount).isEqualTo(1)
    }

    @Test
    @DisplayName("수집 실행에 등록되지 않은 작업의 완료 준비 context는 조회되지 않는다")
    fun findContext_unregisteredOperation_returnsNull() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-context-unregistered"))

        val context = readinessContextPort.findContext(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)

        assertThat(context).isNull()
    }

    @Test
    @DisplayName("삭제된 수집 실행의 완료 준비 context는 조회되지 않는다")
    fun findContext_deletedRun_returnsNull() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-context-deleted-run"))
        jdbcTemplate.update(
            "UPDATE nara_collection_runs SET deleted_at = ? WHERE id = ?",
            OffsetDateTime.parse("2026-07-07T10:20:00+09:00"),
            run.collectionRunId,
        )

        val context = readinessContextPort.findContext(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)

        assertThat(context).isNull()
    }

    @Test
    @DisplayName("삭제된 수집 작업의 완료 준비 context는 조회되지 않는다")
    fun findContext_deletedOperation_returnsNull() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-context-deleted-operation"))
        jdbcTemplate.update(
            """
            UPDATE nara_collection_run_operations
            SET deleted_at = ?
            WHERE collection_run_id = ? AND operation = ?
            """.trimIndent(),
            OffsetDateTime.parse("2026-07-07T10:20:00+09:00"),
            run.collectionRunId,
            NaraCollectionRunOperation.LICENSE_LIMIT.name,
        )

        val context = readinessContextPort.findContext(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)

        assertThat(context).isNull()
    }

    @Test
    @DisplayName("처리 중인 공고 목록 Job은 준비 미완료이며 완료 요청도 거부한다")
    fun readinessAndComplete_pendingBidNoticeList_rejectsCompletion() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-pending-list"))
        insertBidNoticeListPayload(run.collectionRunId, status = "RECEIVED")

        val readiness =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        assertThat(readiness.pendingPayloadCount).isEqualTo(1)
        assertThat(readiness.readyToComplete).isFalse()
        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        }.isInstanceOf(MateException::class.java)
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("종료된 공고 목록 Job은 준비 완료이며 완료 요청도 성공한다")
    fun readinessAndComplete_processedBidNoticeList_completesOperation() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-processed-list"))
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 0)

        val readiness =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )
        val completion =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(readiness.processedPayloadCount).isEqualTo(1)
        assertThat(readiness.readyToComplete).isTrue()
        assertThat(completion.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    @Test
    @DisplayName("공고 목록 readiness는 세 공식 조회 기준의 Job을 하나의 operation으로 집계한다")
    fun readinessAndComplete_allQueryTypes_aggregatesIntoSingleOperation() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-all-query-types"))
        insertBidNoticeListPayload(run.collectionRunId, status = "PROCESSED", queryType = "REGISTERED_AT")
        insertBidNoticeListPayload(run.collectionRunId, status = "PROCESSED", queryType = "BID_NOTICE_NO")
        insertBidNoticeListPayload(run.collectionRunId, status = "RECEIVED", queryType = "CHANGED_AT")
        listOf("REGISTERED", "NOTICE-NO", "CHANGED").forEach { bidNtceNo ->
            val bidNoticeId = insertBidNotice(bidNtceNo, "00")
            insertRunNotice(run.collectionRunId, bidNoticeId, bidNtceNo, "00")
        }

        val pending =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        assertThat(pending.sourcePayloadCount).isEqualTo(3)
        assertThat(pending.processedPayloadCount).isEqualTo(2)
        assertThat(pending.pendingPayloadCount).isOne()
        assertThat(pending.readyToComplete).isFalse()

        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET status = 'PROCESSED',
                succeeded_item_count = item_count,
                processed_at = ?,
                updated_at = ?
            WHERE collection_run_id = ?
              AND query_type = 'CHANGED_AT'
            """.trimIndent(),
            OffsetDateTime.parse("2026-07-07T10:30:00+09:00"),
            OffsetDateTime.parse("2026-07-07T10:30:00+09:00"),
            run.collectionRunId,
        )

        val ready =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )
        val completion =
            port.completeOperation(
                completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        assertThat(ready.sourcePayloadCount).isEqualTo(3)
        assertThat(ready.processedPayloadCount).isEqualTo(3)
        assertThat(ready.pendingPayloadCount).isZero()
        assertThat(ready.readyToComplete).isTrue()
        assertThat(completion.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    @Test
    @DisplayName("공고 목록 readiness와 완료는 공사·물품·용역 Job을 하나의 operation으로 집계한다")
    fun readinessAndComplete_allBusinessTypes_aggregatesIntoSingleOperation() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-all-business-types"))
        insertBidNoticeListPayload(run.collectionRunId, businessType = BidType.CONSTRUCTION)
        insertBidNoticeListPayload(run.collectionRunId, businessType = BidType.GOODS)
        insertBidNoticeListPayload(run.collectionRunId, status = "RECEIVED", businessType = BidType.SERVICE)
        BidType.entries.forEach { businessType ->
            val bidNtceNo = "B-${businessType.ordinal}"
            val bidNoticeId = insertBidNotice(bidNtceNo, "00", businessType)
            insertRunNotice(run.collectionRunId, bidNoticeId, bidNtceNo, "00")
        }

        val pending =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        assertThat(pending.sourcePayloadCount).isEqualTo(3)
        assertThat(pending.processedPayloadCount).isEqualTo(2)
        assertThat(pending.pendingPayloadCount).isOne()
        assertThat(pending.readyToComplete).isFalse()
        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        }.isInstanceOf(MateException::class.java)

        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET status = 'PROCESSED',
                succeeded_item_count = item_count,
                processed_at = ?,
                updated_at = ?
            WHERE collection_run_id = ?
              AND business_type = 'SERVICE'
            """.trimIndent(),
            OffsetDateTime.parse("2026-07-07T10:30:00+09:00"),
            OffsetDateTime.parse("2026-07-07T10:30:00+09:00"),
            run.collectionRunId,
        )

        val ready =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )
        val completion =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(ready.sourcePayloadCount).isEqualTo(3)
        assertThat(ready.processedPayloadCount).isEqualTo(3)
        assertThat(ready.pendingPayloadCount).isZero()
        assertThat(ready.readyToComplete).isTrue()
        assertThat(completion.totalNoticeCount).isEqualTo(3)
        assertThat(completion.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    @Test
    @DisplayName("최종 실패한 공고 목록 Job은 조회상 종료됐지만 완료 요청은 거부한다")
    fun readinessAndComplete_failedBidNoticeList_reportsReadyButRejectsCompletion() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "readiness-failed-list"))
        insertBidNoticeListPayload(run.collectionRunId, status = "FAILED")

        val readiness =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        assertThat(readiness.failedPayloadCount).isEqualTo(1)
        assertThat(readiness.readyToComplete).isTrue()
        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        }.isInstanceOf(MateException::class.java)
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("기준 공고와 Job이 없는 후속 작업은 준비 완료이며 완료 요청도 성공한다")
    fun readinessAndComplete_emptyEnrichmentWithoutJob_completesOperation() {
        val run = saveAndCompleteEmptyBidNoticeList(collectionRunKey = "readiness-empty-enrichment")

        val readiness =
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT),
            )
        val completion =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(readiness.sourcePayloadCount).isZero()
        assertThat(readiness.readyToComplete).isTrue()
        assertThat(completion.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    @Test
    @DisplayName("기준 공고가 없는데 후속 Job이 있으면 조회와 완료가 모두 내부 오류를 반환한다")
    fun readinessAndComplete_emptyEnrichmentWithJob_rejectsBothBoundaries() {
        val run = saveAndCompleteEmptyBidNoticeList(collectionRunKey = "readiness-invalid-empty-enrichment")
        insertLicenseLimitPayload(run.collectionRunId, status = "FAILED", failedItemCount = 1)

        assertInternalError {
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT),
            )
        }
        assertInternalError {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("완료된 0건 후속 작업에 Job이 뒤늦게 생겨도 완료 재호출은 기존 멱등 응답을 반환한다")
    fun readinessAndComplete_completedEmptyEnrichmentWithLateJob_preservesIdempotentCompletion() {
        val run = saveAndCompleteEmptyBidNoticeList(collectionRunKey = "readiness-completed-late-job")
        val firstCompletion =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        insertLicenseLimitPayload(run.collectionRunId, status = "FAILED", failedItemCount = 1)

        assertInternalError {
            readinessUseCase.getReadiness(
                readinessQuery(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT),
            )
        }
        val duplicate =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(firstCompletion.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.COMPLETED.name)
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

    @ParameterizedTest(name = "다른 페이지 상태={0}")
    @ValueSource(strings = ["RECEIVED", "FAILED"])
    @DisplayName("공고가 이미 저장되어도 다른 페이지의 pending 또는 FAILED Job을 놓치지 않는다")
    fun completeOperation_bidNoticeListWithAnotherPageNotReady_rejectsCompletion(status: String) {
        val run = port.saveIfAbsent(saveCommand())
        val bidNoticeId = insertBidNotice("MULTI-PAGE-$status", "00")
        insertBidNoticeListPayload(run.collectionRunId, pageNo = 1)
        insertRunNotice(run.collectionRunId, bidNoticeId, "MULTI-PAGE-$status", "00")
        insertBidNoticeListPayload(run.collectionRunId, status = status, pageNo = 2)

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        }.isInstanceOf(MateException::class.java)

        assertThat(rowCount("nara_source_payload_processing_jobs")).isEqualTo(2)
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("공고 목록 원문 JSON이 정상 처리되었고 0건이면 공고 목록 작업을 완료한다")
    fun completeOperation_emptyBidNoticeList_marksOperationCompleted() {
        val run = port.saveIfAbsent(saveCommand())
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 0)

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.totalNoticeCount).isZero()
        assertThat(result.duplicate).isFalse()
    }

    @Test
    @DisplayName("공고가 0건이어도 공고 목록 원문 JSON이 없으면 완료를 거부한다")
    fun completeOperation_emptyBidNoticeListWithoutPayload_throwsMateException() {
        val run = port.saveIfAbsent(saveCommand())

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        }.isInstanceOf(MateException::class.java)
    }

    @Test
    @DisplayName("공고가 0건일 때 공고 목록 Job이 pending 또는 최종 실패이면 완료를 거부한다")
    fun completeOperation_emptyBidNoticeListWithInvalidPayloadStatus_throwsMateException() {
        listOf("RECEIVED", "FAILED").forEachIndexed { index, status ->
            val run = port.saveIfAbsent(saveCommand(collectionRunKey = "empty-invalid-status-$index"))
            insertBidNoticeListPayload(run.collectionRunId, status = status, itemCount = 0)

            assertThatThrownBy {
                port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            }.isInstanceOf(MateException::class.java)
        }
    }

    @Test
    @DisplayName("공고 목록 원문 JSON은 1건 이상인데 수집 실행의 공고가 0건이면 완료를 거부한다")
    fun completeOperation_emptyBidNoticeListWithPositiveItemCount_throwsMateException() {
        val run = port.saveIfAbsent(saveCommand())
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 1)

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        }.isInstanceOf(MateException::class.java)
    }

    @Test
    @DisplayName("공고 목록 Job이 부분 성공이면 작업을 PARTIALLY_FAILED로 완료하고 실패 건수를 반환한다")
    fun completeOperation_partiallyProcessedBidNoticeList_marksPartiallyFailed() {
        val run = port.saveIfAbsent(saveCommand())
        insertBidNoticeListPayload(run.collectionRunId, status = "PARTIALLY_PROCESSED", itemCount = 2)
        val bidNoticeId = insertBidNotice("PARTIAL-BID", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "PARTIAL-BID", "00")

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(operationErrorMessage(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .contains("partiallyProcessedCount=1", "failedItemCount=1")
    }

    @Test
    @DisplayName("공고 목록이 PARTIALLY_FAILED여도 면허제한 후속 작업을 완료할 수 있다")
    fun completeOperation_licenseLimitAfterPartialBidNoticeList_isAllowed() {
        val run = port.saveIfAbsent(saveCommand())
        insertBidNoticeListPayload(run.collectionRunId, status = "PARTIALLY_PROCESSED", itemCount = 2)
        val bidNoticeId = insertBidNotice("PARTIAL-LICENSE", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "PARTIAL-LICENSE", "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        insertLicenseLimitPayload(run.collectionRunId)

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.PARTIALLY_FAILED)
    }

    @Test
    @DisplayName("공고 목록이 PARTIALLY_FAILED여도 참가가능지역 후속 작업을 완료할 수 있다")
    fun completeOperation_participationRegionAfterPartialBidNoticeList_isAllowed() {
        val run = port.saveIfAbsent(saveCommand(operations = participationRegionOperations()))
        insertBidNoticeListPayload(run.collectionRunId, status = "PARTIALLY_PROCESSED", itemCount = 2)
        val bidNoticeId = insertBidNotice("PARTIAL-REGION", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "PARTIAL-REGION", "00")
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = "PARTIAL-REGION",
            bidNtceOrd = "00",
            status = "PROCESSED",
            succeededItemCount = 1,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.PARTIALLY_FAILED)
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
    @DisplayName("같은 공고에 정상 row와 실패 row가 함께 있으면 HAS_ROWS를 우선 확정한다")
    fun completeOperation_licenseLimitWithRowsAndFailure_prioritizesHasRows() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-has-rows-priority"))
        val noticeId = insertBidNotice("HAS-ROWS-FAILURE", "00")
        insertRunNotice(run.collectionRunId, noticeId, "HAS-ROWS-FAILURE", "00")
        val payloadId =
            insertLicenseLimitPayload(
                collectionRunId = run.collectionRunId,
                status = "PARTIALLY_PROCESSED",
                failedItemCount = 1,
            )
        insertLicenseLimitGroup(payloadId, noticeId, "HAS-ROWS-FAILURE", "00")
        insertLicenseLimitFailure(payloadId, "HAS-ROWS-FAILURE", "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(enrichmentStatus(noticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
    }

    @Test
    @DisplayName("공고 목록이 0건이면 면허제한 원문 JSON 없이도 면허제한 작업을 완료한다")
    fun completeOperation_emptyLicenseLimitWithoutPayload_marksOperationCompleted() {
        val run = saveAndCompleteEmptyBidNoticeList()

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.totalNoticeCount).isZero()
        assertThat(result.hasRowsCount).isZero()
        assertThat(result.noRowsCount).isZero()
        assertThat(operationSourcePayloadCount(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isZero()
        assertThat(rowCount("bid_notice_enrichment_statuses")).isZero()
    }

    @Test
    @DisplayName("공고 목록이 0건인데 면허제한 Job이 있으면 내부 오류로 완료를 거부한다")
    fun completeOperation_emptyLicenseLimitWithFailedPayload_throwsInternalError() {
        val run = saveAndCompleteEmptyBidNoticeList(collectionRunKey = "empty-license-failed")
        insertLicenseLimitPayload(run.collectionRunId, status = "FAILED", failedItemCount = 1)

        assertInternalError {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(operationSourcePayloadCount(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isZero()
        assertThat(rowCount("bid_notice_enrichment_statuses")).isZero()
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

    @ParameterizedTest(name = "면허제한 Job 상태={0}")
    @ValueSource(strings = ["RECEIVED", "FAILED"])
    @DisplayName("공고가 있는 면허제한 작업은 처리 중이거나 최종 실패한 Job이 있으면 완료를 거부한다")
    fun completeOperation_licenseLimitWithInvalidJobStatus_throwsMateException(status: String) {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-invalid-status-$status"))
        val noticeId = insertBidNotice("INVALID-LIC-$status", "00")
        insertRunNotice(run.collectionRunId, noticeId, "INVALID-LIC-$status", "00")
        insertBidNoticeListPayload(run.collectionRunId, pageNo = 2)
        insertLicenseLimitPayload(run.collectionRunId, status = status, failedItemCount = if (status == "FAILED") 1 else 0)
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }.isInstanceOf(MateException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("공고가 있는 면허제한 작업에 원문 Job이 없으면 완료를 거부한다")
    fun completeOperation_licenseLimitWithoutJobs_throwsMateException() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-without-jobs"))
        val noticeId = insertBidNotice("WITHOUT-LICENSE-JOB", "00")
        insertRunNotice(run.collectionRunId, noticeId, "WITHOUT-LICENSE-JOB", "00")
        insertBidNoticeListPayload(run.collectionRunId, pageNo = 2)
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }.isInstanceOf(MateException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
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
            .contains("partiallyProcessedCount=1", "failedItemCount=1")
        assertThat(enrichmentStatus(bidNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
    }

    @Test
    @DisplayName("참가가능지역 작업 완료는 원문 JSON 처리가 끝나기 전이면 거부한다")
    fun completeOperation_participationRegionWithPendingPayload_throwsMateException() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    operations = participationRegionOperations(),
                ),
            )
        val bidNoticeId = insertBidNotice("PENDING-REGION", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "PENDING-REGION", "00")
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = "PENDING-REGION",
            bidNtceOrd = "00",
            status = "RECEIVED",
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }.isInstanceOf(MateException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(rowCount("bid_notice_enrichment_statuses")).isZero()
    }

    @Test
    @DisplayName("참가가능지역 작업 완료는 공고별 HAS_ROWS, NO_ROWS, FETCH_FAILED 상태를 확정한다")
    fun completeOperation_participationRegion_upsertsEnrichmentStatuses() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    operations = participationRegionOperations(),
                ),
            )
        val hasRowsNoticeId = insertBidNotice("REGION-HAS", "00")
        val noRowsNoticeId = insertBidNotice("REGION-NONE", "00")
        val failedNoticeId = insertBidNotice("REGION-FAILED", "00")
        insertRunNotice(run.collectionRunId, hasRowsNoticeId, "REGION-HAS", "00")
        insertRunNotice(run.collectionRunId, noRowsNoticeId, "REGION-NONE", "00")
        insertRunNotice(run.collectionRunId, failedNoticeId, "REGION-FAILED", "00")
        val windowPayloadId =
            insertParticipationRegionPayload(
                collectionRunId = run.collectionRunId,
                bidNtceNo = null,
                bidNtceOrd = null,
                requestScope = "WINDOW",
                status = "PARTIALLY_PROCESSED",
                itemCount = 2,
                succeededItemCount = 1,
                failedItemCount = 1,
            )
        insertParticipationRegion(
            sourcePayloadId = windowPayloadId,
            bidNoticeId = hasRowsNoticeId,
            rawRegionName = "대전광역시",
        )
        insertParticipationRegionFailure(
            sourcePayloadId = windowPayloadId,
            bidNtceNo = "REGION-FAILED",
            bidNtceOrd = "00",
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.PARTIALLY_FAILED)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.totalNoticeCount).isEqualTo(3)
        assertThat(result.hasRowsCount).isEqualTo(1)
        assertThat(result.noRowsCount).isEqualTo(1)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(enrichmentStatus(hasRowsNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(enrichmentStatus(noRowsNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(enrichmentStatus(failedNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
    }

    @Test
    @DisplayName("공고 목록이 0건이면 참가가능지역 원문 요청 없이 작업을 완료한다")
    fun completeOperation_emptyParticipationRegionWithoutPayload_marksOperationCompleted() {
        val run =
            saveAndCompleteEmptyBidNoticeList(
                collectionRunKey = "empty-participation-no-payload",
                operations = participationRegionOperations(),
            )

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.failedCount).isZero()
        assertThat(operationSourcePayloadCount(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)).isZero()
    }

    @Test
    @DisplayName("공고 목록이 0건인데 처리 중인 참가가능지역 Job이 있으면 내부 오류로 완료를 거부한다")
    fun completeOperation_emptyParticipationRegionWithPendingPayload_throwsInternalError() {
        val run =
            saveAndCompleteEmptyBidNoticeList(
                collectionRunKey = "empty-participation-pending",
                operations = participationRegionOperations(),
            )
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = null,
            bidNtceOrd = null,
            status = "RECEIVED",
            requestScope = "WINDOW",
        )

        assertInternalError {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("공고 목록이 0건인데 실패한 참가가능지역 Job이 있으면 내부 오류로 완료를 거부한다")
    fun completeOperation_emptyParticipationRegionWithFailedPayload_throwsInternalError() {
        val run =
            saveAndCompleteEmptyBidNoticeList(
                collectionRunKey = "empty-participation-failed",
                operations = participationRegionOperations(),
            )
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = null,
            bidNtceOrd = null,
            status = "FAILED",
            failedItemCount = 1,
            requestScope = "WINDOW",
        )

        assertInternalError {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("공고 목록이 0건인데 부분 성공한 참가가능지역 Job이 있으면 내부 오류로 완료를 거부한다")
    fun completeOperation_emptyParticipationRegionWithPartialPayload_throwsInternalError() {
        val run =
            saveAndCompleteEmptyBidNoticeList(
                collectionRunKey = "empty-participation-partial",
                operations = participationRegionOperations(),
            )
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = null,
            bidNtceOrd = null,
            status = "PARTIALLY_PROCESSED",
            itemCount = 2,
            succeededItemCount = 1,
            failedItemCount = 1,
            requestScope = "WINDOW",
        )

        assertInternalError {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(operationErrorMessage(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)).isNull()
    }

    @Test
    @DisplayName("참가가능지역 작업 완료는 이번 실행에서 사라진 기존 공고-지역 연결만 비활성화한다")
    fun completeOperation_participationRegion_softDeletesStaleRegionLinks() {
        val run = port.saveIfAbsent(saveCommand(operations = participationRegionOperations()))
        val bidNoticeId = insertBidNotice("REGION-REFRESH", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-REFRESH", "00")
        insertParticipationRegion(sourcePayloadId = null, bidNoticeId = bidNoticeId, rawRegionName = "서울특별시")
        insertParticipationRegion(sourcePayloadId = null, bidNoticeId = bidNoticeId, rawRegionName = "경기도")
        val currentPayloadId =
            insertParticipationRegionPayload(
                collectionRunId = run.collectionRunId,
                bidNtceNo = null,
                bidNtceOrd = null,
                requestScope = "WINDOW",
                status = "PROCESSED",
                itemCount = 1,
                succeededItemCount = 1,
            )
        linkParticipationRegionToPayload(bidNoticeId, "서울특별시", currentPayloadId)
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(participationRegionNames(bidNoticeId, deleted = false)).containsExactly("서울특별시")
        assertThat(participationRegionNames(bidNoticeId, deleted = true)).containsExactly("경기도")
    }

    @Test
    @DisplayName("참가가능지역 작업 완료는 실패한 원문 지역은 보존하고 원문에서 사라진 지역만 비활성화한다")
    fun completeOperation_participationRegion_preservesFailedRawRegionAndDeletesAbsentRegion() {
        val run = port.saveIfAbsent(saveCommand(operations = participationRegionOperations()))
        val bidNoticeId = insertBidNotice("REGION-PARTIAL", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-PARTIAL", "00")
        insertParticipationRegion(sourcePayloadId = null, bidNoticeId = bidNoticeId, rawRegionName = "서울특별시")
        insertParticipationRegion(sourcePayloadId = null, bidNoticeId = bidNoticeId, rawRegionName = "경기도")
        insertParticipationRegion(sourcePayloadId = null, bidNoticeId = bidNoticeId, rawRegionName = "인천광역시")
        val currentPayloadId =
            insertParticipationRegionPayload(
                collectionRunId = run.collectionRunId,
                bidNtceNo = null,
                bidNtceOrd = null,
                requestScope = "WINDOW",
                status = "PARTIALLY_PROCESSED",
                itemCount = 2,
                succeededItemCount = 1,
                failedItemCount = 1,
            )
        linkParticipationRegionToPayload(bidNoticeId, "서울특별시", currentPayloadId)
        insertParticipationRegionFailure(
            sourcePayloadId = currentPayloadId,
            bidNtceNo = "REGION-PARTIAL",
            bidNtceOrd = "00",
            rawRegionName = "경기도",
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(participationRegionNames(bidNoticeId, deleted = false)).containsExactly("경기도", "서울특별시")
        assertThat(participationRegionNames(bidNoticeId, deleted = true)).containsExactly("인천광역시")
    }

    @Test
    @DisplayName("참가가능지역 작업 완료는 이번 실행의 원문 JSON이 없으면 거부한다")
    fun completeOperation_participationRegionWithoutPayload_throwsMateException() {
        val run = port.saveIfAbsent(saveCommand(operations = participationRegionOperations()))
        val bidNoticeId = insertBidNotice("REGION-NO-PAYLOAD", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-NO-PAYLOAD", "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }.isInstanceOf(MateException::class.java)
    }

    @Test
    @DisplayName("공고를 식별할 수 없는 WINDOW 전체 실패 Job이 있으면 완료를 거부한다")
    fun completeOperation_participationRegionWithUnidentifiedWindowFailure_throwsMateException() {
        val run = port.saveIfAbsent(saveCommand(operations = participationRegionOperations()))
        val firstNoticeId = insertBidNotice("REG-WIN-FAIL-1", "00")
        val secondNoticeId = insertBidNotice("REG-WIN-FAIL-2", "00")
        insertRunNotice(run.collectionRunId, firstNoticeId, "REG-WIN-FAIL-1", "00")
        insertRunNotice(run.collectionRunId, secondNoticeId, "REG-WIN-FAIL-2", "00")
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = null,
            bidNtceOrd = null,
            requestScope = "WINDOW",
            status = "FAILED",
            itemCount = 0,
            failedItemCount = 0,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }.isInstanceOf(MateException::class.java)
        assertThat(rowCount("bid_notice_enrichment_statuses")).isZero()
    }

    @Test
    @DisplayName("참가가능지역 작업 완료는 기존 HAS_ROWS를 NO_ROWS로 낮추지 않는다")
    fun completeOperation_participationRegion_doesNotDowngradeExistingHasRows() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    operations = participationRegionOperations(),
                ),
            )
        val bidNoticeId = insertBidNotice("KEEP-HAS", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "KEEP-HAS", "00")
        insertEnrichmentStatus(
            bidNoticeId = bidNoticeId,
            enrichmentType = "PARTICIPATION_REGION",
            status = BidNoticeEnrichmentStatus.HAS_ROWS.name,
        )
        insertParticipationRegionPayload(
            collectionRunId = run.collectionRunId,
            bidNtceNo = "KEEP-HAS",
            bidNtceOrd = "00",
            status = "PROCESSED",
            itemCount = 0,
            succeededItemCount = 0,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(enrichmentStatus(bidNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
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

    @Test
    @DisplayName("공고 0건 실행은 등록된 모든 작업을 완료한 후 전체 완료되고 재호출은 중복 결과를 반환한다")
    fun completeOperation_emptyRunCompletedInOrder_finishesRunAndReturnsDuplicate() {
        val operations =
            listOf(
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
            )
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "empty-all-operations", operations = operations))
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 0)

        val bidNoticeListResult =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        val licenseLimitResult =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        val participationRegionResult =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        val duplicate =
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(bidNoticeListResult.runStatus).isEqualTo(NaraCollectionRunStatus.RUNNING)
        assertThat(licenseLimitResult.runStatus).isEqualTo(NaraCollectionRunStatus.RUNNING)
        assertThat(participationRegionResult.runStatus).isEqualTo(NaraCollectionRunStatus.COMPLETED)
        assertThat(operations.map { operationStatus(run.collectionRunId, it) })
            .containsOnly(NaraCollectionRunOperationStatus.COMPLETED.name)
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.runStatus).isEqualTo(NaraCollectionRunStatus.COMPLETED)
        assertThat(duplicate.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(rowCount("bid_notice_enrichment_statuses")).isZero()
    }

    @Test
    @DisplayName("작업 실패는 대기 후속 작업을 Job 유무에 따라 SKIPPED 또는 ABORTED로 닫고 RUNNING은 항상 ABORTED로 닫는다")
    fun failOperation_terminatesAllSuccessorsAndFailsRun() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "failure-termination",
                    operations =
                        listOf(
                            NaraCollectionRunOperation.BID_NOTICE_LIST,
                            NaraCollectionRunOperation.LICENSE_LIMIT,
                            NaraCollectionRunOperation.PARTICIPATION_REGION,
                            NaraCollectionRunOperation.BASE_AMOUNT,
                        ),
                ),
            )
        insertJob(
            collectionRunId = run.collectionRunId,
            operation = NaraCollectionRunOperation.PARTICIPATION_REGION,
            requestKey = "failure-participation-job",
            pageNo = 1,
            status = "RECEIVED",
        )
        jdbcTemplate.update(
            """
            UPDATE nara_collection_run_operations
            SET status = 'RUNNING', started_at = ?
            WHERE collection_run_id = ? AND operation = 'BASE_AMOUNT'
            """.trimIndent(),
            OffsetDateTime.parse("2026-07-07T10:20:00+09:00"),
            run.collectionRunId,
        )

        val result =
            port.failOperation(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = run.collectionRunId,
                    operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                    errorCode = "AIRFLOW_TASK_FAILED",
                    errorMessage = "공고 목록 수집 실패",
                    failedAt = OffsetDateTime.parse("2026-07-07T10:40:00+09:00"),
                ),
            )

        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.FAILED)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(result.skippedOperations).containsExactly(NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(result.abortedOperations)
            .containsExactly(
                NaraCollectionRunOperation.PARTICIPATION_REGION,
                NaraCollectionRunOperation.BASE_AMOUNT,
            )
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isEqualTo("SKIPPED")
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)).isEqualTo("ABORTED")
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEqualTo("ABORTED")
    }

    @Test
    @DisplayName("같은 실패 요청을 반복하면 최초 오류를 유지하고 duplicate 결과를 반환한다")
    fun failOperation_sameFailureRepeated_preservesFirstFailure() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "failure-idempotency",
                    operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                ),
            )
        val firstCommand =
            NaraCollectionRunOperationFailureSaveCommand(
                collectionRunId = run.collectionRunId,
                operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                errorCode = "FIRST_FAILURE",
                errorMessage = "최초 실패",
                failedAt = OffsetDateTime.parse("2026-07-07T10:40:00+09:00"),
            )

        val first = port.failOperation(firstCommand)
        val duplicate = port.failOperation(firstCommand)

        assertThat(first.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(operationError(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .containsExactly("FIRST_FAILURE", "최초 실패")
    }

    @Test
    @DisplayName("이미 완료된 작업에 늦은 실패가 와도 완료 상태와 결과를 덮어쓰지 않는다")
    fun failOperation_afterCompletion_returnsDuplicateWithoutOverwrite() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "late-failure-after-completion",
                    operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                ),
            )
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 0)
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val duplicate =
            port.failOperation(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = run.collectionRunId,
                    operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                    errorCode = "LATE_FAILURE",
                    errorMessage = "늦은 실패",
                    failedAt = OffsetDateTime.parse("2026-07-07T10:50:00+09:00"),
                ),
            )

        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(duplicate.runStatus).isEqualTo(NaraCollectionRunStatus.COMPLETED)
        assertThat(operationError(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
            .containsExactly(null, null)
    }

    @Test
    @DisplayName("선행 작업이 끝나지 않으면 후속 작업 실패 확정을 거부한다")
    fun failOperation_beforePredecessorTerminates_rejects() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "failure-before-predecessor",
                    operations =
                        listOf(
                            NaraCollectionRunOperation.BID_NOTICE_LIST,
                            NaraCollectionRunOperation.LICENSE_LIMIT,
                        ),
                ),
            )

        assertThatThrownBy {
            port.failOperation(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = run.collectionRunId,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    errorCode = "EARLY_FAILURE",
                    errorMessage = "선행 작업 전 실패",
                    failedAt = OffsetDateTime.parse("2026-07-07T10:40:00+09:00"),
                ),
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST)).isEqualTo("PENDING")
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isEqualTo("PENDING")
    }

    @Test
    @DisplayName("앞선 작업이 성공한 뒤 후속 작업이 실패하면 Run은 PARTIALLY_FAILED로 종료된다")
    fun failOperation_afterSuccessfulPredecessor_partiallyFailsRun() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "failure-after-success",
                    operations =
                        listOf(
                            NaraCollectionRunOperation.BID_NOTICE_LIST,
                            NaraCollectionRunOperation.LICENSE_LIMIT,
                        ),
                ),
            )
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 0)
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result =
            port.failOperation(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = run.collectionRunId,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    errorCode = "LICENSE_FAILURE",
                    errorMessage = "면허제한 수집 실패",
                    failedAt = OffsetDateTime.parse("2026-07-07T10:40:00+09:00"),
                ),
            )

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.PARTIALLY_FAILED)
    }

    @Test
    @DisplayName("기초금액 완료는 Job 처리 건수를 공통 장부에서 합산하고 부분 실패를 작업과 Run에 반영한다")
    fun completeOperation_baseAmount_usesJobCountsAndPartiallyFails() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "base-amount-complete",
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                ),
            )
        insertJob(
            collectionRunId = run.collectionRunId,
            operation = NaraCollectionRunOperation.BASE_AMOUNT,
            requestKey = "base-amount-complete-1",
            pageNo = 1,
            status = "PROCESSED",
            itemCount = 3,
            succeededItemCount = 2,
            excludedItemCount = 1,
        )
        insertJob(
            collectionRunId = run.collectionRunId,
            operation = NaraCollectionRunOperation.BASE_AMOUNT,
            requestKey = "base-amount-complete-2",
            pageNo = 2,
            status = "PARTIALLY_PROCESSED",
            itemCount = 4,
            succeededItemCount = 2,
            failedItemCount = 1,
            excludedItemCount = 1,
        )

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.PARTIALLY_FAILED)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(operationSnapshot(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))
            .containsExactly(7, 4, 2)
    }

    @Test
    @DisplayName("기초금액 Job이 0건이면 Run 공고 수와 관계없이 완료를 거부한다")
    fun completeOperation_baseAmountWithoutJob_rejects() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "base-amount-no-job",
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                ),
            )

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))
        }.isInstanceOfSatisfying(MateException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEqualTo("PENDING")
    }

    @Test
    @DisplayName("기초금액 Job이 처리 중이거나 최종 실패면 완료를 거부한다")
    fun completeOperation_baseAmountPendingOrFailedJob_rejects() {
        listOf("RECEIVED", "FAILED").forEachIndexed { index, status ->
            val run =
                port.saveIfAbsent(
                    saveCommand(
                        collectionRunKey = "base-amount-reject-$status",
                        operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                    ),
                )
            insertJob(
                collectionRunId = run.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                requestKey = "base-amount-reject-$index",
                pageNo = 1,
                status = status,
                itemCount = 1,
                failedItemCount = if (status == "FAILED") 1 else 0,
            )

            assertThatThrownBy {
                port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))
            }.isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
            assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEqualTo("PENDING")
        }
    }

    @Test
    @DisplayName("정상 0건 기초금액 Job은 조회 증명으로 인정해 작업을 완료한다")
    fun completeOperation_processedEmptyBaseAmountJob_completes() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "base-amount-empty-job",
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                ),
            )
        insertJob(
            collectionRunId = run.collectionRunId,
            operation = NaraCollectionRunOperation.BASE_AMOUNT,
            requestKey = "base-amount-empty-job-1",
            pageNo = 1,
            status = "PROCESSED",
        )

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(operationSnapshot(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))
            .containsExactly(0, 0, 1)
    }

    @Test
    @DisplayName("기초금액 terminal Job의 item 처리 건수 등식이 깨지면 DB가 저장 자체를 거부한다")
    fun insertJob_baseAmountInvalidTerminalItemCountInvariant_rejectsAtDatabaseBoundary() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "base-amount-invalid-count",
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                ),
            )
        assertThatThrownBy {
            insertJob(
                collectionRunId = run.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                requestKey = "base-amount-invalid-count-1",
                pageNo = 1,
                status = "PROCESSED",
                itemCount = 2,
                succeededItemCount = 1,
            )
        }.isInstanceOf(org.springframework.dao.DataIntegrityViolationException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEqualTo("PENDING")
    }

    @Test
    @DisplayName("기초금액 Job 합계가 완료 응답 정수 범위를 넘으면 snapshot을 저장하지 않는다")
    fun completeOperation_baseAmountAggregateOverflow_rejectsWithoutSnapshot() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "base-amount-overflow",
                    operations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                ),
            )
        repeat(2) { index ->
            insertJob(
                collectionRunId = run.collectionRunId,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                requestKey = "base-amount-overflow-$index",
                pageNo = index + 1,
                status = "PROCESSED",
                itemCount = Int.MAX_VALUE,
                succeededItemCount = Int.MAX_VALUE,
            )
        }

        assertInternalError {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))
        }

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEqualTo("PENDING")
        assertThat(operationSnapshot(run.collectionRunId, NaraCollectionRunOperation.BASE_AMOUNT))
            .containsExactly(0, 0, 0)
    }

    /**
     * 공고 0건을 증명하는 빈 공고 목록 원문 JSON을 저장하고 목록 작업까지 완료한다.
     */
    private fun saveAndCompleteEmptyBidNoticeList(
        collectionRunKey: String = COLLECTION_RUN_KEY,
        operations: List<NaraCollectionRunOperation> =
            listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT),
    ): NaraCollectionRunSaveResult {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = collectionRunKey, operations = operations))
        insertBidNoticeListPayload(run.collectionRunId, itemCount = 0)
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        return run
    }

    private fun saveCommand(
        collectionRunKey: String = COLLECTION_RUN_KEY,
        windowStart: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        windowEnd: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
        operations: List<NaraCollectionRunOperation> =
            listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT),
    ): NaraCollectionRunSaveCommand =
        NaraCollectionRunSaveCommand(
            collectionRunKey = collectionRunKey,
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

    private fun insertJob(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
        requestKey: String,
        pageNo: Int?,
        status: String,
        itemCount: Int = 0,
        succeededItemCount: Int = 0,
        failedItemCount: Int = 0,
        excludedItemCount: Int = 0,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                collection_run_id,
                collection_operation,
                business_type,
                page_no,
                status,
                item_count,
                succeeded_item_count,
                failed_item_count,
                excluded_item_count,
                processed_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            operation.name,
            requestKey,
            collectionRunId,
            operation.name,
            if (operation == NaraCollectionRunOperation.BASE_AMOUNT) "CONSTRUCTION" else null,
            pageNo,
            status,
            itemCount,
            succeededItemCount,
            failedItemCount,
            excludedItemCount,
            if (status in setOf("PROCESSED", "PARTIALLY_PROCESSED", "FAILED")) {
                OffsetDateTime.parse("2026-07-07T10:30:00+09:00")
            } else {
                null
            },
        ) ?: error("공통 원문 처리 Job 테스트 데이터를 만들 수 없습니다.")

    private fun readinessQuery(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ) = NaraCollectionRunOperationReadinessQuery(
        collectionRunId = collectionRunId,
        operation = operation,
    )

    private fun participationRegionOperations(): List<NaraCollectionRunOperation> =
        listOf(
            NaraCollectionRunOperation.BID_NOTICE_LIST,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
        )

    private fun insertBidNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
        bidType: BidType = BidType.CONSTRUCTION,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, ?, ?, ?, 'NORMAL')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            bidNtceNo,
            bidNtceOrd,
            "테스트 공고",
            bidType.name,
        ) ?: error("공고 테스트 데이터 id를 만들 수 없습니다.")

    private fun insertBidNoticeListPayload(
        collectionRunId: Long,
        status: String = "PROCESSED",
        itemCount: Int = 1,
        pageNo: Int = 1,
        queryType: String = "REGISTERED_AT",
        businessType: BidType = BidType.CONSTRUCTION,
    ): Long {
        val sourceOperation =
            when (businessType) {
                BidType.CONSTRUCTION -> NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK
                BidType.GOODS -> NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG
                BidType.SERVICE -> NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_SERVC
            }
        val succeededItemCount =
            when (status) {
                "PROCESSED" -> itemCount
                "PARTIALLY_PROCESSED" -> itemCount - 1
                else -> 0
            }
        val failedItemCount =
            when (status) {
                "PARTIALLY_PROCESSED" -> 1
                "FAILED" -> itemCount
                else -> 0
            }
        val jobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type,
                        request_key,
                        collection_run_id,
                        collection_operation,
                        business_type,
                        query_type,
                        page_no,
                        status,
                        item_count,
                        succeeded_item_count,
                        failed_item_count,
                        processed_at
                    ) VALUES (
                        'BID_NOTICE_LIST', ?, ?, 'BID_NOTICE_LIST', ?, ?, ?, ?, ?, ?, ?, ?
                    )
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "bid-list-job-$collectionRunId-${System.nanoTime()}",
                    collectionRunId,
                    businessType.name,
                    queryType,
                    pageNo,
                    status,
                    itemCount,
                    succeededItemCount,
                    failedItemCount,
                    if (status in setOf("PROCESSED", "PARTIALLY_PROCESSED", "FAILED")) {
                        OffsetDateTime.parse("2026-07-07T10:01:30+09:00")
                    } else {
                        null
                    },
                ),
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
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
                    ?,
                    'INCREMENTAL',
                    ?,
                    CAST(? AS jsonb),
                    CAST('{}' AS jsonb),
                    ?,
                    ?,
                    ?,
                    'BID_NOTICE_LIST'
                )
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                sourceOperation.name,
                "bid-list-payload-$collectionRunId-${businessType.name}-${queryType.toInqryDiv()}-page-$pageNo",
                """{"inqryDiv":"${queryType.toInqryDiv()}","pageNo":$pageNo}""",
                OffsetDateTime.parse("2026-07-07T10:01:00+09:00"),
                itemCount,
                collectionRunId,
            ),
        )
    }

    private fun insertRunNotice(
        collectionRunId: Long,
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        val bidNoticeJobCount =
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM nara_source_payload_processing_jobs
                WHERE collection_run_id = ?
                  AND collection_operation = 'BID_NOTICE_LIST'
                  AND deleted_at IS NULL
                """.trimIndent(),
                Int::class.java,
                collectionRunId,
            ) ?: 0
        if (bidNoticeJobCount == 0) {
            insertBidNoticeListPayload(collectionRunId)
        }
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
    ): Long {
        val succeededItemCount =
            when (status) {
                "PARTIALLY_PROCESSED" -> 1
                "PROCESSED" -> 1
                else -> 0
            }
        val itemCount = succeededItemCount + failedItemCount
        val requestKey = "license-limit-payload-$collectionRunId-${rowCount("nara_source_payload_processing_jobs") + 1}"
        val processingJobId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type,
                    request_key,
                    collection_run_id,
                    collection_operation,
                    status,
                    processing_attempt_count,
                    item_count,
                    succeeded_item_count,
                    failed_item_count,
                    excluded_item_count
                ) VALUES ('LICENSE_LIMIT', ?, ?, 'LICENSE_LIMIT', ?, 1, ?, ?, ?, 0)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
                collectionRunId,
                status,
                itemCount,
                succeededItemCount,
                failedItemCount,
            ) ?: error("면허제한 공통 Job 테스트 데이터 id를 만들 수 없습니다.")

        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_license_limit_source_payloads (
                processing_job_id,
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count,
                collection_run_id,
                collection_operation,
                request_scope
            ) VALUES (
                ?,
                'NARA',
                'getBidPblancListInfoLicenseLimit',
                ?,
                CAST('{}' AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                ?,
                ?,
                'LICENSE_LIMIT',
                'WINDOW'
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            processingJobId,
            requestKey,
            OffsetDateTime.parse("2026-07-07T10:10:00+09:00"),
            itemCount,
            collectionRunId,
        ) ?: error("면허제한 원문 JSON 저장 테스트 데이터 id를 만들 수 없습니다.")
    }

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

    private fun insertParticipationRegionPayload(
        collectionRunId: Long,
        bidNtceNo: String?,
        bidNtceOrd: String?,
        status: String,
        itemCount: Int = 1,
        succeededItemCount: Int = 0,
        failedItemCount: Int = 0,
        requestScope: String = "BID_NOTICE",
        jobStatus: String = status,
    ): Long {
        val requestKey = "participation-region-payload-$collectionRunId-$bidNtceNo-$bidNtceOrd-$status"
        val pageNo = if (requestScope == "WINDOW") nextParticipationRegionPageNo++ else null
        val processingJobId =
            insertParticipationRegionJob(
                requestKey = requestKey,
                collectionRunId = collectionRunId,
                status = jobStatus,
                itemCount = itemCount,
                succeededItemCount = succeededItemCount,
                failedItemCount = failedItemCount,
                pageNo = pageNo,
            )

        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_participation_region_source_payloads (
                processing_job_id,
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count,
                collection_run_id,
                collection_operation,
                request_scope,
                raw_bid_ntce_no,
                raw_bid_ntce_ord
            ) VALUES (
                ?,
                'NARA',
                'getBidPblancListInfoPrtcptPsblRgn',
                ?,
                CAST(? AS jsonb),
                CAST('{}' AS jsonb),
                ?,
                ?,
                ?,
                'PARTICIPATION_REGION',
                ?,
                ?,
                ?
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            processingJobId,
            requestKey,
            pageNo?.let { "{\"pageNo\":$it}" } ?: "{}",
            OffsetDateTime.parse("2026-07-07T10:20:00+09:00"),
            itemCount,
            collectionRunId,
            requestScope,
            bidNtceNo,
            bidNtceOrd,
        ) ?: error("참가가능지역 원문 JSON 저장 테스트 데이터 id를 만들 수 없습니다.")
    }

    private fun insertParticipationRegionJob(
        requestKey: String,
        collectionRunId: Long,
        status: String,
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
        pageNo: Int?,
    ): Long {
        val processing = status == "PROCESSING"
        val retryWait = status == "RETRY_WAIT"
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                collection_run_id,
                collection_operation,
                page_no,
                status,
                processing_token,
                processing_started_at,
                processing_attempt_count,
                next_retry_at,
                item_count,
                succeeded_item_count,
                failed_item_count,
                processed_at
            ) VALUES (
                'PARTICIPATION_REGION',
                ?,
                ?,
                'PARTICIPATION_REGION',
                ?,
                ?,
                ?,
                ?,
                ?,
                ?,
                ?,
                ?,
                ?,
                ?
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            requestKey,
            collectionRunId,
            pageNo,
            status,
            if (processing) java.util.UUID.randomUUID() else null,
            if (processing) OffsetDateTime.parse("2026-07-07T10:20:00+09:00") else null,
            if (processing || retryWait) 1 else 0,
            if (retryWait) OffsetDateTime.parse("2026-07-07T10:21:00+09:00") else null,
            itemCount,
            succeededItemCount,
            failedItemCount,
            if (status in setOf("PROCESSED", "PARTIALLY_PROCESSED", "FAILED")) {
                OffsetDateTime.parse("2026-07-07T10:20:30+09:00")
            } else {
                null
            },
        ) ?: error("참가가능지역 원문 처리 Job 테스트 데이터 id를 만들 수 없습니다.")
    }

    private fun insertParticipationRegion(
        sourcePayloadId: Long?,
        bidNoticeId: Long,
        rawRegionName: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions (
                bid_notice_id,
                region_id,
                source_payload_id,
                raw_region_name,
                normalized_region_name,
                mapping_status,
                limit_sequence_no
            ) VALUES (?, NULL, ?, ?, ?, 'MATCHED_EXACT', 1)
            """.trimIndent(),
            bidNoticeId,
            sourcePayloadId,
            rawRegionName,
            rawRegionName,
        )
    }

    private fun insertParticipationRegionFailure(
        sourcePayloadId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
        rawRegionName: String? = null,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_region_failures (
                source_payload_id,
                item_index,
                source_item_key,
                raw_bid_ntce_no,
                raw_bid_ntce_ord,
                raw_region_name,
                error_code,
                error_message,
                raw_item_json,
                resolution_status
            ) VALUES (?, 1, ?, ?, ?, ?, 'INVALID_LIMIT_SEQUENCE_NO', '참가가능지역 행을 처리할 수 없습니다.', CAST('{}' AS jsonb), 'OPEN')
            """.trimIndent(),
            sourcePayloadId,
            "$bidNtceNo:$bidNtceOrd:1",
            bidNtceNo,
            bidNtceOrd,
            rawRegionName,
        )
    }

    private fun linkParticipationRegionToPayload(
        bidNoticeId: Long,
        rawRegionName: String,
        sourcePayloadId: Long,
    ) {
        jdbcTemplate.update(
            """
            UPDATE bid_notice_participation_regions
            SET source_payload_id = ?
            WHERE bid_notice_id = ?
              AND raw_region_name = ?
            """.trimIndent(),
            sourcePayloadId,
            bidNoticeId,
            rawRegionName,
        )
    }

    private fun participationRegionNames(
        bidNoticeId: Long,
        deleted: Boolean,
    ): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT raw_region_name
            FROM bid_notice_participation_regions
            WHERE bid_notice_id = ?
              AND deleted_at IS ${if (deleted) "NOT NULL" else "NULL"}
            ORDER BY raw_region_name
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun insertEnrichmentStatus(
        bidNoticeId: Long,
        enrichmentType: String,
        status: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id,
                enrichment_type,
                status,
                processed_at
            ) VALUES (?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            enrichmentType,
            status,
            OffsetDateTime.parse("2026-07-07T09:00:00+09:00"),
        )
    }

    private fun assertInternalError(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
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

    private fun operationError(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): List<String?> =
        jdbcTemplate.queryForObject(
            """
            SELECT error_code, error_message
            FROM nara_collection_run_operations
            WHERE collection_run_id = ?
              AND operation = ?
            """.trimIndent(),
            { resultSet, _ ->
                listOf(
                    resultSet.getString("error_code"),
                    resultSet.getString("error_message"),
                )
            },
            collectionRunId,
            operation.name,
        ) ?: emptyList()

    private fun operationSourcePayloadCount(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT source_payload_count
            FROM nara_collection_run_operations
            WHERE collection_run_id = ?
              AND operation = ?
            """.trimIndent(),
            Int::class.java,
            collectionRunId,
            operation.name,
        ) ?: 0

    private fun operationSnapshot(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): List<Int> {
        val snapshot =
            jdbcTemplate.queryForMap(
                """
                SELECT total_count, fetched_count, source_payload_count
                FROM nara_collection_run_operations
                WHERE collection_run_id = ?
                  AND operation = ?
                """.trimIndent(),
                collectionRunId,
                operation.name,
            )
        return listOf(
            (snapshot["total_count"] as Number).toInt(),
            (snapshot["fetched_count"] as Number).toInt(),
            (snapshot["source_payload_count"] as Number).toInt(),
        )
    }

    private fun String.toInqryDiv(): String =
        when (this) {
            "REGISTERED_AT" -> "1"
            "BID_NOTICE_NO" -> "2"
            "CHANGED_AT" -> "3"
            else -> error("지원하지 않는 공고 조회 기준입니다. queryType=$this")
        }

    private fun enrichmentStatus(
        bidNoticeId: Long,
        enrichmentType: String = "LICENSE_LIMIT",
    ): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT status
            FROM bid_notice_enrichment_statuses
            WHERE bid_notice_id = ?
              AND enrichment_type = ?
              AND deleted_at IS NULL
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
            enrichmentType,
        )

    private companion object {
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
    }
}
