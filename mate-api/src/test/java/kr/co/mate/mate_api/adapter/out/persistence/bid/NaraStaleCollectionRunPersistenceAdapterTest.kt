package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunOperation
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunPort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.OffsetDateTime
import java.time.ZoneOffset

@SpringBootTest
@ActiveProfiles("test")
@Import(NaraStaleCollectionRunPersistenceAdapter::class, TestcontainersConfiguration::class)
class NaraStaleCollectionRunPersistenceAdapterTest {
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var port: NaraStaleCollectionRunPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
    }

    @DisplayName("기준 시각보다 먼저 만든 삭제되지 않은 실행의 대기·진행 중 작업만 찾는다")
    @Test
    fun findOpenOperations_returnsOnlyOpenOperationsOfOldRuns() {
        val oldRun = insertRun("old", CUTOFF.minusHours(1))
        insertOperation(oldRun, "BID_NOTICE_LIST", "COMPLETED")
        insertOperation(oldRun, "LICENSE_LIMIT", "RUNNING")
        insertOperation(oldRun, "PURCHASE_ITEM", "PENDING")
        val recentRun = insertRun("recent", CUTOFF.plusMinutes(1))
        insertOperation(recentRun, "BASE_AMOUNT", "PENDING")
        val deletedRun = insertRun("deleted", CUTOFF.minusHours(1), deletedAt = CUTOFF)
        insertOperation(deletedRun, "BASE_AMOUNT", "PENDING")
        val finishedRun = insertRun("finished", CUTOFF.minusHours(1))
        insertOperation(finishedRun, "BID_RESULT", "SKIPPED")

        val operations = port.findOpenOperations(CUTOFF, 100)

        assertThat(operations).containsExactly(
            NaraStaleCollectionRunOperation(oldRun, NaraCollectionRunOperation.LICENSE_LIMIT),
            NaraStaleCollectionRunOperation(oldRun, NaraCollectionRunOperation.PURCHASE_ITEM),
        )
    }

    private fun insertRun(
        key: String,
        createdAt: OffsetDateTime,
        deletedAt: OffsetDateTime? = null,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs
                    (collection_run_key, collection_mode, window_start, window_end, status, started_at, created_at, updated_at, deleted_at)
                VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "stale-test:$key",
                createdAt,
                createdAt.plusMinutes(5),
                createdAt,
                createdAt,
                createdAt,
                deletedAt,
            ),
        )

    private fun insertOperation(
        runId: Long,
        operation: String,
        status: String,
    ) {
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, ?, ?)",
            runId,
            operation,
            status,
        )
    }

    private companion object {
        private val CUTOFF = OffsetDateTime.of(2026, 12, 14, 4, 0, 0, 0, ZoneOffset.UTC)
    }
}
