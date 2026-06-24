package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadClaimCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadRecoveryCandidateQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadFailureResolutionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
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
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("local")
@Import(TestcontainersConfiguration::class)
class SourcePayloadProcessingPersistenceAdapterTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var repository: SourcePayloadProcessingPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("recovery 후보는 RECEIVED, due RETRY_WAIT, stale PROCESSING만 조회한다")
    fun findRecoveryCandidateIds_filtersByStatusAndTime() {
        val now = OffsetDateTime.parse("2026-06-24T09:00:00+09:00")
        val receivedId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)
        val retryDueId = insertSourcePayload(status = SourcePayloadStatus.RETRY_WAIT, nextRetryAt = now.minusSeconds(1))
        val staleProcessingId =
            insertSourcePayload(
                status = SourcePayloadStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(10),
            )
        insertSourcePayload(status = SourcePayloadStatus.RETRY_WAIT, nextRetryAt = now.plusSeconds(1))
        insertSourcePayload(
            status = SourcePayloadStatus.PROCESSING,
            processingToken = UUID.randomUUID(),
            processingStartedAt = now.minusMinutes(1),
        )
        insertSourcePayload(status = SourcePayloadStatus.PROCESSED)
        insertSourcePayload(status = SourcePayloadStatus.PROCESSED_WITH_ERRORS)
        insertSourcePayload(status = SourcePayloadStatus.FAILED)
        insertSourcePayload(status = SourcePayloadStatus.RECEIVED, deletedAt = now)

        val candidates =
            repository.findRecoveryCandidateIds(
                SourcePayloadRecoveryCandidateQuery(
                    now = now,
                    staleStartedBefore = now.minusMinutes(5),
                    limit = 100,
                ),
            )

        assertThat(candidates).containsExactly(receivedId, retryDueId, staleProcessingId)
    }

    @Test
    @DisplayName("recovery 후보 조회는 limit 만큼만 반환한다")
    fun findRecoveryCandidateIds_appliesLimit() {
        val now = OffsetDateTime.parse("2026-06-24T09:00:00+09:00")
        val firstId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)
        val secondId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)
        insertSourcePayload(status = SourcePayloadStatus.RECEIVED)

        val candidates =
            repository.findRecoveryCandidateIds(
                SourcePayloadRecoveryCandidateQuery(
                    now = now,
                    staleStartedBefore = now.minusMinutes(5),
                    limit = 2,
                ),
            )

        assertThat(candidates).containsExactly(firstId, secondId)
    }

    @Test
    @DisplayName("RECEIVED payload를 claim하면 PROCESSING 상태와 token이 저장된다")
    fun claim_receivedPayload_updatesProcessingStateAndReturnsClaim() {
        val sourcePayloadId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)
        val token = UUID.randomUUID()
        val claimedAt = OffsetDateTime.parse("2026-06-24T09:00:00+09:00")

        val claim = repository.claim(claimCommand(sourcePayloadId, token, claimedAt))

        val row = findSourcePayload(sourcePayloadId)
        assertThat(claim).isNotNull
        assertThat(claim?.id).isEqualTo(sourcePayloadId)
        assertThat(claim?.processingToken).isEqualTo(token)
        assertThat(claim?.status).isEqualTo(SourcePayloadStatus.PROCESSING)
        assertThat(claim?.processingAttemptCount).isEqualTo(1)
        assertThat(claim?.processingStartedAt).isEqualTo(claimedAt)
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.PROCESSING.name)
        assertThat(row["processing_token"]).isEqualTo(token)
        assertThat(row["processing_started_at"].toInstant()).isEqualTo(claimedAt.toInstant())
        assertThat(row["processing_attempt_count"]).isEqualTo(1)
        assertThat(row["next_retry_at"]).isNull()
    }

    @Test
    @DisplayName("동일 payload를 두 worker가 claim해도 하나만 성공한다")
    fun claim_samePayloadConcurrently_onlyOneWorkerSucceeds() {
        val sourcePayloadId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)
        val claimedAt = OffsetDateTime.parse("2026-06-24T09:00:00+09:00")
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val tasks =
                (1..2).map {
                    Callable {
                        start.await(5, TimeUnit.SECONDS)
                        repository.claim(claimCommand(sourcePayloadId, UUID.randomUUID(), claimedAt))
                    }
                }
            val futures = tasks.map(executor::submit)

            start.countDown()

            val claims = futures.map { it.get(5, TimeUnit.SECONDS) }.filterNotNull()
            val row = findSourcePayload(sourcePayloadId)

            assertThat(claims).hasSize(1)
            assertThat(row["status"]).isEqualTo(SourcePayloadStatus.PROCESSING.name)
            assertThat(row["processing_token"]).isEqualTo(claims.single().processingToken)
            assertThat(row["processing_attempt_count"]).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    @DisplayName("due RETRY_WAIT와 stale PROCESSING만 claim 대상이 된다")
    fun claim_retryAndProcessingRows_respectsDueAndStaleConditions() {
        val now = OffsetDateTime.parse("2026-06-24T09:00:00+09:00")
        val dueRetryId = insertSourcePayload(status = SourcePayloadStatus.RETRY_WAIT, nextRetryAt = now.minusSeconds(1))
        val futureRetryId = insertSourcePayload(status = SourcePayloadStatus.RETRY_WAIT, nextRetryAt = now.plusSeconds(1))
        val staleProcessingId =
            insertSourcePayload(
                status = SourcePayloadStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(10),
            )
        val freshProcessingId =
            insertSourcePayload(
                status = SourcePayloadStatus.PROCESSING,
                processingToken = UUID.randomUUID(),
                processingStartedAt = now.minusMinutes(1),
            )

        val dueRetryClaim = repository.claim(claimCommand(dueRetryId, UUID.randomUUID(), now))
        val futureRetryClaim = repository.claim(claimCommand(futureRetryId, UUID.randomUUID(), now))
        val staleProcessingClaim = repository.claim(claimCommand(staleProcessingId, UUID.randomUUID(), now))
        val freshProcessingClaim = repository.claim(claimCommand(freshProcessingId, UUID.randomUUID(), now))

        assertThat(dueRetryClaim?.id).isEqualTo(dueRetryId)
        assertThat(futureRetryClaim).isNull()
        assertThat(staleProcessingClaim?.id).isEqualTo(staleProcessingId)
        assertThat(staleProcessingClaim?.processingAttemptCount).isEqualTo(1)
        assertThat(freshProcessingClaim).isNull()
    }

    @Test
    @DisplayName("현재 processing token만 findClaimForUpdate로 조회할 수 있다")
    fun findClaimForUpdate_currentToken_returnsClaimAndWrongTokenReturnsNull() {
        val processingToken = UUID.randomUUID()
        val sourcePayloadId =
            insertSourcePayload(
                status = SourcePayloadStatus.PROCESSING,
                processingToken = processingToken,
                processingStartedAt = OffsetDateTime.parse("2026-06-24T09:00:00+09:00"),
            )

        val claim = repository.findClaimForUpdate(sourcePayloadId, processingToken)
        val wrongTokenClaim = repository.findClaimForUpdate(sourcePayloadId, UUID.randomUUID())

        assertThat(claim?.id).isEqualTo(sourcePayloadId)
        assertThat(claim?.processingToken).isEqualTo(processingToken)
        assertThat(wrongTokenClaim).isNull()
    }

    @Test
    @DisplayName("완료 또는 soft-delete row는 token이 있어도 findClaimForUpdate 대상이 아니다")
    fun findClaimForUpdate_completedOrDeletedRows_returnsNull() {
        val token = UUID.randomUUID()
        val processedId =
            insertSourcePayload(
                status = SourcePayloadStatus.PROCESSED,
                processingToken = token,
                processingStartedAt = OffsetDateTime.parse("2026-06-24T09:00:00+09:00"),
            )
        val deletedProcessingId =
            insertSourcePayload(
                status = SourcePayloadStatus.PROCESSING,
                processingToken = token,
                processingStartedAt = OffsetDateTime.parse("2026-06-24T09:00:00+09:00"),
                deletedAt = OffsetDateTime.parse("2026-06-24T10:00:00+09:00"),
            )

        assertThat(repository.findClaimForUpdate(processedId, token)).isNull()
        assertThat(repository.findClaimForUpdate(deletedProcessingId, token)).isNull()
    }

    @Test
    @DisplayName("item 실패 기록은 raw JSONB와 오류 정보를 저장한다")
    fun saveFailures_newFailure_persistsRawJsonAndErrorFields() {
        val sourcePayloadId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)

        repository.saveFailures(
            listOf(
                failureCommand(
                    sourcePayloadId = sourcePayloadId,
                    itemIndex = 1,
                    sourceItemKey = "20260624-001:00",
                    errorCode = "MISSING_BID_NOTICE_ORDER",
                    errorField = "bidNtceOrd",
                    errorMessage = "공고차수 bidNtceOrd가 없습니다.",
                    rawItemJson = """{"bidNtceNo":"20260624-001","bidNtceNm":"차수 누락 공고"}""",
                ),
            ),
        )

        val failure = findFailure(sourcePayloadId, itemIndex = 1)
        assertThat(failure["source_item_key"]).isEqualTo("20260624-001:00")
        assertThat(failure["error_code"]).isEqualTo("MISSING_BID_NOTICE_ORDER")
        assertThat(failure["error_field"]).isEqualTo("bidNtceOrd")
        assertThat(failure["error_message"]).isEqualTo("공고차수 bidNtceOrd가 없습니다.")
        assertThat(failure["raw_item_json"].toString()).contains("20260624-001")
        assertThat(failure["resolution_status"]).isEqualTo(SourcePayloadFailureResolutionStatus.OPEN.name)
        assertThat(failure["resolved_at"]).isNull()
    }

    @Test
    @DisplayName("같은 sourcePayloadId와 itemIndex 저장은 기존 실패 기록을 update한다")
    fun saveFailures_sameSourcePayloadAndItemIndex_updatesExistingFailure() {
        val sourcePayloadId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)
        repository.saveFailures(
            listOf(
                failureCommand(
                    sourcePayloadId = sourcePayloadId,
                    itemIndex = 2,
                    sourceItemKey = "OLD:00",
                    errorCode = "OLD_ERROR",
                    errorField = "oldField",
                    errorMessage = "old message",
                    rawItemJson = """{"old":true}""",
                ),
            ),
        )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_source_payload_failures
            SET resolution_status = ?, resolved_at = ?
            WHERE source_payload_id = ? AND item_index = ?
            """.trimIndent(),
            SourcePayloadFailureResolutionStatus.RESOLVED.name,
            OffsetDateTime.parse("2026-06-24T10:00:00+09:00"),
            sourcePayloadId,
            2,
        )

        repository.saveFailures(
            listOf(
                failureCommand(
                    sourcePayloadId = sourcePayloadId,
                    itemIndex = 2,
                    sourceItemKey = "NEW:01",
                    errorCode = "INVALID_NUMBER",
                    errorField = "asignBdgtAmt",
                    errorMessage = "숫자 형식이 올바르지 않습니다.",
                    rawItemJson = """{"asignBdgtAmt":"bad"}""",
                ),
            ),
        )

        val failure = findFailure(sourcePayloadId, itemIndex = 2)
        assertThat(countFailures(sourcePayloadId)).isEqualTo(1)
        assertThat(failure["source_item_key"]).isEqualTo("NEW:01")
        assertThat(failure["error_code"]).isEqualTo("INVALID_NUMBER")
        assertThat(failure["error_field"]).isEqualTo("asignBdgtAmt")
        assertThat(failure["error_message"]).isEqualTo("숫자 형식이 올바르지 않습니다.")
        assertThat(failure["raw_item_json"].toString()).contains("asignBdgtAmt")
        assertThat(failure["resolution_status"]).isEqualTo(SourcePayloadFailureResolutionStatus.OPEN.name)
        assertThat(failure["resolved_at"]).isNull()
    }

    @Test
    @DisplayName("failure table FK와 itemIndex check constraint가 동작한다")
    fun saveFailures_invalidParentOrItemIndex_throwsDataAccessException() {
        assertThatThrownBy {
            repository.saveFailures(
                listOf(
                    failureCommand(
                        sourcePayloadId = 999_999L,
                        itemIndex = 0,
                        sourceItemKey = "missing:00",
                        errorCode = "MISSING_PARENT",
                        errorField = null,
                        errorMessage = "parent missing",
                        rawItemJson = """{"missing":true}""",
                    ),
                ),
            )
        }.isInstanceOf(DataAccessException::class.java)

        val sourcePayloadId = insertSourcePayload(status = SourcePayloadStatus.RECEIVED)

        assertThatThrownBy {
            repository.saveFailures(
                listOf(
                    failureCommand(
                        sourcePayloadId = sourcePayloadId,
                        itemIndex = -1,
                        sourceItemKey = "negative:00",
                        errorCode = "NEGATIVE_INDEX",
                        errorField = null,
                        errorMessage = "negative index",
                        rawItemJson = """{"negative":true}""",
                    ),
                ),
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    private fun insertSourcePayload(
        status: SourcePayloadStatus,
        nextRetryAt: OffsetDateTime? = null,
        processingToken: UUID? = null,
        processingStartedAt: OffsetDateTime? = null,
        deletedAt: OffsetDateTime? = null,
    ): Long =
        requireNotNull(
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
                    processing_token,
                    processing_started_at,
                    next_retry_at,
                    succeeded_item_count,
                    failed_item_count,
                    deleted_at
                ) VALUES (
                    ?,
                    ?,
                    ?,
                    ?,
                    CAST(? AS jsonb),
                    CAST(? AS jsonb),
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
                "NARA",
                NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK.name,
                SourceCollectionMode.INCREMENTAL.name,
                "request-key-${System.nanoTime()}",
                """{"pageNo":1}""",
                """{"response":{"body":{"items":{"item":[]}}}}""",
                OffsetDateTime.parse("2026-06-24T08:00:00+09:00"),
                status.name,
                0,
                processingToken,
                processingStartedAt,
                nextRetryAt,
                if (status in COMPLETED_STATUSES) 0 else null,
                if (status in COMPLETED_STATUSES) 0 else null,
                deletedAt,
            ),
        )

    private fun claimCommand(
        sourcePayloadId: Long,
        processingToken: UUID,
        claimedAt: OffsetDateTime,
    ): SourcePayloadClaimCommand =
        SourcePayloadClaimCommand(
            sourcePayloadId = sourcePayloadId,
            processingToken = processingToken,
            claimedAt = claimedAt,
            staleStartedBefore = claimedAt.minusMinutes(5),
        )

    private fun failureCommand(
        sourcePayloadId: Long,
        itemIndex: Int,
        sourceItemKey: String?,
        errorCode: String,
        errorField: String?,
        errorMessage: String,
        rawItemJson: String,
    ): SourcePayloadFailureSaveCommand =
        SourcePayloadFailureSaveCommand(
            sourcePayloadId = sourcePayloadId,
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            errorCode = errorCode,
            errorField = errorField,
            errorMessage = errorMessage,
            rawItemJson = rawItemJson(rawItemJson),
        )

    private fun rawItemJson(json: String): JsonNode = jsonMapper.readTree(json)

    private fun findSourcePayload(sourcePayloadId: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap("SELECT * FROM bid_notice_source_payloads WHERE id = ?", sourcePayloadId)

    private fun findFailure(
        sourcePayloadId: Long,
        itemIndex: Int,
    ): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_source_payload_failures WHERE source_payload_id = ? AND item_index = ?",
            sourcePayloadId,
            itemIndex,
        )

    private fun countFailures(sourcePayloadId: Long): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payload_failures WHERE source_payload_id = ?",
            Int::class.java,
            sourcePayloadId,
        ) ?: 0

    private fun Any?.toInstant() =
        when (this) {
            is OffsetDateTime -> toInstant()
            is Timestamp -> toInstant()
            else -> error("지원하지 않는 timestamp 값입니다. value=$this")
        }

    private companion object {
        private val COMPLETED_STATUSES = setOf(SourcePayloadStatus.PROCESSED, SourcePayloadStatus.PROCESSED_WITH_ERRORS)
    }
}
