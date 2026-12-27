package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(
    BidNoticePersistenceAdapter::class,
    BidNoticeUserPublicationStore::class,
    BidNoticeUserPublicationProjectionPersistenceAdapter::class,
    TestcontainersConfiguration::class,
    FixedClockConfiguration::class,
)
class BidNoticeUserPublicationProjectionPersistenceAdapterTest {
    @Autowired
    private lateinit var noticePort: BidNoticePersistencePort

    @Autowired
    private lateinit var projectionPort: BidNoticeUserPublicationProjectionPort

    @Autowired
    private lateinit var store: BidNoticeUserPublicationStore

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var clock: Clock

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM bid_notice_user_publications")
        jdbcTemplate.update("DELETE FROM bid_notice_user_publication_requirements")
        jdbcTemplate.update("DELETE FROM bid_notices")
    }

    @Test
    fun `제공된 네 outcome을 보존하고 마지막 최초 시각에만 공개한다`() {
        val noticeId = insertNotice("PROJECTION-OUTCOMES", BidType.GOODS)
        val runId = insertRun()
        val facts =
            listOf(
                fact(noticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, runId, at(10)),
                fact(noticeId, PARTICIPATION_REGION, NO_ROWS, ENRICHMENT_STATUS, runId, at(12)),
                fact(noticeId, BASE_AMOUNT, FAILED, BASE_AMOUNT_TARGET, runId, at(11)),
                fact(noticeId, PURCHASE_ITEM, UNKNOWN, PURCHASE_ITEM_TARGET, runId, at(13)),
            )

        assertThat(projectionPort.project(facts.dropLast(1))).isEmpty()
        assertThat(publicationTime(noticeId)).isNull()

        assertThat(projectionPort.project(listOf(facts.last()))).containsExactly(noticeId)

        assertThat(requirementOutcomes(noticeId))
            .containsEntry("LICENSE_LIMIT", "HAS_ROWS")
            .containsEntry("PARTICIPATION_REGION", "NO_ROWS")
            .containsEntry("BASE_AMOUNT", "FAILED")
            .containsEntry("PURCHASE_ITEM", "UNKNOWN")
        assertThat(publicationTime(noticeId)).isEqualTo(at(13).toInstant())
    }

    @Test
    fun `replay와 늦은 재수집은 최초 requirement와 공개 시각을 바꾸지 않는다`() {
        val noticeId = insertNotice("PROJECTION-REPLAY", BidType.CONSTRUCTION)
        val firstRunId = insertRun()
        val laterRunId = insertRun()
        val firstFacts =
            listOf(
                fact(noticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, firstRunId, at(10)),
                fact(noticeId, PARTICIPATION_REGION, NO_ROWS, ENRICHMENT_STATUS, firstRunId, at(11)),
                fact(noticeId, BASE_AMOUNT, UNKNOWN, SOURCE_PAYLOAD_JOB, firstRunId, at(12)),
            )
        assertThat(projectionPort.project(firstFacts)).containsExactly(noticeId)
        val beforeReplay = requirements(noticeId)
        val publishedAt = publicationTime(noticeId)

        assertThat(
            projectionPort.project(
                listOf(
                    fact(noticeId, LICENSE_LIMIT, FAILED, ENRICHMENT_STATUS, laterRunId, at(20)),
                    fact(noticeId, PARTICIPATION_REGION, UNKNOWN, ENRICHMENT_STATUS, laterRunId, at(21)),
                    fact(noticeId, BASE_AMOUNT, HAS_ROWS, BASE_AMOUNT_TARGET, laterRunId, at(22)),
                ),
            ),
        ).containsExactly(noticeId)

        assertThat(requirements(noticeId)).isEqualTo(beforeReplay)
        assertThat(publicationTime(noticeId)).isEqualTo(publishedAt)
    }

    @Test
    fun `여러 공고를 한 번에 받아도 공고마다 자기 최초 시각으로 공개하고 덜 끝난 공고는 남겨 둔다`() {
        val runId = insertRun()
        val first = insertNotice("PRJ-BATCH-1", BidType.CONSTRUCTION)
        val second = insertNotice("PRJ-BATCH-2", BidType.CONSTRUCTION)
        val published = insertNotice("PRJ-BATCH-DONE", BidType.CONSTRUCTION)
        val incomplete = insertNotice("PRJ-BATCH-WAIT", BidType.CONSTRUCTION)
        projectionPort.project(
            listOf(first to 10, second to 11, published to 12).flatMap { (noticeId, hour) -> enrichmentFacts(noticeId, runId, hour) },
        )
        projectionPort.project(listOf(fact(published, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, runId, at(13))))

        val result =
            projectionPort.project(
                listOf(first to 14, second to 15, published to 16, incomplete to 17).map { (noticeId, hour) ->
                    fact(noticeId, BASE_AMOUNT, HAS_ROWS, BASE_AMOUNT_TARGET, runId, at(hour))
                },
            )

        assertThat(result).containsExactlyInAnyOrder(first, second, published)
        assertThat(listOf(first, second, published, incomplete).map(::publicationTime))
            .containsExactly(at(14).toInstant(), at(15).toInstant(), at(13).toInstant(), null)
        assertThat(requirementOutcomes(published)).containsEntry("BASE_AMOUNT", "NO_ROWS")
        assertThat(requirementOutcomes(incomplete)).containsEntry("BASE_AMOUNT", "HAS_ROWS")
    }

    @Test
    fun `공고가 늘어도 DB를 왕복하는 횟수는 늘지 않는다`() {
        val runId = insertRun()
        val counts =
            listOf(1, 5).map { size ->
                val noticeIds = List(size) { insertNotice("PRJ-COUNT-$size-$it", BidType.CONSTRUCTION) }
                countExecutions { store ->
                    store.project(
                        noticeIds.flatMap { noticeId ->
                            enrichmentFacts(noticeId, runId, 10) + fact(noticeId, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, runId, at(11))
                        },
                    )
                }
            }

        assertThat(counts.last()).isEqualTo(counts.first())
    }

    @Test
    fun `누락 checklist가 섞이면 다른 정상 fact까지 모두 rollback한다`() {
        val validNoticeId = insertNotice("PRJ-ROLLBACK-VALID", BidType.CONSTRUCTION)
        val malformedNoticeId = insertNotice("PRJ-ROLLBACK-BAD", BidType.CONSTRUCTION)
        val runId = insertRun()
        jdbcTemplate.update(
            "DELETE FROM bid_notice_user_publication_requirements WHERE bid_notice_id = ? AND requirement_type = 'BASE_AMOUNT'",
            malformedNoticeId,
        )

        assertThatThrownBy {
            projectionPort.project(
                listOf(
                    fact(validNoticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, runId, at(10)),
                    fact(malformedNoticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, runId, at(10)),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(requirement(validNoticeId, "LICENSE_LIMIT")["first_attempted_at"]).isNull()
        assertThat(publicationTime(validNoticeId)).isNull()
        assertThat(publicationTime(malformedNoticeId)).isNull()
    }

    @Test
    fun `기존 한 행만 모두 채울 수 있는 불완전 checklist도 공개하지 않고 전체 실패한다`() {
        val noticeId = insertNotice("PRJ-INCOMPLETE", BidType.CONSTRUCTION)
        val runId = insertRun()
        jdbcTemplate.update(
            "DELETE FROM bid_notice_user_publication_requirements WHERE bid_notice_id = ? AND requirement_type <> 'LICENSE_LIMIT'",
            noticeId,
        )

        assertThatThrownBy {
            projectionPort.project(listOf(fact(noticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, runId, at(10))))
        }.isInstanceOf(MateException::class.java)

        assertThat(requirement(noticeId, "LICENSE_LIMIT")["first_attempted_at"]).isNull()
        assertThat(publicationTime(noticeId)).isNull()
    }

    @Test
    fun `soft deleted collection run은 신뢰 가능한 근거로 받지 않는다`() {
        val noticeId = insertNotice("PRJ-DELETED-RUN", BidType.CONSTRUCTION)
        val deletedRunId = insertRun(deleted = true)

        assertThatThrownBy {
            projectionPort.project(listOf(fact(noticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, deletedRunId, at(10))))
        }.isInstanceOf(MateException::class.java)

        assertThat(requirement(noticeId, "LICENSE_LIMIT")["first_attempted_at"]).isNull()
    }

    @Test
    fun `같은 공고의 서로 다른 마지막 요구사항이 동시에 끝나도 공개를 놓치지 않는다`() {
        val noticeId = insertNotice("PRJ-CONCURRENT", BidType.CONSTRUCTION)
        val runId = insertRun()
        projectionPort.project(listOf(fact(noticeId, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, runId, at(10))))
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val license =
                executor.submit<Unit> {
                    start.await(5, TimeUnit.SECONDS)
                    projectionPort.project(listOf(fact(noticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, runId, at(11))))
                }
            val region =
                executor.submit<Unit> {
                    start.await(5, TimeUnit.SECONDS)
                    projectionPort.project(listOf(fact(noticeId, PARTICIPATION_REGION, UNKNOWN, ENRICHMENT_STATUS, runId, at(12))))
                }
            start.countDown()
            license.get(10, TimeUnit.SECONDS)
            region.get(10, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }

        assertThat(publicationTime(noticeId)).isEqualTo(at(12).toInstant())
    }

    @Test
    fun `내부 store는 기존 transaction 없이는 실행할 수 없다`() {
        val noticeId = insertNotice("PRJ-MANDATORY", BidType.CONSTRUCTION)
        val runId = insertRun()

        assertThatThrownBy {
            store.project(listOf(fact(noticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, runId, at(10))))
        }.isInstanceOf(IllegalTransactionStateException::class.java)
    }

    private fun enrichmentFacts(
        noticeId: Long,
        runId: Long,
        hour: Int,
    ) = listOf(LICENSE_LIMIT, PARTICIPATION_REGION).map { fact(noticeId, it, NO_ROWS, ENRICHMENT_STATUS, runId, at(hour)) }

    /** 묶음으로 보낸 SQL은 한 번으로 세어, 저장소가 DB에 다녀온 횟수를 돌려준다. */
    private fun countExecutions(action: (BidNoticeUserPublicationStore) -> Unit): Int {
        val count = AtomicInteger()
        val listener =
            object : DefaultExecuteListener() {
                override fun executeStart(ctx: ExecuteContext) {
                    count.incrementAndGet()
                }
            }
        val configuration = dsl.configuration().derive(DefaultExecuteListenerProvider(listener))
        transactionTemplate.executeWithoutResult { action(BidNoticeUserPublicationStore(DSL.using(configuration), clock)) }
        return count.get()
    }

    private fun insertNotice(
        key: String,
        bidType: BidType,
    ): Long {
        noticePort.upsertAll(
            listOf(
                BidNoticeUpsertCommand(
                    bidNtceNo = key,
                    bidNtceOrd = "00",
                    sourceVersionAt = at(1),
                    noticeName = key,
                    bidType = bidType,
                    status = BidNoticeStatus.NORMAL,
                ),
            ),
        )
        return jdbcTemplate.queryForObject("SELECT id FROM bid_notices WHERE bid_ntce_no = ?", Long::class.java, key)!!
    }

    private fun insertRun(deleted: Boolean = false): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key, collection_mode, window_start, window_end,
                status, started_at, completed_at, deleted_at
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'COMPLETED', ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "projection-${UUID.randomUUID()}",
            at(1),
            at(2),
            at(1),
            at(2),
            at(3).takeIf { deleted },
        )!!

    private fun fact(
        noticeId: Long,
        type: BidNoticeUserPublicationRequirementType,
        outcome: BidNoticeUserPublicationOutcome,
        evidenceKind: BidNoticeUserPublicationEvidenceKind,
        runId: Long,
        attemptedAt: OffsetDateTime,
    ) = BidNoticeUserPublicationFact(noticeId, type, outcome, evidenceKind, runId, attemptedAt)

    private fun requirements(noticeId: Long): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            """
            SELECT requirement_type, first_attempted_at, first_outcome, evidence_kind, evidence_collection_run_id, created_at, updated_at
            FROM bid_notice_user_publication_requirements
            WHERE bid_notice_id = ?
            ORDER BY requirement_type
            """.trimIndent(),
            noticeId,
        )

    private fun requirementOutcomes(noticeId: Long): Map<String, String?> =
        requirements(noticeId).associate { it["requirement_type"] as String to it["first_outcome"] as String? }

    private fun requirement(
        noticeId: Long,
        type: String,
    ): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_user_publication_requirements WHERE bid_notice_id = ? AND requirement_type = ?",
            noticeId,
            type,
        )

    private fun publicationTime(noticeId: Long): Instant? =
        jdbcTemplate
            .query(
                "SELECT published_at FROM bid_notice_user_publications WHERE bid_notice_id = ?",
                { resultSet, _ -> resultSet.getObject("published_at") },
                noticeId,
            ).singleOrNull()
            ?.toInstant()

    private fun Any.toInstant(): Instant =
        when (this) {
            is OffsetDateTime -> toInstant()
            is Timestamp -> toInstant()
            else -> error("Unsupported timestamp value: $this")
        }

    private fun at(hour: Int): OffsetDateTime = OffsetDateTime.parse("2026-08-01T%02d:00:00+09:00".format(hour))

    private companion object {
        val LICENSE_LIMIT = BidNoticeUserPublicationRequirementType.LICENSE_LIMIT
        val PARTICIPATION_REGION = BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION
        val BASE_AMOUNT = BidNoticeUserPublicationRequirementType.BASE_AMOUNT
        val PURCHASE_ITEM = BidNoticeUserPublicationRequirementType.PURCHASE_ITEM
        val HAS_ROWS = BidNoticeUserPublicationOutcome.HAS_ROWS
        val NO_ROWS = BidNoticeUserPublicationOutcome.NO_ROWS
        val FAILED = BidNoticeUserPublicationOutcome.FAILED
        val UNKNOWN = BidNoticeUserPublicationOutcome.UNKNOWN
        val ENRICHMENT_STATUS = BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS
        val PURCHASE_ITEM_TARGET = BidNoticeUserPublicationEvidenceKind.PURCHASE_ITEM_TARGET
        val BASE_AMOUNT_TARGET = BidNoticeUserPublicationEvidenceKind.BASE_AMOUNT_TARGET
        val SOURCE_PAYLOAD_JOB = BidNoticeUserPublicationEvidenceKind.SOURCE_PAYLOAD_JOB
    }
}
