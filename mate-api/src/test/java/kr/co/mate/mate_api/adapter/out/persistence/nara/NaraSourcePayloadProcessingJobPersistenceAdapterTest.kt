package kr.co.mate.mate_api.adapter.out.persistence.nara

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPreparationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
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
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["mate.nara.range-collection.enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraSourcePayloadProcessingJobPersistenceAdapterTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    // 복구 쿼리의 실제 DB 자료를 만들 때만 수집을 허용하고 비활성 정책은 별도 회귀에서 검증한다.
    @MockitoBean private lateinit var collectionAvailability: ManualCollectionAvailabilityPort

    @Autowired private lateinit var rangeCreate: NaraRangeCollectionCreateUseCase

    @Autowired private lateinit var rangePreview: NaraRangeCollectionPreviewUseCase

    @Autowired private lateinit var rangeQuery: NaraRangeCollectionQueryUseCase

    @Autowired private lateinit var rangePrepare: NaraRangeAttemptPreparationUseCase

    @Autowired private lateinit var rangeClaim: NaraRangeAttemptClaimUseCase

    @Autowired private lateinit var clock: Clock

    @Test
    fun `closed or expired bound rows are excluded before regular and exhausted limits even without cleanup`() {
        val bound = rangeBinding()
        val savedAt = bound.asOf.atOffset(ZoneOffset.UTC)
        val old =
            port
                .insertIfAbsent(
                    insertCommand().copy(
                        payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                        requestKey = "closed-bound-${UUID.randomUUID()}",
                        businessType = BidType.CONSTRUCTION,
                        collectionRunId = bound.runId,
                        collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                        queryType = NaraBidNoticeQueryType.REGISTERED_AT,
                        pageNo = 1,
                        savedAt = savedAt,
                    ),
                ).jobId
        val legacy =
            port
                .insertIfAbsent(
                    insertCommand().copy(
                        payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                        requestKey = "later-legacy-${UUID.randomUUID()}",
                        businessType = BidType.CONSTRUCTION,
                        queryType = NaraBidNoticeQueryType.REGISTERED_AT,
                        savedAt = savedAt.plusSeconds(1),
                    ),
                ).jobId
        // 실제 oldest-first 순서를 고정한다. bound raw 부재를 legacy 분류로 사용하지 않는 query다.
        jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET created_at=? WHERE id=?", savedAt.minusSeconds(1), old)
        jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET created_at=? WHERE id=?", savedAt, legacy)
        val active =
            NaraSourcePayloadJobRecoveryCandidateQuery(NaraSourcePayloadType.BID_NOTICE_LIST, savedAt, savedAt.minusSeconds(60), 3, 1)
        assertThat(port.findRecoveryCandidateIds(active)).containsExactly(old)
        val expired = active.copy(now = bound.currentLeaseExpiresAt!!.atOffset(ZoneOffset.UTC))
        assertThat(port.findRecoveryCandidateIds(expired)).containsExactly(legacy)
        jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET processing_attempt_count=3 WHERE id IN (?,?)", old, legacy)
        assertThat(port.findExhaustedRecoveryCandidateIds(expired)).containsExactly(legacy)
        // scheduler가 아직 실행되지 않아 실제 target/run은 RUNNING인 상태 그대로다.
        assertThat(
            jdbcTemplate.queryForObject("SELECT status FROM nara_range_collection_targets WHERE id=?", String::class.java, bound.targetId),
        ).isEqualTo("RUNNING")
        jdbcTemplate.update("UPDATE nara_range_collection_targets SET status='NEEDS_REVIEW' WHERE id=?", bound.targetId)
        assertThat(port.findExhaustedRecoveryCandidateIds(active)).containsExactly(legacy)
        jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET processing_attempt_count=0 WHERE id IN (?,?)", old, legacy)
        assertThat(port.findRecoveryCandidateIds(active)).containsExactly(legacy)
    }

    private fun rangeBinding(): NaraRangeAttemptResult {
        val end = clock.instant().truncatedTo(ChronoUnit.MINUTES).minusSeconds(60)
        val group = NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
        val selection = NaraRangeSelection(end.minusSeconds(60), end, setOf(group))
        val preview = rangePreview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.FORCE, 100))
        val request =
            rangeCreate.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.FORCE,
                    100,
                    "candidate query regression",
                    true,
                    NaraRangePreviewConfirmation(preview.previewedAt, preview.plan.stateFingerprint),
                    "candidate-test",
                ),
            )
        val target =
            rangeQuery
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
        val prepared = rangePrepare.prepare(NaraRangeAttemptPrepareCommand(target.targetId))
        return rangeClaim.claim(
            NaraRangeAttemptClaimCommand(request.requestId, target.targetId, prepared.attemptId, prepared.dagRunId, UUID.randomUUID()),
        )
    }

    @Autowired
    private lateinit var port: NaraSourcePayloadProcessingJobPort

    @Autowired
    private lateinit var readinessPort: NaraSourcePayloadJobReadinessPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("같은 requestKey로 다시 접수하면 처음 만든 Job을 중복 결과로 반환한다")
    fun insertIfAbsent_sameRequestKey_returnsExistingJob() {
        val command = insertCommand()

        val created = port.insertIfAbsent(command)
        val duplicate = port.insertIfAbsent(command.copy(itemCount = 99))

        assertThat(created.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.jobId).isEqualTo(created.jobId)
        assertThat(duplicate.itemCount).isEqualTo(command.itemCount)
        assertThat(jobCount(command.requestKey)).isEqualTo(1)
    }

    @Test
    @DisplayName("공고 목록 Job의 업무 유형은 저장·중복 조회·선점 결과에 동일하게 보존된다")
    fun insertAndClaim_bidNoticeListJob_roundTripsBusinessType() {
        val now = OffsetDateTime.parse("2026-08-06T10:00:00+09:00")
        val command =
            NaraSourcePayloadJobInsertCommand(
                payloadType = NaraSourcePayloadType.BID_NOTICE_LIST,
                requestKey = "goods-business-round-trip",
                collectionRunId = null,
                collectionOperation = null,
                queryType = NaraBidNoticeQueryType.REGISTERED_AT,
                pageNo = 1,
                itemCount = 0,
                savedAt = now,
                businessType = BidType.GOODS,
            )

        val created = port.insertIfAbsent(command)
        val duplicate = port.findByRequestKeyIncludingDeleted(command.requestKey)
        val claimed = port.claim(claimCommand(created.jobId, UUID.randomUUID(), now.plusSeconds(1)))

        assertThat(created.businessType).isEqualTo(BidType.GOODS)
        assertThat(duplicate?.businessType).isEqualTo(BidType.GOODS)
        assertThat(claimed?.businessType).isEqualTo(BidType.GOODS)
    }

    @Test
    @DisplayName("삭제된 Job도 requestKey 충돌 대상으로 조회해 삭제 시각을 반환한다")
    fun insertIfAbsent_softDeletedJob_returnsDeletedDuplicate() {
        val command = insertCommand()
        val created = port.insertIfAbsent(command)
        val deletedAt = command.savedAt.plusMinutes(1)
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = ? WHERE id = ?",
            deletedAt,
            created.jobId,
        )

        val duplicate = port.insertIfAbsent(command)

        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.jobId).isEqualTo(created.jobId)
        assertThat(duplicate.deletedAt).isEqualTo(deletedAt)
        assertThat(jobCount(command.requestKey)).isEqualTo(1)
    }

    @Test
    @DisplayName("requestKey 조회는 활성 Job과 삭제된 Job을 모두 기존 중복 결과로 반환한다")
    fun findByRequestKeyIncludingDeleted_returnsActiveAndDeletedJobs() {
        val activeCommand = insertCommand()
        val deletedCommand = insertCommand()
        val active = port.insertIfAbsent(activeCommand)
        val deleted = port.insertIfAbsent(deletedCommand)
        val deletedAt = deletedCommand.savedAt.plusMinutes(1)
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = ? WHERE id = ?",
            deletedAt,
            deleted.jobId,
        )

        val foundActive = port.findByRequestKeyIncludingDeleted(activeCommand.requestKey)
        val foundDeleted = port.findByRequestKeyIncludingDeleted(deletedCommand.requestKey)

        assertThat(foundActive?.jobId).isEqualTo(active.jobId)
        assertThat(foundActive?.duplicate).isTrue()
        assertThat(foundActive?.deletedAt).isNull()
        assertThat(foundDeleted?.jobId).isEqualTo(deleted.jobId)
        assertThat(foundDeleted?.duplicate).isTrue()
        assertThat(foundDeleted?.deletedAt).isEqualTo(deletedAt)
        assertThat(port.findByRequestKeyIncludingDeleted("missing-request-key")).isNull()
    }

    @Test
    @DisplayName("수집 실행의 활성 Job을 처리 상태별로 집계하고 삭제된 Job은 제외한다")
    fun findReadiness_groupsActiveJobsByStatus() {
        val collectionRunId = insertCollectionRun("readiness-main")
        val otherRunId = insertCollectionRun("readiness-other")
        insertReadinessJob(collectionRunId, NaraSourcePayloadJobStatus.RECEIVED)
        insertReadinessJob(collectionRunId, NaraSourcePayloadJobStatus.PROCESSING)
        insertReadinessJob(collectionRunId, NaraSourcePayloadJobStatus.RETRY_WAIT)
        insertReadinessJob(collectionRunId, NaraSourcePayloadJobStatus.PROCESSED, itemCount = 2, succeededItemCount = 2)
        insertReadinessJob(
            collectionRunId,
            NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
            itemCount = 2,
            succeededItemCount = 1,
            failedItemCount = 1,
        )
        insertReadinessJob(
            collectionRunId,
            NaraSourcePayloadJobStatus.FAILED,
            itemCount = 2,
            failedItemCount = 2,
        )
        insertReadinessJob(collectionRunId, NaraSourcePayloadJobStatus.PROCESSED, deleted = true)
        insertReadinessJob(otherRunId, NaraSourcePayloadJobStatus.PROCESSED)
        insertReadinessJob(
            collectionRunId,
            NaraSourcePayloadJobStatus.PROCESSED,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
        )

        val result =
            readinessPort.findReadiness(
                NaraSourcePayloadJobReadinessQuery(
                    collectionRunId = collectionRunId,
                    collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                ),
            )

        assertThat(result.totalCount).isEqualTo(6)
        assertThat(result.pendingCount).isEqualTo(3)
        assertThat(result.processedCount).isEqualTo(1)
        assertThat(result.partiallyProcessedCount).isEqualTo(1)
        assertThat(result.failedCount).isEqualTo(1)
        assertThat(result.terminalCount).isEqualTo(3)
        assertThat(result.itemCount).isEqualTo(6)
        assertThat(result.failedItemCount).isEqualTo(3)
    }

    @Test
    @DisplayName("해당 수집 실행과 작업에 활성 Job이 없으면 모든 집계값은 0이다")
    fun findReadiness_withoutMatchingJob_returnsZeroAggregate() {
        val collectionRunId = insertCollectionRun("readiness-empty")
        insertReadinessJob(
            collectionRunId,
            NaraSourcePayloadJobStatus.PROCESSED,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
        )

        val result =
            readinessPort.findReadiness(
                NaraSourcePayloadJobReadinessQuery(
                    collectionRunId = collectionRunId,
                    collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
                ),
            )

        assertThat(result.totalCount).isZero()
        assertThat(result.pendingCount).isZero()
        assertThat(result.processedCount).isZero()
        assertThat(result.partiallyProcessedCount).isZero()
        assertThat(result.failedCount).isZero()
        assertThat(result.terminalCount).isZero()
        assertThat(result.itemCount).isZero()
        assertThat(result.failedItemCount).isZero()
    }

    @Test
    @DisplayName("같은 Job을 두 worker가 동시에 선점해도 한 worker만 token을 얻는다")
    fun claim_sameJobConcurrently_onlyOneWorkerSucceeds() {
        val jobId = insertJob(status = NaraSourcePayloadJobStatus.RECEIVED)
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                (1..2).map {
                    executor.submit(
                        Callable {
                            start.await(5, TimeUnit.SECONDS)
                            port.claim(claimCommand(jobId, UUID.randomUUID(), now))
                        },
                    )
                }
            start.countDown()

            val claims = futures.map { it.get(5, TimeUnit.SECONDS) }.filterNotNull()
            val row = findJob(jobId)

            assertThat(claims).hasSize(1)
            assertThat(row["status"]).isEqualTo(NaraSourcePayloadJobStatus.PROCESSING.name)
            assertThat(row["processing_token"]).isEqualTo(claims.single().processingToken)
            assertThat(row["processing_attempt_count"]).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    @DisplayName("복구 후보는 처리 가능한 시각과 남은 시도 횟수를 모두 만족해야 한다")
    fun findRecoveryCandidateIds_filtersTimeAndAttemptCount() {
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val receivedId = insertJob(status = NaraSourcePayloadJobStatus.RECEIVED)
        val retryDueId = insertJob(status = NaraSourcePayloadJobStatus.RETRY_WAIT, nextRetryAt = now.minusSeconds(1), attempts = 1)
        val staleId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(6),
                attempts = 2,
            )
        insertJob(status = NaraSourcePayloadJobStatus.RETRY_WAIT, nextRetryAt = now.plusSeconds(1), attempts = 1)
        insertJob(
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingToken = UUID.randomUUID(),
            processingStartedAt = now.minusMinutes(4),
            attempts = 1,
        )
        insertJob(status = NaraSourcePayloadJobStatus.RECEIVED, attempts = 3)
        insertJob(status = NaraSourcePayloadJobStatus.PROCESSED)

        val candidates = port.findRecoveryCandidateIds(recoveryQuery(now, limit = 100))

        assertThat(candidates).containsExactly(receivedId, retryDueId, staleId)
    }

    @Test
    @DisplayName("세 번 처리한 stale Job은 네 번째 선점되지 않고 FAILED로 정리된다")
    fun claim_exhaustedStaleJob_isRejectedAndMarkedFailed() {
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val jobId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(6),
                attempts = 3,
            )
        val activeProcessingJobId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(4),
                attempts = 3,
            )

        val claim = port.claim(claimCommand(jobId, UUID.randomUUID(), now))
        val command =
            NaraSourcePayloadJobExhaustedFailureCommand(
                jobId = jobId,
                payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
                now = now,
                staleStartedBefore = now.minusMinutes(5),
                maxProcessingAttempts = 3,
                errorMessage = "최대 처리 횟수를 모두 사용했습니다.",
            )
        val exhaustedIds = port.findExhaustedRecoveryCandidateIds(recoveryQuery(now, limit = 100))
        val locked = port.findExhaustedRecoveryCandidateForUpdate(command)
        val failed = port.markExhaustedRecoveryCandidateFailed(command)
        val row = findJob(jobId)

        assertThat(claim).isNull()
        assertThat(exhaustedIds).contains(jobId)
        assertThat(locked?.jobId).isEqualTo(jobId)
        assertThat(failed).isTrue()
        assertThat(row["status"]).isEqualTo(NaraSourcePayloadJobStatus.FAILED.name)
        assertThat(row["processing_attempt_count"]).isEqualTo(3)
        assertThat(row["processing_token"]).isNull()
        assertThat(row["processing_started_at"]).isNull()
        assertThat(findJob(activeProcessingJobId)["status"]).isEqualTo(NaraSourcePayloadJobStatus.PROCESSING.name)
    }

    @Test
    @DisplayName("stale Job을 새 token으로 선점하면 이전 token은 상태를 변경하지 못한다")
    fun claim_staleJobWithNewToken_rejectsPreviousOwnerChanges() {
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val previousToken = UUID.randomUUID()
        val currentToken = UUID.randomUUID()
        val jobId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = previousToken,
                processingStartedAt = now.minusMinutes(6),
                attempts = 1,
            )

        val claim = port.claim(claimCommand(jobId, currentToken, now))
        val previousClaim = port.findClaimForUpdate(jobId, previousToken)
        val currentClaim = port.findClaimForUpdate(jobId, currentToken)
        val previousCompleted = port.complete(completeCommand(jobId, previousToken, now))
        val previousRetryWait =
            port.markRetryWait(
                NaraSourcePayloadJobMarkRetryWaitCommand(
                    jobId = jobId,
                    processingToken = previousToken,
                    errorMessage = "늦게 도착한 이전 worker",
                    nextRetryAt = now.plusMinutes(1),
                    updatedAt = now,
                ),
            )
        val currentCompleted = port.complete(completeCommand(jobId, currentToken, now))

        assertThat(claim?.processingToken).isEqualTo(currentToken)
        assertThat(claim?.processingAttemptCount).isEqualTo(2)
        assertThat(previousClaim).isNull()
        assertThat(currentClaim?.processingToken).isEqualTo(currentToken)
        assertThat(previousCompleted).isFalse()
        assertThat(previousRetryWait).isFalse()
        assertThat(currentCompleted).isTrue()
        assertThat(findJob(jobId)["status"]).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED.name)
    }

    @Test
    @DisplayName("재시도 시각과 stale 시작 시각이 현재 기준과 정확히 같으면 선점할 수 있다")
    fun claim_atRecoveryBoundaries_acceptsExactDueTimes() {
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val retryJobId = insertJob(status = NaraSourcePayloadJobStatus.RETRY_WAIT, nextRetryAt = now, attempts = 1)
        val staleJobId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(5),
                attempts = 1,
            )

        val retryClaim = port.claim(claimCommand(retryJobId, UUID.randomUUID(), now))
        val staleClaim = port.claim(claimCommand(staleJobId, UUID.randomUUID(), now))

        assertThat(retryClaim).isNotNull
        assertThat(staleClaim).isNotNull
    }

    @Test
    @DisplayName("비terminal 상태를 완료하려 하면 DB 상태를 변경하지 않고 거부한다")
    fun complete_nonTerminalStatus_throwsDomainError() {
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val token = UUID.randomUUID()
        val jobId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = token,
                processingStartedAt = now,
                attempts = 1,
            )

        assertThatThrownBy {
            port.complete(
                completeCommand(jobId, token, now).copy(status = NaraSourcePayloadJobStatus.RECEIVED),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(findJob(jobId)["status"]).isEqualTo(NaraSourcePayloadJobStatus.PROCESSING.name)
    }

    @Test
    @DisplayName("재시도 오류 메시지는 DB 허용 길이인 1000자로 잘라 저장한다")
    fun markRetryWait_longErrorMessage_isTruncated() {
        val now = OffsetDateTime.parse("2026-07-13T10:00:00+09:00")
        val token = UUID.randomUUID()
        val jobId =
            insertJob(
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingToken = token,
                processingStartedAt = now,
                attempts = 1,
            )
        val updated =
            port.markRetryWait(
                NaraSourcePayloadJobMarkRetryWaitCommand(
                    jobId = jobId,
                    processingToken = token,
                    errorMessage = "x".repeat(1200),
                    nextRetryAt = now.plusMinutes(1),
                    updatedAt = now,
                ),
            )

        assertThat(updated).isTrue
        assertThat(findJob(jobId)["error_message"]).isEqualTo("x".repeat(1000))
    }

    @Test
    @DisplayName("같은 requestKey를 동시에 저장해도 Job은 하나만 생성된다")
    fun insertIfAbsent_sameRequestKeyConcurrently_createsOneJob() {
        val command = insertCommand()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                (1..2).map {
                    executor.submit(
                        Callable {
                            start.await(5, TimeUnit.SECONDS)
                            port.insertIfAbsent(command)
                        },
                    )
                }
            start.countDown()

            val results = futures.map { it.get(5, TimeUnit.SECONDS) }

            assertThat(results.count { !it.duplicate }).isEqualTo(1)
            assertThat(results.count { it.duplicate }).isEqualTo(1)
            assertThat(jobCount(command.requestKey)).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun claimCommand(
        jobId: Long,
        token: UUID,
        now: OffsetDateTime,
    ): NaraSourcePayloadJobClaimCommand =
        NaraSourcePayloadJobClaimCommand(
            jobId = jobId,
            processingToken = token,
            claimedAt = now,
            staleStartedBefore = now.minusMinutes(5),
            maxProcessingAttempts = 3,
        )

    private fun insertCommand(): NaraSourcePayloadJobInsertCommand =
        NaraSourcePayloadJobInsertCommand(
            payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
            requestKey = "job-${UUID.randomUUID()}",
            collectionRunId = null,
            collectionOperation = null,
            pageNo = 1,
            itemCount = 2,
            savedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
        )

    private fun recoveryQuery(
        now: OffsetDateTime,
        limit: Int,
    ): NaraSourcePayloadJobRecoveryCandidateQuery =
        NaraSourcePayloadJobRecoveryCandidateQuery(
            payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
            now = now,
            staleStartedBefore = now.minusMinutes(5),
            maxProcessingAttempts = 3,
            limit = limit,
        )

    private fun completeCommand(
        jobId: Long,
        token: UUID,
        now: OffsetDateTime,
    ): NaraSourcePayloadJobCompleteCommand =
        NaraSourcePayloadJobCompleteCommand(
            jobId = jobId,
            processingToken = token,
            status = NaraSourcePayloadJobStatus.PROCESSED,
            itemCount = 0,
            succeededItemCount = 0,
            failedItemCount = 0,
            excludedItemCount = 0,
            completedAt = now,
        )

    private fun insertJob(
        status: NaraSourcePayloadJobStatus,
        processingToken: UUID? = null,
        processingStartedAt: OffsetDateTime? = null,
        nextRetryAt: OffsetDateTime? = null,
        attempts: Int = 0,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                status,
                processing_token,
                processing_started_at,
                processing_attempt_count,
                next_retry_at
            ) VALUES ('PARTICIPATION_REGION', ?, ?, ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "job-${UUID.randomUUID()}",
            status.name,
            processingToken,
            processingStartedAt,
            attempts,
            nextRetryAt,
        ) ?: error("원문 처리 Job 테스트 데이터를 저장할 수 없습니다.")

    private fun findJob(jobId: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM nara_source_payload_processing_jobs WHERE id = ?",
            jobId,
        )

    private fun insertCollectionRun(key: String): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key,
                collection_mode,
                window_start,
                window_end,
                status
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            key,
            OffsetDateTime.parse("2026-07-13T09:00:00+09:00"),
            OffsetDateTime.parse("2026-07-13T09:29:59+09:00"),
        ) ?: error("수집 실행 테스트 데이터를 저장할 수 없습니다.")

    private fun insertReadinessJob(
        collectionRunId: Long,
        status: NaraSourcePayloadJobStatus,
        itemCount: Int = 0,
        succeededItemCount: Int = 0,
        failedItemCount: Int = 0,
        deleted: Boolean = false,
        operation: NaraCollectionRunOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
    ) {
        val processing = status == NaraSourcePayloadJobStatus.PROCESSING
        val retryWait = status == NaraSourcePayloadJobStatus.RETRY_WAIT
        jdbcTemplate.update(
            """
            INSERT INTO nara_source_payload_processing_jobs (
                payload_type,
                request_key,
                collection_run_id,
                collection_operation,
                status,
                processing_token,
                processing_started_at,
                processing_attempt_count,
                next_retry_at,
                item_count,
                succeeded_item_count,
                failed_item_count,
                deleted_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            operation.name,
            "readiness-${UUID.randomUUID()}",
            collectionRunId,
            operation.name,
            status.name,
            if (processing) UUID.randomUUID() else null,
            if (processing) OffsetDateTime.parse("2026-07-13T09:50:00+09:00") else null,
            if (processing || retryWait) 1 else 0,
            if (retryWait) OffsetDateTime.parse("2026-07-13T10:01:00+09:00") else null,
            itemCount,
            succeededItemCount,
            failedItemCount,
            if (deleted) OffsetDateTime.parse("2026-07-13T10:00:00+09:00") else null,
        )
    }

    private fun jobCount(requestKey: String): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM nara_source_payload_processing_jobs WHERE request_key = ?",
                Int::class.java,
                requestKey,
            ),
        )
}
