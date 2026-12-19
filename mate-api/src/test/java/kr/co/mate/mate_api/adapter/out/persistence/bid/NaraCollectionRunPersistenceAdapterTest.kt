package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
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
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(NaraCollectionRunPersistenceAdapter::class, TestcontainersConfiguration::class)
class NaraCollectionRunPersistenceAdapterTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var port: NaraCollectionRunPort

    @Autowired
    private lateinit var readinessContextPort: NaraCollectionRunOperationReadinessContextPort

    @Autowired
    private lateinit var readinessUseCase: NaraCollectionRunOperationReadinessUseCase

    @Autowired
    private lateinit var regionSourcePort:
        kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_participation_region_publications RESTART IDENTITY CASCADE")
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
        assertThat(duplicate.totalNoticeCount).isEqualTo(firstCompletion.totalNoticeCount)
        assertThat(duplicate.hasRowsCount).isEqualTo(firstCompletion.hasRowsCount)
        assertThat(duplicate.noRowsCount).isEqualTo(firstCompletion.noRowsCount)
        assertThat(duplicate.failedCount).isEqualTo(firstCompletion.failedCount)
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
        val source = insertLicenseLimitPayload(run.collectionRunId)
        insertLicenseLimitGroup(source, bidNoticeId, "PARTIAL-LICENSE", "00", "정상 업종")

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
        val source =
            insertParticipationRegionPayload(
                collectionRunId = run.collectionRunId,
                bidNtceNo = "PARTIAL-REGION",
                bidNtceOrd = "00",
                status = "PROCESSED",
                succeededItemCount = 1,
            )
        insertParticipationRegion(source, bidNoticeId, "서울")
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
        val indexedCode = mapLicenseRequirementToActiveIndustry(licensePayloadId, "업종-HAS-ROWS")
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
        assertThat(licensePublicationOutcome(withRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(currentLicenseIndustryNames(withRowsNoticeId)).containsExactly("업종-HAS-ROWS")
        assertThat(activeLicenseIndexCodes(withRowsNoticeId)).containsExactly(indexedCode)
        assertThat(isIndustryRestricted(withRowsNoticeId)).isTrue()
        assertThat(licensePublicationOutcome(noRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(currentLicenseIndustryNames(noRowsNoticeId)).isEmpty()
        assertThat(isIndustryRestricted(noRowsNoticeId)).isFalse()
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
    @ValueSource(strings = ["RECEIVED"])
    @DisplayName("공고가 있는 면허제한 작업은 처리 중인 Job이 있으면 완료를 거부한다")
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
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(result.noRowsCount).isZero()
        assertThat(operationErrorMessage(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .contains("partiallyProcessedCount=1", "failedItemCount=1")
        assertThat(enrichmentStatus(bidNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
    }

    @Test
    @DisplayName("업종 제한 성공 후 후속 실패는 attempt만 실패로 바꾸고 이전 publication을 보존한다")
    fun completeOperation_licenseSuccessThenFailure_preservesPublication() {
        val noticeId = insertBidNotice("LICENSE-PRESERVE", "00")
        val successRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-preserve-success"))
        insertRunNotice(successRun.collectionRunId, noticeId, "LICENSE-PRESERVE", "00")
        val successPayload = insertLicenseLimitPayload(successRun.collectionRunId)
        insertLicenseLimitGroup(successPayload, noticeId, "LICENSE-PRESERVE", "00", "보존 업종")
        val indexedCode = mapLicenseRequirementToActiveIndustry(successPayload, "보존 업종")
        port.completeOperation(completeCommand(successRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(successRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        assertThat(activeLicenseIndexCodes(noticeId)).containsExactly(indexedCode)

        val failedRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-preserve-failure"))
        insertRunNotice(failedRun.collectionRunId, noticeId, "LICENSE-PRESERVE", "00")
        insertLicenseLimitPayload(
            collectionRunId = failedRun.collectionRunId,
            status = "FAILED",
            failedItemCount = 1,
            requestScope = "BID_NOTICE",
            bidNtceNo = "LICENSE-PRESERVE",
            bidNtceOrd = "00",
        )
        port.completeOperation(completeCommand(failedRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(failedRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(enrichmentStatus(noticeId)).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
        assertThat(enrichmentRunId(noticeId, "LICENSE_LIMIT")).isEqualTo(failedRun.collectionRunId)
        assertThat(licensePublicationRunId(noticeId)).isEqualTo(successRun.collectionRunId)
        assertThat(currentLicenseIndustryNames(noticeId)).containsExactly("보존 업종")
        assertThat(activeLicenseIndexCodes(noticeId)).containsExactly(indexedCode)
        assertThat(isIndustryRestricted(noticeId)).isTrue()
    }

    @Test
    @DisplayName("새 정상 NO_ROWS는 이전 HAS whole set을 비우고 제한 boolean을 false로 교체한다")
    fun completeOperation_licenseSuccessfulNoRows_replacesPreviousHas() {
        val noticeId = insertBidNotice("LICENSE-NO-REPLACE", "00")
        val firstRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-no-first"))
        insertRunNotice(firstRun.collectionRunId, noticeId, "LICENSE-NO-REPLACE", "00")
        val firstPayload = insertLicenseLimitPayload(firstRun.collectionRunId)
        insertLicenseLimitGroup(firstPayload, noticeId, "LICENSE-NO-REPLACE", "00", "삭제될 업종")
        val indexedCode = mapLicenseRequirementToActiveIndustry(firstPayload, "삭제될 업종")
        port.completeOperation(completeCommand(firstRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(firstRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        assertThat(activeLicenseIndexCodes(noticeId)).containsExactly(indexedCode)

        val noRowsRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-no-second"))
        insertRunNotice(noRowsRun.collectionRunId, noticeId, "LICENSE-NO-REPLACE", "00")
        insertLicenseLimitPayload(noRowsRun.collectionRunId, normalItemCount = 0)
        port.completeOperation(completeCommand(noRowsRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(noRowsRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(licensePublicationOutcome(noticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(licensePublicationRunId(noticeId)).isEqualTo(noRowsRun.collectionRunId)
        assertThat(currentLicenseIndustryNames(noticeId)).isEmpty()
        assertThat(activeLicenseIndexCodes(noticeId)).isEmpty()
        assertThat(isIndustryRestricted(noticeId)).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT selected_source_count FROM bid_notice_license_limit_publications WHERE bid_notice_id=?",
                Int::class.javaObjectType,
                noticeId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT source_payload_id FROM bid_notice_license_limit_publication_sources WHERE bid_notice_id=?",
                Long::class.javaObjectType,
                noticeId,
            ),
        ).isEmpty()
    }

    @Test
    @DisplayName("같은 run의 여러 source payload 중 최신 complete payload 한 벌만 canonical publication으로 게시한다")
    fun completeOperation_licenseMultiplePayloads_publishesLatestCompleteHierarchyOnly() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-canonical-latest"))
        val noticeId = insertBidNotice("LICENSE-CANONICAL", "00")
        insertRunNotice(run.collectionRunId, noticeId, "LICENSE-CANONICAL", "00")
        val oldPayload =
            insertLicenseLimitPayload(
                run.collectionRunId,
                fetchedAt = OffsetDateTime.parse("2026-07-07T10:01:00+09:00"),
            )
        insertLicenseLimitGroup(oldPayload, noticeId, "LICENSE-CANONICAL", "00", "과거 업종")
        val latestPayload =
            insertLicenseLimitPayload(
                run.collectionRunId,
                fetchedAt = OffsetDateTime.parse("2026-07-07T10:02:00+09:00"),
            )
        insertLicenseLimitGroup(latestPayload, noticeId, "LICENSE-CANONICAL", "00", "최신 업종")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(currentLicenseIndustryNames(noticeId)).containsExactly("최신 업종")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT source_payload_id FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                Long::class.java,
                noticeId,
            ),
        ).isEqualTo(latestPayload)
    }

    @Test
    @DisplayName("불완전한 과거 payload와 완전한 최신 payload가 함께 있으면 최신 complete hierarchy를 게시한다")
    fun completeOperation_licenseIncompleteOldAndCompleteLatest_publishesLatestComplete() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-incomplete-old"))
        val noticeId = insertBidNotice("LICENSE-COMPLETE", "00")
        insertRunNotice(run.collectionRunId, noticeId, "LICENSE-COMPLETE", "00")
        val oldPayload =
            insertLicenseLimitPayload(
                run.collectionRunId,
                fetchedAt = OffsetDateTime.parse("2026-07-07T10:01:00+09:00"),
            )
        insertIncompleteLicenseLimitGroup(oldPayload, noticeId, "LICENSE-COMPLETE", "00")
        val latestPayload =
            insertLicenseLimitPayload(
                run.collectionRunId,
                fetchedAt = OffsetDateTime.parse("2026-07-07T10:02:00+09:00"),
            )
        insertLicenseLimitGroup(latestPayload, noticeId, "LICENSE-COMPLETE", "00", "완전한 업종")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(currentLicenseIndustryNames(noticeId)).containsExactly("완전한 업종")
    }

    @Test
    @DisplayName("requirement source root가 parent group과 다르면 어떤 current 상태도 쓰지 않고 완료를 거부한다")
    fun completeOperation_licenseHierarchyRootMismatch_rollsBackBeforeWrite() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-root-mismatch"))
        val noticeId = insertBidNotice("LICENSE-ROOT-BAD", "00")
        insertRunNotice(run.collectionRunId, noticeId, "LICENSE-ROOT-BAD", "00")
        val parentPayload = insertLicenseLimitPayload(run.collectionRunId)
        insertLicenseLimitGroup(parentPayload, noticeId, "LICENSE-ROOT-BAD", "00")
        val foreignPayload = insertLicenseLimitPayload(run.collectionRunId)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_requirements
            SET source_payload_id = ?
            WHERE group_id IN (
                SELECT id FROM bid_notice_license_limit_groups WHERE source_payload_id = ?
            )
            """.trimIndent(),
            foreignPayload,
            parentPayload,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(licensePublicationOutcome(noticeId)).isNull()
        assertThat(enrichmentStatusOrNull(noticeId, "LICENSE_LIMIT")).isNull()
    }

    @Test
    @DisplayName("업종 제한 성공 후 불완전 hierarchy는 UNKNOWN attempt만 기록하고 이전 publication을 보존한다")
    fun completeOperation_licenseSuccessThenIncompleteHierarchy_preservesPublicationAsUnknown() {
        val noticeId = insertBidNotice("LIC-KEEP-UNKNOWN", "00")
        val successRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-unknown-success"))
        insertRunNotice(successRun.collectionRunId, noticeId, "LIC-KEEP-UNKNOWN", "00")
        val successPayload = insertLicenseLimitPayload(successRun.collectionRunId)
        insertLicenseLimitGroup(successPayload, noticeId, "LIC-KEEP-UNKNOWN", "00", "보존할 업종")
        val indexedCode = mapLicenseRequirementToActiveIndustry(successPayload, "보존할 업종")
        port.completeOperation(completeCommand(successRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(successRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        val unknownRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-unknown-attempt"))
        insertRunNotice(unknownRun.collectionRunId, noticeId, "LIC-KEEP-UNKNOWN", "00")
        val incompletePayload = insertLicenseLimitPayload(unknownRun.collectionRunId)
        insertIncompleteLicenseLimitGroup(incompletePayload, noticeId, "LIC-KEEP-UNKNOWN", "00")
        port.completeOperation(completeCommand(unknownRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(unknownRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(enrichmentStatus(noticeId)).isEqualTo(BidNoticeEnrichmentStatus.UNKNOWN.name)
        assertThat(enrichmentRunId(noticeId, "LICENSE_LIMIT")).isEqualTo(unknownRun.collectionRunId)
        assertThat(licensePublicationRunId(noticeId)).isEqualTo(successRun.collectionRunId)
        assertThat(currentLicenseIndustryNames(noticeId)).containsExactly("보존할 업종")
        assertThat(activeLicenseIndexCodes(noticeId)).containsExactly(indexedCode)
        assertThat(isIndustryRestricted(noticeId)).isTrue()
    }

    @Test
    @DisplayName("공고 key 없는 전역 업종 실패는 모든 비-HAS 공고를 NO_ROWS로 오판하지 않는다")
    fun completeOperation_licenseGlobalFailure_preservesEveryNonHasNotice() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-global-failure"))
        val firstNoticeId = insertBidNotice("LICENSE-GLOBAL-1", "00")
        val secondNoticeId = insertBidNotice("LICENSE-GLOBAL-2", "00")
        insertRunNotice(run.collectionRunId, firstNoticeId, "LICENSE-GLOBAL-1", "00")
        insertRunNotice(run.collectionRunId, secondNoticeId, "LICENSE-GLOBAL-2", "00")
        insertLicenseLimitPayload(
            collectionRunId = run.collectionRunId,
            status = "FAILED",
            failedItemCount = 1,
            requestScope = "WINDOW",
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        listOf(firstNoticeId, secondNoticeId).forEach { noticeId ->
            assertThat(enrichmentStatus(noticeId)).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
            assertThat(licensePublicationOutcome(noticeId)).isNull()
        }
    }

    @Test
    @DisplayName("더 오래된 업종 completion은 최신 publication과 attempt를 덮어쓰지 않는다")
    fun completeOperation_licenseStaleRun_doesNotOverwriteNewerState() {
        val oldRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "license-stale-old",
                    windowStart = OffsetDateTime.parse("2026-07-07T08:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T08:29:59+09:00"),
                ),
            )
        val newRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "license-stale-new",
                    windowStart = OffsetDateTime.parse("2026-07-07T12:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T12:29:59+09:00"),
                ),
            )
        val noticeId = insertBidNotice("LICENSE-STALE", "00")
        insertRunNotice(oldRun.collectionRunId, noticeId, "LICENSE-STALE", "00")
        insertRunNotice(newRun.collectionRunId, noticeId, "LICENSE-STALE", "00")
        val oldPayload = insertLicenseLimitPayload(oldRun.collectionRunId)
        val newPayload = insertLicenseLimitPayload(newRun.collectionRunId)
        insertLicenseLimitGroup(oldPayload, noticeId, "LICENSE-STALE", "00", "과거 업종")
        insertLicenseLimitGroup(newPayload, noticeId, "LICENSE-STALE", "00", "최신 업종")
        port.completeOperation(completeCommand(oldRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(newRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(newRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        val staleResult = port.completeOperation(completeCommand(oldRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        assertThat(staleResult.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(licensePublicationRunId(noticeId)).isEqualTo(newRun.collectionRunId)
        assertThat(enrichmentRunId(noticeId, "LICENSE_LIMIT")).isEqualTo(newRun.collectionRunId)
        assertThat(currentLicenseIndustryNames(noticeId)).containsExactly("최신 업종")
        assertThat(operationErrorMessage(oldRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isNull()
    }

    @Test
    @DisplayName("업종 payload와 Job run이 다르면 첫 write 전에 완료 전체를 거부한다")
    fun completeOperation_licensePayloadJobRunMismatch_writesNothing() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "license-mismatch-main"))
        val otherRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-mismatch-other"))
        val noticeId = insertBidNotice("LICENSE-MISMATCH", "00")
        insertRunNotice(run.collectionRunId, noticeId, "LICENSE-MISMATCH", "00")
        val payloadId = insertLicenseLimitPayload(run.collectionRunId)
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_source_payloads SET collection_run_id = ? WHERE id = ?",
            otherRun.collectionRunId,
            payloadId,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
        assertThat(licensePublicationOutcome(noticeId)).isNull()
        assertThat(enrichmentStatusOrNull(noticeId, "LICENSE_LIMIT")).isNull()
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
        assertThat(publicationOutcome(hasRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(currentParticipationRegionNames(hasRowsNoticeId)).containsExactly("대전광역시")
        assertThat(isLocalRestricted(hasRowsNoticeId)).isTrue()
        assertThat(publicationOutcome(noRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(currentParticipationRegionNames(noRowsNoticeId)).isEmpty()
        assertThat(isLocalRestricted(noRowsNoticeId)).isFalse()
        assertThat(publicationOutcome(failedNoticeId)).isNull()
        assertThat(isLocalRestricted(failedNoticeId)).isFalse()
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
    @DisplayName("참가가능지역 작업 완료는 raw 이력을 보존하고 current item만 이번 정상 집합으로 교체한다")
    fun completeOperation_participationRegion_preservesRawAndPublishesCurrentItems() {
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

        assertThat(participationRegionNames(bidNoticeId, deleted = false)).containsExactly("경기도", "서울특별시")
        assertThat(participationRegionNames(bidNoticeId, deleted = true)).isEmpty()
        assertThat(currentParticipationRegionNames(bidNoticeId)).containsExactly("서울특별시")
    }

    @Test
    @DisplayName("부분 실패와 정상 row가 같은 공고에 있으면 raw는 보존하고 정상 row를 게시한다")
    fun completeOperation_participationRegion_rowsWinFailureAndMarksPartial() {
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

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(enrichmentStatus(bidNoticeId, "PARTICIPATION_REGION")).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(publicationOutcome(bidNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(currentParticipationRegionNames(bidNoticeId)).containsExactly("서울특별시")
        assertThat(participationRegionNames(bidNoticeId, deleted = false)).containsExactly("경기도", "서울특별시", "인천광역시")
        assertThat(participationRegionNames(bidNoticeId, deleted = true)).isEmpty()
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
    @DisplayName("공고를 식별할 수 없는 WINDOW 전체 실패는 모든 공고의 publication을 보존한다")
    fun completeOperation_participationRegionWithUnidentifiedWindowFailure_preservesAll() {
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

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(enrichmentStatus(firstNoticeId, "PARTICIPATION_REGION")).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
        assertThat(enrichmentStatus(secondNoticeId, "PARTICIPATION_REGION")).isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
        assertThat(publicationOutcome(firstNoticeId)).isNull()
        assertThat(publicationOutcome(secondNoticeId)).isNull()
        assertThat(isLocalRestricted(firstNoticeId)).isFalse()
        assertThat(isLocalRestricted(secondNoticeId)).isFalse()
    }

    @Test
    @DisplayName("정상 빈 결과는 이전 attempt 상태와 관계없이 공식 NO_ROWS를 게시한다")
    fun completeOperation_participationRegion_publishesSuccessfulNoRows() {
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
            .isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(publicationOutcome(bidNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(currentParticipationRegionNames(bidNoticeId)).isEmpty()
        assertThat(isLocalRestricted(bidNoticeId)).isFalse()
    }

    @Test
    @DisplayName("새 정상 NO_ROWS는 이전 HAS publication과 current item을 빈 공식 집합으로 교체한다")
    fun completeOperation_participationRegion_successfulNoRowsReplacesPreviousHas() {
        val hasRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-has-before-no",
                    windowStart = OffsetDateTime.parse("2026-07-07T08:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T08:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val bidNoticeId = insertBidNotice("REGION-HAS-TO-NO", "00")
        insertRunNotice(hasRun.collectionRunId, bidNoticeId, "REGION-HAS-TO-NO", "00")
        val hasPayloadId =
            insertParticipationRegionPayload(
                hasRun.collectionRunId,
                null,
                null,
                "PROCESSED",
                succeededItemCount = 1,
                requestScope = "WINDOW",
            )
        insertParticipationRegion(hasPayloadId, bidNoticeId, "강원특별자치도")
        port.completeOperation(completeCommand(hasRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(hasRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        val noRowsRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-no-after-has",
                    windowStart = OffsetDateTime.parse("2026-07-07T13:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T13:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        insertRunNotice(noRowsRun.collectionRunId, bidNoticeId, "REGION-HAS-TO-NO", "00")
        insertParticipationRegionPayload(
            noRowsRun.collectionRunId,
            "REGION-HAS-TO-NO",
            "00",
            "PROCESSED",
            itemCount = 0,
            succeededItemCount = 0,
        )
        port.completeOperation(completeCommand(noRowsRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        port.completeOperation(completeCommand(noRowsRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(publicationRunId(bidNoticeId)).isEqualTo(noRowsRun.collectionRunId)
        assertThat(publicationOutcome(bidNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(currentParticipationRegionNames(bidNoticeId)).isEmpty()
        assertThat(isLocalRestricted(bidNoticeId)).isFalse()
    }

    @Test
    @DisplayName("최신 실패 attempt는 이전 HAS와 NO publication을 모두 보존한다")
    fun completeOperation_participationRegion_failedAttemptPreservesPreviousPublications() {
        val previousRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-previous-success",
                    windowStart = OffsetDateTime.parse("2026-07-07T09:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T09:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val hasRowsNoticeId = insertBidNotice("REGION-PREVIOUS-HAS", "00")
        val noRowsNoticeId = insertBidNotice("REGION-PREVIOUS-NO", "00")
        insertRunNotice(previousRun.collectionRunId, hasRowsNoticeId, "REGION-PREVIOUS-HAS", "00")
        insertRunNotice(previousRun.collectionRunId, noRowsNoticeId, "REGION-PREVIOUS-NO", "00")
        val previousPayloadId =
            insertParticipationRegionPayload(
                collectionRunId = previousRun.collectionRunId,
                bidNtceNo = null,
                bidNtceOrd = null,
                status = "PROCESSED",
                itemCount = 1,
                succeededItemCount = 1,
                requestScope = "WINDOW",
            )
        insertParticipationRegion(previousPayloadId, hasRowsNoticeId, "충청남도")
        port.completeOperation(completeCommand(previousRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(previousRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        val failedRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-current-failure",
                    windowStart = OffsetDateTime.parse("2026-07-07T11:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T11:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        insertRunNotice(failedRun.collectionRunId, hasRowsNoticeId, "REGION-PREVIOUS-HAS", "00")
        insertRunNotice(failedRun.collectionRunId, noRowsNoticeId, "REGION-PREVIOUS-NO", "00")
        insertParticipationRegionPayload(
            failedRun.collectionRunId,
            "REGION-PREVIOUS-HAS",
            "00",
            status = "FAILED",
            failedItemCount = 1,
        )
        insertParticipationRegionPayload(
            failedRun.collectionRunId,
            "REGION-PREVIOUS-NO",
            "00",
            status = "FAILED",
            failedItemCount = 1,
        )
        port.completeOperation(completeCommand(failedRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result =
            port.completeOperation(completeCommand(failedRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(enrichmentRunId(hasRowsNoticeId)).isEqualTo(failedRun.collectionRunId)
        assertThat(enrichmentStatus(hasRowsNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
        assertThat(publicationRunId(hasRowsNoticeId)).isEqualTo(previousRun.collectionRunId)
        assertThat(publicationOutcome(hasRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(currentParticipationRegionNames(hasRowsNoticeId)).containsExactly("충청남도")
        assertThat(isLocalRestricted(hasRowsNoticeId)).isTrue()
        assertThat(enrichmentRunId(noRowsNoticeId)).isEqualTo(failedRun.collectionRunId)
        assertThat(publicationRunId(noRowsNoticeId)).isEqualTo(previousRun.collectionRunId)
        assertThat(publicationOutcome(noRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(currentParticipationRegionNames(noRowsNoticeId)).isEmpty()
        assertThat(isLocalRestricted(noRowsNoticeId)).isFalse()
        assertThat(enrichmentErrorMessage(hasRowsNoticeId)).isNotBlank()
        assertThat(enrichmentErrorMessage(noRowsNoticeId)).isNotBlank()
    }

    @Test
    @DisplayName("공고 키가 있는 FAILED payload는 해당 공고만 보존하고 나머지는 NO_ROWS를 게시한다")
    fun completeOperation_participationRegion_keyedFailedPayloadPreservesOnlyIdentifiedNotice() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "region-keyed-failure", operations = participationRegionOperations()))
        val failedNoticeId = insertBidNotice("REGION-KEYED-FAILED", "00")
        val noRowsNoticeId = insertBidNotice("REGION-KEYED-NO", "00")
        insertRunNotice(run.collectionRunId, failedNoticeId, "REGION-KEYED-FAILED", "00")
        insertRunNotice(run.collectionRunId, noRowsNoticeId, "REGION-KEYED-NO", "00")
        insertParticipationRegionPayload(
            run.collectionRunId,
            "REGION-KEYED-FAILED",
            "00",
            status = "FAILED",
            failedItemCount = 1,
        )
        insertParticipationRegionPayload(
            run.collectionRunId,
            "REGION-KEYED-NO",
            "00",
            status = "PROCESSED",
            itemCount = 0,
            succeededItemCount = 0,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(enrichmentStatus(failedNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
        assertThat(publicationOutcome(failedNoticeId)).isNull()
        assertThat(enrichmentStatus(noRowsNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
        assertThat(publicationOutcome(noRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.NO_ROWS.name)
    }

    @Test
    @DisplayName("단건 정상 빈응답은 NO_ROWS이고 미응답 공고는 이전 정상 결과를 보존한 UNKNOWN이다")
    fun completeOperation_participationRegion_singleEmptyResponsePreservesUnansweredNotices() {
        assertUnansweredParticipationRegionsPreserved("PROCESSED")
    }

    @Test
    @DisplayName("단건 실패는 FETCH_FAILED이고 미응답 공고는 이전 정상 결과를 보존한 UNKNOWN이다")
    fun completeOperation_participationRegion_singleFailurePreservesUnansweredNotices() {
        assertUnansweredParticipationRegionsPreserved("FAILED")
    }

    private fun assertUnansweredParticipationRegionsPreserved(responseStatus: String) {
        val previousRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-unanswered-previous",
                    windowStart = OffsetDateTime.parse("2026-07-07T08:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T08:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val answeredNoticeId = insertBidNotice("REG-ANSWERED", "00")
        val preservedNoticeId = insertBidNotice("REG-UNANSWERED-OLD", "00")
        val newNoticeId = insertBidNotice("REG-UNANSWERED-NEW", "00")
        insertRunNotice(previousRun.collectionRunId, preservedNoticeId, "REG-UNANSWERED-OLD", "00")
        val previousPayloadId =
            insertParticipationRegionPayload(
                previousRun.collectionRunId,
                "REG-UNANSWERED-OLD",
                "00",
                "PROCESSED",
                itemCount = 1,
                succeededItemCount = 1,
            )
        insertParticipationRegion(previousPayloadId, preservedNoticeId, "충청남도")
        port.completeOperation(completeCommand(previousRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(previousRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        val previousPublication =
            jdbcTemplate.queryForMap(
                "SELECT * FROM bid_notice_participation_region_publications WHERE bid_notice_id = ?",
                preservedNoticeId,
            )
        val previousItems =
            jdbcTemplate.queryForList(
                "SELECT * FROM bid_notice_participation_region_current_items WHERE bid_notice_id = ? ORDER BY id",
                preservedNoticeId,
            )
        assertThat(previousPublication["published_at"]).isNotNull()
        assertThat(previousItems).hasSize(1)

        val run =
            port.saveIfAbsent(
                saveCommand(collectionRunKey = "region-unanswered-current", operations = participationRegionOperations())
                    .copy(startedAt = OffsetDateTime.parse("2026-07-07T11:00:00+09:00")),
            )
        insertRunNotice(run.collectionRunId, answeredNoticeId, "REG-ANSWERED", "00")
        insertRunNotice(run.collectionRunId, preservedNoticeId, "REG-UNANSWERED-OLD", "00")
        insertRunNotice(run.collectionRunId, newNoticeId, "REG-UNANSWERED-NEW", "00")
        insertParticipationRegionPayload(
            run.collectionRunId,
            "REG-ANSWERED",
            "00",
            responseStatus,
            itemCount = if (responseStatus == "FAILED") 1 else 0,
            failedItemCount = if (responseStatus == "FAILED") 1 else 0,
            fetchedAt = OffsetDateTime.parse("2026-07-07T11:20:00+09:00"),
        )
        port.completeOperation(
            completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST)
                .copy(completedAt = OffsetDateTime.parse("2026-07-07T11:10:00+09:00")),
        )
        port.completeOperation(
            completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)
                .copy(completedAt = OffsetDateTime.parse("2026-07-07T11:40:00+09:00")),
        )

        val answeredStatus = if (responseStatus == "FAILED") "FETCH_FAILED" else "NO_ROWS"
        assertThat(enrichmentStatus(answeredNoticeId, "PARTICIPATION_REGION")).isEqualTo(answeredStatus)
        assertThat(publicationOutcome(answeredNoticeId)).isEqualTo(if (responseStatus == "FAILED") null else "NO_ROWS")
        assertThat(isLocalRestricted(answeredNoticeId)).isFalse()
        assertThat(currentParticipationRegionNames(answeredNoticeId)).isEmpty()
        listOf(preservedNoticeId, newNoticeId).forEach { noticeId ->
            assertThat(enrichmentStatus(noticeId, "PARTICIPATION_REGION")).isEqualTo("UNKNOWN")
            assertThat(enrichmentRunId(noticeId)).isEqualTo(run.collectionRunId)
            assertThat(enrichmentErrorMessage(noticeId)).isNotBlank()
        }
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT * FROM bid_notice_participation_region_publications WHERE bid_notice_id = ?",
                preservedNoticeId,
            ),
        ).isEqualTo(previousPublication)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT * FROM bid_notice_participation_region_current_items WHERE bid_notice_id = ? ORDER BY id",
                preservedNoticeId,
            ),
        ).isEqualTo(previousItems)
        assertThat(isLocalRestricted(preservedNoticeId)).isTrue()
        assertThat(publicationOutcome(newNoticeId)).isNull()
        assertThat(currentParticipationRegionNames(newNoticeId)).isEmpty()
        assertThat(isLocalRestricted(newNoticeId)).isFalse()
    }

    @Test
    @DisplayName("설명되지 않은 부분 실패는 정상 row를 우선 게시하고 나머지 공고를 NO_ROWS로 오판하지 않는다")
    fun completeOperation_participationRegion_unexplainedPartialFailurePreservesNonHasNotices() {
        val run =
            port.saveIfAbsent(
                saveCommand(collectionRunKey = "region-unexplained-partial", operations = participationRegionOperations()),
            )
        val hasRowsNoticeId = insertBidNotice("REGION-PARTIAL-HAS", "00")
        val uncertainNoticeId = insertBidNotice("REG-PARTIAL-UNKNOWN", "00")
        insertRunNotice(run.collectionRunId, hasRowsNoticeId, "REGION-PARTIAL-HAS", "00")
        insertRunNotice(run.collectionRunId, uncertainNoticeId, "REG-PARTIAL-UNKNOWN", "00")
        val payloadId =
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
        insertParticipationRegion(payloadId, hasRowsNoticeId, "경기도")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
        assertThat(publicationOutcome(hasRowsNoticeId)).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS.name)
        assertThat(currentParticipationRegionNames(hasRowsNoticeId)).containsExactly("경기도")
        assertThat(enrichmentStatus(uncertainNoticeId, "PARTICIPATION_REGION"))
            .isEqualTo(BidNoticeEnrichmentStatus.FETCH_FAILED.name)
        assertThat(publicationOutcome(uncertainNoticeId)).isNull()
    }

    @Test
    @DisplayName("더 오래된 completion은 최신 publication과 attempt를 덮어쓰지 않는다")
    fun completeOperation_participationRegion_staleRunDoesNotOverwriteNewerState() {
        val oldRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-stale-old",
                    windowStart = OffsetDateTime.parse("2026-07-07T08:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T08:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val newRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-stale-new",
                    windowStart = OffsetDateTime.parse("2026-07-07T12:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T12:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val bidNoticeId = insertBidNotice("REGION-STALE", "00")
        insertRunNotice(oldRun.collectionRunId, bidNoticeId, "REGION-STALE", "00")
        insertRunNotice(newRun.collectionRunId, bidNoticeId, "REGION-STALE", "00")
        val oldPayloadId =
            insertParticipationRegionPayload(
                oldRun.collectionRunId,
                null,
                null,
                "PROCESSED",
                succeededItemCount = 1,
                requestScope = "WINDOW",
            )
        val newPayloadId =
            insertParticipationRegionPayload(
                newRun.collectionRunId,
                null,
                null,
                "PROCESSED",
                succeededItemCount = 1,
                requestScope = "WINDOW",
            )
        insertParticipationRegion(oldPayloadId, bidNoticeId, "서울특별시")
        insertParticipationRegion(newPayloadId, bidNoticeId, "부산광역시")
        port.completeOperation(completeCommand(oldRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(newRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(newRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        val staleResult = port.completeOperation(completeCommand(oldRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(staleResult.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(publicationRunId(bidNoticeId)).isEqualTo(newRun.collectionRunId)
        assertThat(enrichmentRunId(bidNoticeId)).isEqualTo(newRun.collectionRunId)
        assertThat(currentParticipationRegionNames(bidNoticeId)).containsExactly("부산광역시")
        assertThat(operationErrorMessage(oldRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)).isNull()
    }

    @Test
    @DisplayName("더 최신 미완료 run이 일부 지역 identity를 덮으면 이전 run의 축소 집합을 게시하지 않는다")
    fun completeOperation_participationRegion_newerRawSourceMakesOlderCompletionStale() {
        val oldRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-overlap-old",
                    windowStart = OffsetDateTime.parse("2026-07-07T08:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T08:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val newRun =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-overlap-new",
                    windowStart = OffsetDateTime.parse("2026-07-07T12:00:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T12:29:59+09:00"),
                    operations = participationRegionOperations(),
                ),
            )
        val bidNoticeId = insertBidNotice("REGION-OVERLAP", "00")
        insertRunNotice(oldRun.collectionRunId, bidNoticeId, "REGION-OVERLAP", "00")
        insertRunNotice(newRun.collectionRunId, bidNoticeId, "REGION-OVERLAP", "00")
        val oldPayloadId =
            insertParticipationRegionPayload(
                oldRun.collectionRunId,
                null,
                null,
                "PROCESSED",
                itemCount = 2,
                succeededItemCount = 2,
                requestScope = "WINDOW",
            )
        insertParticipationRegion(oldPayloadId, bidNoticeId, "서울특별시")
        insertParticipationRegion(oldPayloadId, bidNoticeId, "부산광역시")
        val newPayloadId =
            insertParticipationRegionPayload(
                newRun.collectionRunId,
                null,
                null,
                "PROCESSED",
                itemCount = 1,
                succeededItemCount = 1,
                requestScope = "WINDOW",
            )
        linkParticipationRegionToPayload(bidNoticeId, "서울특별시", newPayloadId)
        port.completeOperation(completeCommand(oldRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(newRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        val result = port.completeOperation(completeCommand(oldRun.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))

        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(publicationOutcome(bidNoticeId)).isNull()
        assertThat(enrichmentStatusOrNull(bidNoticeId, "PARTICIPATION_REGION")).isNull()
        assertThat(currentParticipationRegionNames(bidNoticeId)).isEmpty()
        assertThat(isLocalRestricted(bidNoticeId)).isFalse()
    }

    @Test
    @DisplayName("payload와 Job run이 다르면 첫 write 전에 완료 전체를 거부한다")
    fun completeOperation_participationRegion_payloadJobRunMismatchWritesNothing() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "region-mismatch-main", operations = participationRegionOperations()))
        val otherRun =
            port.saveIfAbsent(
                saveCommand(collectionRunKey = "region-mismatch-other", operations = participationRegionOperations()),
            )
        val bidNoticeId = insertBidNotice("REGION-MISMATCH", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-MISMATCH", "00")
        insertParticipationRegionPayload(run.collectionRunId, null, null, "PROCESSED", itemCount = 0, requestScope = "WINDOW")
        val mismatchedPayloadId =
            insertParticipationRegionPayload(run.collectionRunId, "REGION-MISMATCH", "00", "PROCESSED", itemCount = 0)
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET collection_run_id = ?
            WHERE id = (
                SELECT processing_job_id
                FROM bid_notice_participation_region_source_payloads
                WHERE id = ?
            )
            """.trimIndent(),
            otherRun.collectionRunId,
            mismatchedPayloadId,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(publicationOutcome(bidNoticeId)).isNull()
        assertThat(enrichmentStatus(bidNoticeId, "PARTICIPATION_REGION")).isNull()
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("참가가능지역 payload와 Job operation이 다르면 첫 write 전에 완료 전체를 거부한다")
    fun completeOperation_participationRegion_payloadJobOperationMismatchWritesNothing() {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "region-operation-mismatch",
                    operations = participationRegionOperations(),
                ),
            )
        val bidNoticeId = insertBidNotice("REGION-OP-MISMATCH", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-OP-MISMATCH", "00")
        insertParticipationRegionPayload(run.collectionRunId, null, null, "PROCESSED", itemCount = 0, requestScope = "WINDOW")
        val mismatchedPayloadId =
            insertParticipationRegionPayload(run.collectionRunId, "REGION-OP-MISMATCH", "00", "PROCESSED", itemCount = 0)
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET collection_operation = 'LICENSE_LIMIT'
            WHERE id = (
                SELECT processing_job_id
                FROM bid_notice_participation_region_source_payloads
                WHERE id = ?
            )
            """.trimIndent(),
            mismatchedPayloadId,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("operation")
        assertThat(publicationOutcome(bidNoticeId)).isNull()
        assertThat(enrichmentStatus(bidNoticeId, "PARTICIPATION_REGION")).isNull()
        assertThat(currentParticipationRegionNames(bidNoticeId)).isEmpty()
        assertThat(isLocalRestricted(bidNoticeId)).isFalse()
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("참가가능지역 payload와 Job payload type이 다르면 첫 write 전에 완료 전체를 거부한다")
    fun completeOperation_participationRegion_payloadJobTypeMismatchWritesNothing() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "region-type-mismatch", operations = participationRegionOperations()))
        val bidNoticeId = insertBidNotice("REGION-TYPE-MISMATCH", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-TYPE-MISMATCH", "00")
        val mismatchedPayloadId =
            insertParticipationRegionPayload(run.collectionRunId, "REGION-TYPE-MISMATCH", "00", "PROCESSED", itemCount = 0)
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET payload_type = 'LICENSE_LIMIT'
            WHERE id = (
                SELECT processing_job_id
                FROM bid_notice_participation_region_source_payloads
                WHERE id = ?
            )
            """.trimIndent(),
            mismatchedPayloadId,
        )
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("payload type")
        assertThat(publicationOutcome(bidNoticeId)).isNull()
        assertThat(enrichmentStatus(bidNoticeId, "PARTICIPATION_REGION")).isNull()
        assertThat(currentParticipationRegionNames(bidNoticeId)).isEmpty()
        assertThat(isLocalRestricted(bidNoticeId)).isFalse()
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("외부 transaction rollback은 publication·boolean·attempt·operation을 함께 되돌린다")
    fun completeOperation_participationRegion_outerTransactionRollbackIsAtomic() {
        val run = port.saveIfAbsent(saveCommand(collectionRunKey = "region-outer-rollback", operations = participationRegionOperations()))
        val bidNoticeId = insertBidNotice("REGION-ROLLBACK", "00")
        insertRunNotice(run.collectionRunId, bidNoticeId, "REGION-ROLLBACK", "00")
        val payloadId =
            insertParticipationRegionPayload(run.collectionRunId, null, null, "PROCESSED", succeededItemCount = 1, requestScope = "WINDOW")
        insertParticipationRegion(payloadId, bidNoticeId, "대구광역시")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
                error("force outer rollback")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(publicationOutcome(bidNoticeId)).isNull()
        assertThat(currentParticipationRegionNames(bidNoticeId)).isEmpty()
        assertThat(isLocalRestricted(bidNoticeId)).isFalse()
        assertThat(enrichmentStatus(bidNoticeId, "PARTICIPATION_REGION")).isNull()
        assertThat(operationStatus(run.collectionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
    }

    @Test
    @DisplayName("업종 새 publication 뒤 외부 rollback은 이전 publication·boolean·attempt·operation을 함께 복원한다")
    fun completeOperation_license_outerTransactionRollbackRestoresPreviousSuccess() {
        val noticeId = insertBidNotice("LICENSE-ROLLBACK", "00")
        val successRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-rollback-success"))
        insertRunNotice(successRun.collectionRunId, noticeId, "LICENSE-ROLLBACK", "00")
        val successPayload = insertLicenseLimitPayload(successRun.collectionRunId)
        insertLicenseLimitGroup(successPayload, noticeId, "LICENSE-ROLLBACK", "00", "기존 업종")
        port.completeOperation(completeCommand(successRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        port.completeOperation(completeCommand(successRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))

        val rollbackRun = port.saveIfAbsent(saveCommand(collectionRunKey = "license-rollback-new"))
        insertRunNotice(rollbackRun.collectionRunId, noticeId, "LICENSE-ROLLBACK", "00")
        val rollbackPayload = insertLicenseLimitPayload(rollbackRun.collectionRunId)
        insertLicenseLimitGroup(rollbackPayload, noticeId, "LICENSE-ROLLBACK", "00", "롤백될 업종")
        port.completeOperation(completeCommand(rollbackRun.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                port.completeOperation(completeCommand(rollbackRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
                error("force outer rollback")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(licensePublicationRunId(noticeId)).isEqualTo(successRun.collectionRunId)
        assertThat(currentLicenseIndustryNames(noticeId)).containsExactly("기존 업종")
        assertThat(isIndustryRestricted(noticeId)).isTrue()
        assertThat(enrichmentRunId(noticeId, "LICENSE_LIMIT")).isEqualTo(successRun.collectionRunId)
        assertThat(operationStatus(rollbackRun.collectionRunId, NaraCollectionRunOperation.LICENSE_LIMIT))
            .isEqualTo(NaraCollectionRunOperationStatus.PENDING.name)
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
    @DisplayName("기초금액 Job이 처리 중이거나 처리 오류로 최종 실패면 완료를 거부한다")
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
                // 처리 오류(error_message 있음)로 끝난 Job만 거부 대상이다. 데이터 이유로만 실패한 Job은 부분 실패로 본다.
                errorMessage = if (status == "FAILED") "원문 처리 중 오류" else null,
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

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationFetchedAtWinsOverWindowRunAndSourceId(type: String) {
        val operation = NaraCollectionRunOperation.valueOf(type)
        val key = "${type.take(3)}-OBS-WINNER"
        val notice = insertBidNotice(key, "00")
        val wide = observationRun(type, notice, key, "wide", "2026-07-07T00:00:00+09:00", "2026-07-07T23:59:59+09:00")
        val narrow = observationRun(type, notice, key, "narrow", "2026-07-07T12:00:00+09:00", "2026-07-07T12:29:59+09:00")
        // 더 작은 원문 ID와 더 작은 조회 window가 실제로는 더 늦게 수집된 결과다.
        val winner = observationSource(type, narrow, notice, key, 11, listOf("최신"))
        val loser = observationSource(type, wide, notice, key, 10, listOf("과거"))
        assertThat(winner).isLessThan(loser)
        port.completeOperation(completeCommand(narrow, operation))
        val publication = observationPublicationSnapshot(type, notice)
        val diagnostic = observationDiagnosticSnapshot(type, notice)
        val result = port.completeOperation(completeCommand(wide, operation))
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(publication)
        assertThat(observationDiagnosticSnapshot(type, notice)).isEqualTo(diagnostic)
        val row =
            jdbcTemplate.queryForMap(
                "SELECT observed_at,observation_source_payload_id FROM ${observationPrefix(type)}_publications WHERE bid_notice_id=?",
                notice,
            )
        assertThat(row["observation_source_payload_id"]).isEqualTo(winner)
        assertThat((row["observed_at"] as java.sql.Timestamp).toInstant()).isEqualTo(observationTime(11).toInstant())
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT fetched_count FROM nara_collection_run_operations WHERE collection_run_id=? AND operation=?",
                Int::class.java,
                wide,
                type,
            ),
        ).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationFailureDoesNotContaminateSuccessfulWatermark(type: String) {
        val operation = NaraCollectionRunOperation.valueOf(type)
        val key = "${type.take(3)}-OBS-FAIL"
        val notice = insertBidNotice(key, "00")
        val failedRun = observationRun(type, notice, key, "failed")
        observationSource(type, failedRun, notice, key, 12, emptyList(), failed = true)
        assertThat(
            port.completeOperation(completeCommand(failedRun, operation)).operationStatus,
        ).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        val failedDiagnostic = observationDiagnosticSnapshot(type, notice)
        val successRun = observationRun(type, notice, key, "success")
        val success = observationSource(type, successRun, notice, key, 11, listOf("보존"))
        val result = port.completeOperation(completeCommand(successRun, operation))
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(observationDiagnosticSnapshot(type, notice)).isEqualTo(failedDiagnostic)
        assertThat(result.hasRowsCount).isEqualTo(1)
        assertThat(result.noRowsCount).isZero()
        assertThat(result.failedCount).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT observation_source_payload_id FROM ${observationPrefix(type)}_publications WHERE bid_notice_id=?",
                Long::class.java,
                notice,
            ),
        ).isEqualTo(success)
        val publication = observationPublicationSnapshot(type, notice)
        assertThat(publication.getValue("items")).isNotEmpty()
        assertThat(publication.getValue("boolean").single().values).contains(true)
        val duplicate = port.completeOperation(completeCommand(successRun, operation))
        assertThat(duplicate.hasRowsCount).isEqualTo(result.hasRowsCount)
        assertThat(duplicate.noRowsCount).isEqualTo(result.noRowsCount)
        assertThat(duplicate.failedCount).isEqualTo(result.failedCount)
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(publication)
        assertThat(observationDiagnosticSnapshot(type, notice)).isEqualTo(failedDiagnostic)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationLatestEmptyRemovesRowsAndOlderSuccessCannotReturn(type: String) {
        val operation = NaraCollectionRunOperation.valueOf(type)
        val key = "${type.take(3)}-OBS-EMPTY"
        val notice = insertBidNotice(key, "00")
        val first = observationRun(type, notice, key, "first")
        observationSource(type, first, notice, key, 11, listOf("지워질 값"))
        port.completeOperation(completeCommand(first, operation))
        val latest = observationRun(type, notice, key, "empty")
        val emptySource = observationSource(type, latest, notice, key, 12, emptyList())
        port.completeOperation(completeCommand(latest, operation))
        val snapshot = observationPublicationSnapshot(type, notice)
        assertThat(snapshot.getValue("items")).isEmpty()
        assertThat(snapshot.getValue("boolean").single().values).contains(false)
        assertThat(snapshot.getValue("publication").single())
            .containsEntry("outcome", "NO_ROWS")
            .containsEntry("observation_source_payload_id", emptySource)
        if (type == "LICENSE_LIMIT") {
            assertThat(snapshot.getValue("publication").single()).containsEntry("source_payload_id", null)
            assertThat(activeLicenseIndexCodes(notice)).isEmpty()
        }
        val old = observationRun(type, notice, key, "old")
        observationSource(type, old, notice, key, 10, listOf("되살아나면 안 됨"))
        port.completeOperation(completeCommand(old, operation))
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(snapshot)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationSameRunLatestDirectEmptyWins(type: String) {
        val key = "${type.take(3)}-OBS-SAME"
        val notice = insertBidNotice(key, "00")
        val run = observationRun(type, notice, key, "same")
        observationSource(type, run, notice, key, 10, listOf("과거"))
        val empty = observationSource(type, run, notice, key, 11, emptyList())
        port.completeOperation(completeCommand(run, NaraCollectionRunOperation.valueOf(type)))
        val state = observationPublicationSnapshot(type, notice)
        assertThat(state.getValue("publication").single())
            .containsEntry("outcome", "NO_ROWS")
            .containsEntry("observation_source_payload_id", empty)
        assertThat(state.getValue("items")).isEmpty()
        assertThat(state.getValue("boolean").single().values).contains(false)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationLastEmptyPagePreservesAllEarlierRows(type: String) {
        for (scope in listOf("WINDOW", "BID_NOTICE")) {
            val key = "${type.take(3)}-PAGES-${scope.take(1)}"
            val notice = insertBidNotice(key, "00")
            val run = observationRun(type, notice, key, scope)
            val first = observationSource(type, run, notice, key, 10, listOf("첫 페이지"), scope = scope, page = 1)
            val second = observationSource(type, run, notice, key, 11, listOf("둘째 페이지"), scope = scope, page = 2)
            observationSource(type, run, notice, key, 12, emptyList(), scope = scope, page = 3)
            port.completeOperation(completeCommand(run, NaraCollectionRunOperation.valueOf(type)))
            val state = observationPublicationSnapshot(type, notice)
            assertThat(state.getValue("items")).hasSize(2)
            assertThat(state.getValue("publication").single())
                .containsEntry("outcome", "HAS_ROWS")
                .containsEntry("observation_source_payload_id", second)
            assertThat(state.getValue("boolean").single().values).contains(true)
            if (type == "LICENSE_LIMIT") {
                assertThat(
                    jdbcTemplate.queryForObject(
                        "SELECT selected_source_count FROM bid_notice_license_limit_publications WHERE bid_notice_id=?",
                        Int::class.javaObjectType,
                        notice,
                    ),
                ).isEqualTo(2)
                assertThat(
                    jdbcTemplate.queryForList(
                        "SELECT source_payload_id FROM bid_notice_license_limit_publication_sources WHERE bid_notice_id=?",
                        Long::class.javaObjectType,
                        notice,
                    ),
                ).containsExactlyInAnyOrder(first, second)
            }
        }
    }

    @Test
    fun completeOperation_observationRegionImmutableSourcesPreserveCompleteSetAfterGlobalOverlap() {
        val type = "PARTICIPATION_REGION"
        val key = "OBS-IMMUTABLE"
        val notice = insertBidNotice(key, "00")
        val old = observationRun(type, notice, key, "old")
        val oldSource = observationSource(type, old, notice, key, 10, listOf("서울", "부산"))
        val newer = observationRun(type, notice, key, "newer")
        observationSource(type, newer, notice, key, 11, listOf("서울"))
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM bid_notice_participation_regions WHERE source_payload_id=?",
                Int::class.java,
                oldSource,
            ),
        ).isEqualTo(1)
        port.completeOperation(completeCommand(old, NaraCollectionRunOperation.PARTICIPATION_REGION))
        val published = observationPublicationSnapshot(type, notice)
        assertThat(currentParticipationRegionNames(notice)).containsExactly("서울", "부산")
        assertThat(published.getValue("publication").single()).containsEntry("observation_source_payload_id", oldSource)
        assertThat(published.getValue("boolean").single().values).contains(true)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM bid_notice_participation_region_source_items WHERE source_payload_id=?",
                Int::class.java,
                oldSource,
            ),
        ).isEqualTo(2)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationWindowUsesEachNoticeActualRowTime(type: String) {
        val operation = NaraCollectionRunOperation.valueOf(type)
        val aKey = "${type.take(3)}-PER-A"
        val bKey = "${type.take(3)}-PER-B"
        val a = insertBidNotice(aKey, "00")
        val b = insertBidNotice(bKey, "00")
        val run =
            port.saveIfAbsent(
                saveCommand(collectionRunKey = "obs-per-$type", operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, operation)),
            )
        insertRunNotice(run.collectionRunId, a, aKey, "00")
        insertRunNotice(run.collectionRunId, b, bKey, "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        val aSource = observationSource(type, run.collectionRunId, a, aKey, 10, listOf("A 과거"), scope = "WINDOW", page = 1)
        observationSource(type, run.collectionRunId, b, bKey, 15, listOf("B 최신"), scope = "WINDOW", page = 2)
        port.completeOperation(completeCommand(run.collectionRunId, operation))
        assertThat(
            observationPublicationSnapshot(type, a).getValue("publication").single(),
        ).containsEntry("observation_source_payload_id", aSource)
        val beforeB = observationPublicationSnapshot(type, b)
        val newerA = observationRun(type, a, aKey, "newer")
        val newerSource = observationSource(type, newerA, a, aKey, 12, listOf("A 최신"))
        port.completeOperation(completeCommand(newerA, operation))
        assertThat(
            observationPublicationSnapshot(type, a).getValue("publication").single(),
        ).containsEntry("observation_source_payload_id", newerSource)
        assertThat(observationPublicationSnapshot(type, b)).isEqualTo(beforeB)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationEqualFetchedAtUsesStableSourceId(type: String) {
        val key = "${type.take(3)}-OBS-TIE"
        val notice = insertBidNotice(key, "00")
        val run = observationRun(type, notice, key, "tie")
        val old = observationSource(type, run, notice, key, 10, listOf("동률 과거"))
        val latest = observationSource(type, run, notice, key, 10, emptyList())
        assertThat(latest).isGreaterThan(old)
        port.completeOperation(completeCommand(run, NaraCollectionRunOperation.valueOf(type)))
        val snapshot = observationPublicationSnapshot(type, notice)
        assertThat(
            snapshot.getValue("publication").single(),
        ).containsEntry("outcome", "NO_ROWS").containsEntry("observation_source_payload_id", latest)
        assertThat(snapshot.getValue("items")).isEmpty()
        assertThat(snapshot.getValue("boolean").single().values).contains(false)
    }

    @Test
    fun completeOperation_observationRegionReceiptMissingItemsIsUnknownNotEmpty() {
        val type = "PARTICIPATION_REGION"
        val key = "OBS-RECEIPT-LOSS"
        val notice = insertBidNotice(key, "00")
        val first = observationRun(type, notice, key, "first")
        observationSource(type, first, notice, key, 10, listOf("보존 지역"))
        port.completeOperation(completeCommand(first, NaraCollectionRunOperation.PARTICIPATION_REGION))
        val before = observationPublicationSnapshot(type, notice)
        val damaged = observationRun(type, notice, key, "damaged")
        val damagedSource = observationSource(type, damaged, notice, key, 11, listOf("누락 지역"))
        jdbcTemplate.update("DELETE FROM bid_notice_participation_region_source_items WHERE source_payload_id=?", damagedSource)
        val result = port.completeOperation(completeCommand(damaged, NaraCollectionRunOperation.PARTICIPATION_REGION))
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(before)
        assertThat(observationDiagnosticSnapshot(type, notice)).containsEntry("status", "UNKNOWN")
    }

    @Test
    fun completeOperation_observationRegionSameSemanticRowsAcrossPagesAreDeduplicated() {
        val type = "PARTICIPATION_REGION"
        val key = "OBS-REGION-DEDUPE"
        val notice = insertBidNotice(key, "00")
        val run = observationRun(type, notice, key, "pages")
        observationSource(type, run, notice, key, 10, listOf("서울"), page = 1)
        val latest = observationSource(type, run, notice, key, 11, listOf("서울"), page = 2)
        port.completeOperation(completeCommand(run, NaraCollectionRunOperation.PARTICIPATION_REGION))
        val state = observationPublicationSnapshot(type, notice)
        assertThat(state.getValue("items")).hasSize(1)
        assertThat(state.getValue("items").single()).containsEntry("source_payload_id", latest)
        assertThat(state.getValue("publication").single()).containsEntry("observation_source_payload_id", latest)
    }

    @Test
    fun completeOperation_observationRegionConflictingSemanticRowsAcrossPagesRejectsAtomically() {
        val type = "PARTICIPATION_REGION"
        val key = "OBS-REGION-CONFLICT"
        val notice = insertBidNotice(key, "00")
        val run = observationRun(type, notice, key, "conflict")
        observationSource(type, run, notice, key, 10, listOf("서울"), page = 1)
        val latest = observationSource(type, run, notice, key, 11, listOf("서울"), page = 2)
        jdbcTemplate.update(
            "UPDATE bid_notice_participation_region_source_items SET normalized_region_name='상이한 정규화' WHERE source_payload_id=?",
            latest,
        )
        val before = observationPublicationSnapshot(type, notice)
        assertThatThrownBy { port.completeOperation(completeCommand(run, NaraCollectionRunOperation.PARTICIPATION_REGION)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(before)
        assertThat(enrichmentStatusOrNull(notice, type)).isNull()
        assertThat(operationStatus(run, NaraCollectionRunOperation.PARTICIPATION_REGION)).isEqualTo("PENDING")
    }

    @Test
    fun completeOperation_observationRegionNewNormalCanReplaceDamagedLegacyInSameRun() {
        val type = "PARTICIPATION_REGION"
        val key = "OBS-LEGACY-NEW"
        val notice = insertBidNotice(key, "00")
        val run = observationRun(type, notice, key, "mixed")
        val legacy =
            insertParticipationRegionPayload(
                run,
                key,
                "00",
                "PROCESSED",
                itemCount = 2,
                succeededItemCount = 2,
                fetchedAt = observationTime(10),
            )
        insertParticipationRegion(legacy, notice, "서울")
        insertParticipationRegion(legacy, notice, "부산")
        val newer = observationSource(type, run, notice, key, 11, listOf("서울"))
        // 기존 helper 행의 nullable 순번과 새 정규화 순번을 같게 맞춰 실제 identity 이동을 만든다.
        linkParticipationRegionToPayload(notice, "서울", newer)
        port.completeOperation(completeCommand(run, NaraCollectionRunOperation.PARTICIPATION_REGION))
        val state = observationPublicationSnapshot(type, notice)
        assertThat(state.getValue("publication").single()).containsEntry("observation_source_payload_id", newer)
        assertThat(state.getValue("items")).hasSize(1)
        assertThat(state.getValue("boolean").single().values).contains(true)
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationNullItemCountIsRejectedAndPreservesPublication(type: String) {
        val operation = NaraCollectionRunOperation.valueOf(type)
        val key = "${type.take(3)}-NULL-COUNT"
        val notice = insertBidNotice(key, "00")
        val first = observationRun(type, notice, key, "first")
        observationSource(type, first, notice, key, 10, listOf("보존"))
        port.completeOperation(completeCommand(first, operation))
        val before = observationPublicationSnapshot(type, notice)
        val next = observationRun(type, notice, key, "unknown")
        val source = observationSource(type, next, notice, key, 11, emptyList())
        assertThatThrownBy {
            jdbcTemplate.update("UPDATE ${observationPrefix(type)}_source_payloads SET item_count=NULL WHERE id=?", source)
        }.isInstanceOf(org.springframework.dao.DataIntegrityViolationException::class.java)
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(before)
        assertThat(operationStatus(next, operation)).isEqualTo("PENDING")
    }

    @ParameterizedTest
    @ValueSource(strings = ["LICENSE_LIMIT", "PARTICIPATION_REGION"])
    fun completeOperation_observationDirectTargetMismatchRejectsBeforeWrites(type: String) {
        val operation = NaraCollectionRunOperation.valueOf(type)
        val aKey = "${type.take(3)}-TARGET-A"
        val bKey = "${type.take(3)}-TARGET-B"
        val a = insertBidNotice(aKey, "00")
        val b = insertBidNotice(bKey, "00")
        val run = observationRun(type, a, aKey, "mismatch")
        insertRunNotice(run, b, bKey, "00")
        val source = observationSource(type, run, a, aKey, 10, listOf("대상 불일치"))
        jdbcTemplate.update("UPDATE ${observationPrefix(type)}_source_payloads SET raw_bid_ntce_no=? WHERE id=?", bKey, source)
        val beforeA = observationPublicationSnapshot(type, a)
        val beforeB = observationPublicationSnapshot(type, b)
        assertThatThrownBy { port.completeOperation(completeCommand(run, operation)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(observationPublicationSnapshot(type, a)).isEqualTo(beforeA)
        assertThat(observationPublicationSnapshot(type, b)).isEqualTo(beforeB)
        assertThat(enrichmentStatusOrNull(a, type)).isNull()
        assertThat(enrichmentStatusOrNull(b, type)).isNull()
        assertThat(operationStatus(run, operation)).isEqualTo("PENDING")
    }

    @Test
    fun completeOperation_observationStaleUndisplayableLicenseDoesNotLabelNewFailure() {
        val type = "LICENSE_LIMIT"
        val operation = NaraCollectionRunOperation.LICENSE_LIMIT
        val key = "LIC-EMPTY-DISPLAY"
        val notice = insertBidNotice(key, "00")
        val publishedRun = observationRun(type, notice, key, "published")
        observationSource(type, publishedRun, notice, key, 12, listOf("보존 업종"))
        port.completeOperation(completeCommand(publishedRun, operation))
        val published = observationPublicationSnapshot(type, notice)
        val publishedDiagnostic = observationDiagnosticSnapshot(type, notice)

        val staleRun = observationRun(type, notice, key, "stale-display")
        val stale =
            insertLicenseLimitPayload(
                staleRun,
                requestScope = "BID_NOTICE",
                bidNtceNo = key,
                bidNtceOrd = "00",
                fetchedAt = observationTime(11),
            )
        insertLicenseLimitGroup(stale, notice, key, "00", "")
        val staleResult = port.completeOperation(completeCommand(staleRun, operation))
        assertThat(staleResult.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(staleResult.hasRowsCount).isZero()
        assertThat(staleResult.noRowsCount).isZero()
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(published)
        assertThat(observationDiagnosticSnapshot(type, notice)).isEqualTo(publishedDiagnostic)

        val mixedRun = observationRun(type, notice, key, "mixed-display-failure")
        val undisplayable =
            insertLicenseLimitPayload(
                mixedRun,
                requestScope = "BID_NOTICE",
                bidNtceNo = key,
                bidNtceOrd = "00",
                fetchedAt = observationTime(10),
            )
        insertLicenseLimitGroup(undisplayable, notice, key, "00", "")
        val failed = observationSource(type, mixedRun, notice, key, 13, emptyList(), failed = true)
        val result = port.completeOperation(completeCommand(mixedRun, operation))
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
        assertThat(result.hasRowsCount).isZero()
        assertThat(result.noRowsCount).isZero()
        assertThat(observationPublicationSnapshot(type, notice)).isEqualTo(published)
        assertThat(observationDiagnosticSnapshot(type, notice))
            .containsEntry("status", "FETCH_FAILED")
            .containsEntry("diagnostic_source_payload_id", failed)
        assertThat(enrichmentErrorMessage(notice, type)).contains("수집 또는 정규화 실패").doesNotContain("최종 업종")
    }

    private fun observationTime(hour: Int): OffsetDateTime =
        OffsetDateTime.parse("2026-07-07T${hour.toString().padStart(2, '0')}:00:00+09:00")

    private fun observationPrefix(type: String): String =
        if (type ==
            "LICENSE_LIMIT"
        ) {
            "bid_notice_license_limit"
        } else {
            "bid_notice_participation_region"
        }

    private fun observationRun(
        type: String,
        notice: Long,
        key: String,
        suffix: String,
        start: String = "2026-07-07T09:00:00+09:00",
        end: String = "2026-07-07T09:29:59+09:00",
    ): Long {
        val run =
            port.saveIfAbsent(
                saveCommand(
                    collectionRunKey = "$key-$suffix",
                    windowStart = OffsetDateTime.parse(start),
                    windowEnd = OffsetDateTime.parse(end),
                    operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.valueOf(type)),
                ),
            )
        insertRunNotice(run.collectionRunId, notice, key, "00")
        port.completeOperation(completeCommand(run.collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST))
        return run.collectionRunId
    }

    private fun observationSource(
        type: String,
        run: Long,
        notice: Long,
        key: String,
        hour: Int,
        names: List<String>,
        failed: Boolean = false,
        scope: String = "BID_NOTICE",
        page: Int? = null,
    ): Long {
        val source =
            if (type == "LICENSE_LIMIT") {
                insertLicenseLimitPayload(
                    run,
                    status = if (failed) "FAILED" else "PROCESSED",
                    failedItemCount = if (failed) 1 else 0,
                    requestScope = scope,
                    bidNtceNo = key.takeIf { scope == "BID_NOTICE" },
                    bidNtceOrd = "00".takeIf { scope == "BID_NOTICE" },
                    fetchedAt = observationTime(hour),
                    normalItemCount = names.size,
                ).also { id ->
                    names.forEach { name ->
                        insertLicenseLimitGroup(id, notice, key, "00", name)
                        mapLicenseRequirementToActiveIndustry(id, name)
                    }
                }
            } else {
                insertParticipationRegionPayload(
                    run,
                    key.takeIf { scope == "BID_NOTICE" },
                    "00".takeIf { scope == "BID_NOTICE" },
                    if (failed) "FAILED" else "PROCESSED",
                    itemCount = if (failed) 1 else names.size,
                    succeededItemCount = names.size,
                    failedItemCount = if (failed) 1 else 0,
                    requestScope = scope,
                    fetchedAt = observationTime(hour),
                    pageNumber = page,
                ).also { id ->
                    if (!failed) {
                        regionSourcePort.normalize(
                            kr.co.mate.mate_api.application.port.out.bid.participationregion.command
                                .BidNoticeParticipationRegionNormalizeCommand(
                                    id,
                                    names.mapIndexed { index, name ->
                                        kr.co.mate.mate_api.application.port.out.bid.participationregion.command
                                            .BidNoticeParticipationRegionNormalizeItem(
                                                index,
                                                key,
                                                "00",
                                                "$key:$index:$name",
                                                index + 1,
                                                name,
                                                name,
                                                null,
                                                BidNoticeParticipationRegionMappingStatus.UNMATCHED,
                                                tools.jackson.databind.json.JsonMapper
                                                    .builder()
                                                    .build()
                                                    .readTree("{}"),
                                            )
                                    },
                                    emptyList(),
                                    names.size,
                                    observationTime(hour).plusMinutes(1),
                                ),
                        )
                    }
                }
            }
        if (page != null) {
            val prefix = observationPrefix(type)
            jdbcTemplate.update(
                """
                UPDATE nara_source_payload_processing_jobs SET page_no=?
                WHERE id=(SELECT processing_job_id FROM ${prefix}_source_payloads WHERE id=?)
                """.trimIndent(),
                page,
                source,
            )
            jdbcTemplate.update(
                "UPDATE ${prefix}_source_payloads SET request_params=CAST(? AS jsonb) WHERE id=?",
                """{"pageNo":$page,"numOfRows":2,"inqryDiv":"1","inqryBgnDt":"202607070900","inqryEndDt":"202607070929"}""",
                source,
            )
        }
        return source
    }

    private fun observationPublicationSnapshot(
        type: String,
        notice: Long,
    ): Map<String, List<Map<String, Any?>>> {
        val prefix = observationPrefix(type)
        val rows = if (type == "LICENSE_LIMIT") "${prefix}_current_industries" else "${prefix}_current_items"
        val flag = if (type == "LICENSE_LIMIT") "is_industry_restricted" else "is_local_restricted"
        return mapOf(
            "publication" to jdbcTemplate.queryForList("SELECT * FROM ${prefix}_publications WHERE bid_notice_id=?", notice),
            "selectedSources" to
                if (type ==
                    "LICENSE_LIMIT"
                ) {
                    jdbcTemplate.queryForList(
                        "SELECT * FROM bid_notice_license_limit_publication_sources WHERE bid_notice_id=? ORDER BY source_payload_id",
                        notice,
                    )
                } else {
                    emptyList()
                },
            "items" to jdbcTemplate.queryForList("SELECT * FROM $rows WHERE bid_notice_id=? ORDER BY display_order", notice),
            "boolean" to jdbcTemplate.queryForList("SELECT $flag FROM bid_notices WHERE id=?", notice),
            "index" to
                if (type == "LICENSE_LIMIT") {
                    jdbcTemplate.queryForList(
                        "SELECT * FROM bid_notice_industries WHERE bid_notice_id=? AND source_type='LICENSE_LIMIT' ORDER BY id",
                        notice,
                    )
                } else {
                    emptyList()
                },
        )
    }

    private fun observationDiagnosticSnapshot(
        type: String,
        notice: Long,
    ): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_enrichment_statuses WHERE bid_notice_id=? AND enrichment_type=? AND deleted_at IS NULL",
            notice,
            type,
        )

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
        errorMessage: String? = null,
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
                processed_at,
                error_message
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
            errorMessage,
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
        requestScope: String = "WINDOW",
        bidNtceNo: String? = null,
        bidNtceOrd: String? = null,
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:10:00+09:00"),
        normalItemCount: Int = 1,
    ): Long {
        val succeededItemCount =
            when (status) {
                "PARTIALLY_PROCESSED" -> 1
                "PROCESSED" -> normalItemCount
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
                request_scope,
                raw_bid_ntce_no,
                raw_bid_ntce_ord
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
                ?,
                ?,
                ?
            )
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            processingJobId,
            requestKey,
            fetchedAt,
            itemCount,
            collectionRunId,
            requestScope,
            bidNtceNo,
            bidNtceOrd,
        ) ?: error("면허제한 원문 JSON 저장 테스트 데이터 id를 만들 수 없습니다.")
    }

    private fun insertLicenseLimitGroup(
        sourcePayloadId: Long,
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
        industryName: String = "업종-$bidNtceNo",
    ) {
        val groupId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_groups (
                        bid_notice_id,
                        source_payload_id,
                        group_no,
                        raw_bid_ntce_no,
                        raw_bid_ntce_ord
                    ) VALUES (?, ?, 1, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNoticeId,
                    sourcePayloadId,
                    bidNtceNo,
                    bidNtceOrd,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_requirements (
                group_id,
                source_payload_id,
                sequence_no,
                raw_license_name,
                parsed_license_name,
                mapping_status
            ) VALUES (?, ?, 1, ?, ?, 'UNMAPPED')
            """.trimIndent(),
            groupId,
            sourcePayloadId,
            industryName,
            industryName,
        )
    }

    private fun mapLicenseRequirementToActiveIndustry(
        sourcePayloadId: Long,
        industryName: String,
    ): String {
        val code =
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .take(12)
        val industryId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                    Long::class.java,
                    code,
                    industryName,
                ),
            )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_requirements
            SET required_industry_id = ?, parsed_license_code = ?, mapping_status = 'MATCHED_BY_CODE'
            WHERE source_payload_id = ? AND deleted_at IS NULL
            """.trimIndent(),
            industryId,
            code,
            sourcePayloadId,
        )
        return code
    }

    private fun insertIncompleteLicenseLimitGroup(
        sourcePayloadId: Long,
        bidNoticeId: Long,
        bidNtceNo: String,
        bidNtceOrd: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_groups (
                bid_notice_id, source_payload_id, group_no, raw_bid_ntce_no, raw_bid_ntce_ord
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
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:20:00+09:00"),
        pageNumber: Int? = null,
    ): Long {
        val requestKey = "participation-region-payload-$collectionRunId-$bidNtceNo-$bidNtceOrd-$status-${rowCount(
            "nara_source_payload_processing_jobs",
        ) + 1}"
        val pageNo =
            pageNumber ?: if (requestScope == "WINDOW") {
                (
                    jdbcTemplate.queryForObject(
                        """
                        SELECT coalesce(max(page_no),0) FROM nara_source_payload_processing_jobs WHERE collection_run_id=?
                        AND collection_operation='PARTICIPATION_REGION'
                        """.trimIndent(),
                        Int::class.java,
                        collectionRunId,
                    ) ?: 0
                ) + 1
            } else {
                null
            }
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
            fetchedAt,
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

    private fun currentParticipationRegionNames(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT raw_region_name
            FROM bid_notice_participation_region_current_items
            WHERE bid_notice_id = ?
            ORDER BY display_order
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun currentLicenseIndustryNames(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT industry_name
            FROM bid_notice_license_limit_current_industries
            WHERE bid_notice_id = ?
            ORDER BY display_order
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun activeLicenseIndexCodes(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT industry.code
            FROM bid_notice_industries notice_industry
            JOIN industries industry ON industry.id = notice_industry.industry_id
            WHERE notice_industry.bid_notice_id = ?
              AND notice_industry.source_type = 'LICENSE_LIMIT'
              AND notice_industry.deleted_at IS NULL
            ORDER BY industry.code
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun licensePublicationOutcome(bidNoticeId: Long): String? =
        jdbcTemplate
            .queryForList(
                "SELECT outcome FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                String::class.java,
                bidNoticeId,
            ).singleOrNull()

    private fun licensePublicationRunId(bidNoticeId: Long): Long? =
        jdbcTemplate
            .queryForList(
                "SELECT collection_run_id FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                Long::class.java,
                bidNoticeId,
            ).singleOrNull()

    private fun isIndustryRestricted(bidNoticeId: Long): Boolean =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT is_industry_restricted FROM bid_notices WHERE id = ?",
                Boolean::class.java,
                bidNoticeId,
            ),
        )

    private fun publicationOutcome(bidNoticeId: Long): String? =
        jdbcTemplate
            .queryForList(
                "SELECT outcome FROM bid_notice_participation_region_publications WHERE bid_notice_id = ?",
                String::class.java,
                bidNoticeId,
            ).singleOrNull()

    private fun publicationRunId(bidNoticeId: Long): Long? =
        jdbcTemplate
            .queryForList(
                "SELECT collection_run_id FROM bid_notice_participation_region_publications WHERE bid_notice_id = ?",
                Long::class.java,
                bidNoticeId,
            ).singleOrNull()

    private fun isLocalRestricted(bidNoticeId: Long): Boolean =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT is_local_restricted FROM bid_notices WHERE id = ?",
                Boolean::class.java,
                bidNoticeId,
            ),
        )

    private fun enrichmentRunId(
        bidNoticeId: Long,
        enrichmentType: String = "PARTICIPATION_REGION",
    ): Long? =
        jdbcTemplate
            .queryForList(
                """
                SELECT collection_run_id
                FROM bid_notice_enrichment_statuses
                WHERE bid_notice_id = ?
                  AND enrichment_type = ?
                  AND deleted_at IS NULL
                """.trimIndent(),
                Long::class.java,
                bidNoticeId,
                enrichmentType,
            ).singleOrNull()

    private fun enrichmentStatusOrNull(
        bidNoticeId: Long,
        enrichmentType: String,
    ): String? =
        jdbcTemplate
            .queryForList(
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
            ).singleOrNull()

    private fun enrichmentErrorMessage(
        bidNoticeId: Long,
        enrichmentType: String = "PARTICIPATION_REGION",
    ): String? =
        jdbcTemplate.queryForObject(
            """
            SELECT error_message
            FROM bid_notice_enrichment_statuses
            WHERE bid_notice_id = ?
              AND enrichment_type = ?
              AND deleted_at IS NULL
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
            enrichmentType,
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
        jdbcTemplate
            .queryForList(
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
            ).singleOrNull()

    private companion object {
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
    }
}
