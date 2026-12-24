package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeBusinessTypeConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadPreparationService
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadPreparedResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceUtils
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeContractMethodMixedWriterTest {
    @Autowired private lateinit var port: BidNoticePersistencePort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var clock: Clock

    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var preparation: BidNoticeListSourcePayloadPreparationService

    private val t1 = OffsetDateTime.parse("2026-10-27T00:00:00Z")
    private val key = "MIXED-SYNTHETIC"
    private val detailColumns =
        setOf(
            "contract_method_grade",
            "contract_method_raw",
            "contract_method_detail_method",
            "contract_method_detail_source_version_at",
            "contract_method_detail_source_payload_id",
        )

    @BeforeEach
    fun resetNotices() {
        val ownedNotice = "SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'"
        jdbc.update("DELETE FROM bid_notice_user_publications WHERE bid_notice_id IN ($ownedNotice)", key)
        jdbc.update("DELETE FROM bid_notice_user_publication_requirements WHERE bid_notice_id IN ($ownedNotice)", key)
        jdbc.update("DELETE FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'", key)
    }

    @Test
    fun resetNotices_preservesEveryColumnOfOtherNoticeAndAttachment() {
        port.upsertAll(listOf(base(t1, ContractMethod.LIMITED)))
        val sentinelId =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, contract_method)
                VALUES (?, '00', 'other synthetic notice', 'CONSTRUCTION', 'NORMAL', 'LIMITED') RETURNING id
                """.trimIndent(),
                Long::class.java,
                "S${UUID.randomUUID().toString().replace("-", "").take(18)}",
            )!!
        try {
            jdbc.update(
                "INSERT INTO bid_notice_attachments (bid_notice_id, file_order, file_name, file_url) VALUES (?, 1, 'sentinel.txt', 'https://synthetic.invalid/sentinel')",
                sentinelId,
            )
            val noticeBefore = jdbc.queryForMap("SELECT * FROM bid_notices WHERE id = ?", sentinelId)
            val attachmentsBefore =
                jdbc.queryForList(
                    "SELECT * FROM bid_notice_attachments WHERE bid_notice_id = ? ORDER BY id",
                    sentinelId,
                )
            resetNotices()
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'", Int::class.java, key),
            ).isZero()
            assertThat(jdbc.queryForMap("SELECT * FROM bid_notices WHERE id = ?", sentinelId)).isEqualTo(noticeBefore)
            assertThat(jdbc.queryForList("SELECT * FROM bid_notice_attachments WHERE bid_notice_id = ? ORDER BY id", sentinelId))
                .isEqualTo(attachmentsBefore)
        } finally {
            jdbc.update("DELETE FROM bid_notice_attachments WHERE bid_notice_id = ?", sentinelId)
            jdbc.update("DELETE FROM bid_notices WHERE id = ?", sentinelId)
        }
    }

    @ParameterizedTest
    @EnumSource(value = ContractMethod::class, names = ["GENERAL", "LIMITED"])
    fun alternatingWriters_preserveSnapshotAndCompleteOnlyMissingDetails(method: ContractMethod) {
        val old = LegacyBidNoticeWriterFixture(dsl, clock)
        val first = detailed(t1, ContractMethod.LIMITED, 5, "  제한경쟁(5등급)  ")
        assertThat(port.upsertAll(listOf(first)).insertedCount).isEqualTo(1)
        val snapshot = detailRow()
        val oldNext = base(t1.plusHours(1), method).copy(noticeName = "old t2", bidEndDate = t1.plusDays(2).toLocalDateTime())
        assertThat(old.update(oldNext)).isEqualTo(1)
        assertThat(detailRow()).isEqualTo(snapshot)
        assertThat(found().detailStatus).isEqualTo(DetailStatus.STALE)
        assertThat(found().contractMethod).isEqualTo(method.name)

        val before = row()
        val observed = detailed(oldNext.sourceVersionAt, method, null, " ${method.description} ").copy(noticeName = "must not replace body")
        val result = port.upsertAll(listOf(observed))
        assertThat(result.updatedCount).isZero()
        assertThat(result.unchangedCount).isEqualTo(1)
        assertThat(result.appliedNoticeKeys).isEmpty()
        assertThat(row().filterKeys { it !in detailColumns }).isEqualTo(before.filterKeys { it !in detailColumns })
        assertThat(found().detailStatus).isEqualTo(DetailStatus.CURRENT)
        assertThat(found().detailGrade).isNull()
        assertThat(found().detailRaw).isEqualTo(observed.contractMethodRaw)
        assertThat(found().detailSourcePayloadId).isEqualTo(observed.contractMethodDetailSourcePayloadId)
        val current = row()
        port.upsertAll(listOf(detailed(oldNext.sourceVersionAt, method, null, "different same version")))
        port.upsertAll(listOf(first))
        assertThat(old.update(base(t1, method))).isZero()
        assertThat(old.update(oldNext)).isZero()
        assertThat(row()).isEqualTo(current)
    }

    @Test
    fun oldInsert_thenAlternatingVersions_andNewerIdenticalRaw_updatesProvenance() {
        val old = LegacyBidNoticeWriterFixture(dsl, clock)
        assertThat(old.insert(base(t1, ContractMethod.LIMITED))).isEqualTo(1)
        assertThat(old.insert(base(t1, ContractMethod.LIMITED))).isZero()
        assertThat(found().detailStatus).isEqualTo(DetailStatus.UNAVAILABLE)
        port.upsertAll(listOf(detailed(t1, ContractMethod.LIMITED, null, "제한경쟁")))
        assertThat(old.update(base(t1.plusHours(1), ContractMethod.LIMITED))).isEqualTo(1)
        val next = detailed(t1.plusHours(1), ContractMethod.LIMITED, 5, "제한경쟁(5등급)")
        port.upsertAll(listOf(next))
        val latest = detailed(t1.plusHours(2), ContractMethod.LIMITED, 5, "제한경쟁(5등급)")
        assertThat(port.upsertAll(listOf(latest)).updatedCount).isEqualTo(1)
        assertThat(found().detailSourceVersionAt).isEqualTo(latest.sourceVersionAt.toInstant())
        assertThat(found().detailSourcePayloadId).isEqualTo(latest.contractMethodDetailSourcePayloadId)
        assertThat(old.update(base(t1.plusHours(1), ContractMethod.GENERAL))).isZero()
        assertThat(old.update(base(t1.plusHours(2), ContractMethod.GENERAL))).isZero()
        // old에서 조회하던 기본 컬럼과 필터는 새 상세와 독립적으로 읽힌다.
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00' AND contract_method = 'LIMITED'",
                Int::class.java,
                key,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForMap(
                "SELECT bid_ntce_no, notice_name, contract_method FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'",
                key,
            )["contract_method"],
        ).isEqualTo("LIMITED")
    }

    @Test
    fun equalMismatchAndBaseOnlyUpdates_doNotInventCurrentEvidence() {
        val first = detailed(t1, ContractMethod.LIMITED, 5, "제한경쟁(5등급)")
        port.upsertAll(listOf(first))
        port.upsertAll(listOf(base(t1.plusHours(1), ContractMethod.GENERAL)))
        val before = row()
        assertThat(found().detailStatus).isEqualTo(DetailStatus.STALE)
        port.upsertAll(listOf(detailed(t1.plusHours(1), ContractMethod.LIMITED, 1, "제한경쟁(1등급)")))
        assertThat(row()).isEqualTo(before)
        assertThatThrownBy {
            port.upsertAll(listOf(detailed(t1.plusHours(1), ContractMethod.GENERAL, null, "일반경쟁").copy(bidType = BidType.GOODS)))
        }.isInstanceOf(BidNoticeBusinessTypeConflictException::class.java)
        assertThat(row()).isEqualTo(before)
        assertThatThrownBy { port.upsertAll(listOf(base(t1, ContractMethod.LIMITED).copy(contractMethodRaw = "no provenance"))) }
            .isInstanceOf(MateException::class.java)
        assertThat(row()).isEqualTo(before)
    }

    @Test
    fun databaseConstraints_rejectMalformedSnapshotsWithoutChangingOriginal() {
        val input = detailed(t1, ContractMethod.LIMITED, 5, "제한경쟁(5등급)")
        port.upsertAll(listOf(input))
        val before = row()
        val invalidAssignments =
            listOf(
                "contract_method_grade = 0",
                "contract_method_grade = 8",
                "contract_method_grade = 65537",
                "contract_method_detail_source_payload_id = NULL",
                "contract_method_detail_source_version_at = NULL",
                "contract_method_detail_method = NULL",
                "contract_method_raw = NULL",
                "contract_method_detail_method = 'UNKNOWN'",
                "contract_method_detail_source_version_at = source_version_at + interval '1 second'",
                "contract_method_detail_method = 'GENERAL', contract_method_grade = NULL",
                "source_version_at = source_version_at + interval '1 second', contract_method_detail_method = 'GENERAL'",
                "contract_method = NULL",
                "source_version_at = NULL",
                "contract_method_detail_source_payload_id = -1",
            )
        invalidAssignments.forEach { assignment ->
            assertThatThrownBy { jdbc.update("UPDATE bid_notices SET $assignment WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'", key) }
                .isInstanceOf(DataIntegrityViolationException::class.java)
            assertThat(row()).isEqualTo(before)
        }
        assertThatThrownBy {
            port.upsertAll(listOf(input.copy(contractMethodGrade = 8)))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(row()).isEqualTo(before)
    }

    @Test
    fun database_referencedPayloadDeletion_isRejectedWithoutLosingSnapshot() {
        val input = detailed(t1, ContractMethod.LIMITED, 5, "제한경쟁(5등급)")
        port.upsertAll(listOf(input))
        val before = row()
        assertThatThrownBy {
            jdbc.update("DELETE FROM bid_notice_source_payloads WHERE id = ?", input.contractMethodDetailSourcePayloadId)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(row()).isEqualTo(before)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notice_source_payloads WHERE id = ?",
                Int::class.java,
                input.contractMethodDetailSourcePayloadId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun parserPreparationPersistence_preservesActualPayloadAndKey() {
        val json =
            """
            {"response":{"header":{"resultCode":"00","resultMsg":"OK"},"body":{"items":[{
              "bidNtceNo":"MIXED-SYNTHETIC","bidNtceOrd":"00","bidNtceNm":"synthetic",
              "bidNtceDt":"2026-10-27 09:00:00","rgstDt":"2026-10-27 09:00:00",
              "cntrctCnclsMthdNm":"  제한경쟁(5등급)  ","ntceKindNm":"등록공고"
            }]}}}
            """.trimIndent()
        val id = payload(json)
        val source =
            BidNoticeListSourcePayloadResult(
                id,
                jdbc.queryForObject("SELECT processing_job_id FROM bid_notice_source_payloads WHERE id = ?", Long::class.java, id)!!,
                "synthetic",
                JsonMapper.builder().build().readTree(json),
                1,
                null,
                null,
                false,
            )
        val page = preparation.prepare(source, BidType.CONSTRUCTION) as BidNoticeListSourcePayloadPreparedResult.Page
        port.upsertAll(page.upsertCommands)
        assertThat(found().detailSourcePayloadId).isEqualTo(id)
        assertThat(found().sourceVersionAt).isEqualTo(t1.toInstant())
        assertThat(found().detailRaw).isEqualTo("  제한경쟁(5등급)  ")
        assertThat(jdbc.queryForObject("SELECT payload_json::text FROM bid_notice_source_payloads WHERE id = ?", String::class.java, id))
            .contains("  제한경쟁(5등급)  ")
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2, 3, 4])
    fun competingWriters_waitForRowLockAndRecheckConditions(order: Int) {
        val old = LegacyBidNoticeWriterFixture(dsl, clock)
        old.insert(base(t1, ContractMethod.LIMITED))
        val newFirst = detailed(t1, ContractMethod.LIMITED, 5, "first detail")
        val newSecond = detailed(if (order == 0 || order == 4) t1.plusHours(1) else t1, ContractMethod.LIMITED, 7, "second detail")
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val pid = AtomicInteger()
        lateinit var future: Future<*>
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                if (order == 0 || order >= 3) {
                    old.update(base(t1.plusHours(1), if (order == 4) ContractMethod.GENERAL else ContractMethod.LIMITED))
                } else {
                    port.upsertAll(listOf(newFirst))
                }
                future =
                    executor.submit {
                        TransactionTemplate(transactionManager).executeWithoutResult {
                            pid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                            started.countDown()
                            if (order == 1) {
                                val connection = DataSourceUtils.getConnection(dataSource)
                                LegacyBidNoticeWriterFixture(DSL.using(connection, SQLDialect.POSTGRES), clock)
                                    .update(base(t1.plusHours(1), ContractMethod.GENERAL))
                            } else {
                                port.upsertAll(listOf(newSecond))
                            }
                        }
                    }
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var waiting = false
                while (!waiting && System.nanoTime() < deadline) {
                    // main TX의 connection과 별도 connection에서 실제 lock 대기를 관찰한다.
                    dataSource.connection.use { connection ->
                        connection
                            .prepareStatement(
                                "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE pid = ? AND wait_event_type = 'Lock')",
                            ).use { query ->
                                query.setInt(1, pid.get())
                                query.executeQuery().use { rows ->
                                    rows.next()
                                    waiting = rows.getBoolean(1)
                                }
                            }
                    }
                    if (!waiting) Thread.sleep(20)
                }
                assertThat(waiting).isTrue()
            }
            future.get(20, TimeUnit.SECONDS)
            val actual = found()
            if (order >= 3) {
                assertThat(actual.detailStatus).isEqualTo(DetailStatus.UNAVAILABLE)
                assertThat(actual.detailSourcePayloadId).isNull()
                assertThat(actual.detailRaw).isNull()
                assertThat(actual.sourceVersionAt).isEqualTo(t1.plusHours(1).toInstant())
                assertThat(actual.contractMethod).isEqualTo(if (order == 4) "GENERAL" else "LIMITED")
                return
            }
            assertThat(actual.detailStatus).isEqualTo(
                if (order ==
                    1
                ) {
                    DetailStatus.STALE
                } else {
                    DetailStatus.CURRENT
                },
            )
            assertThat(actual.detailSourcePayloadId)
                .isEqualTo(if (order == 0) newSecond.contractMethodDetailSourcePayloadId else newFirst.contractMethodDetailSourcePayloadId)
            assertThat(actual.sourceVersionAt).isEqualTo((if (order == 2) t1 else t1.plusHours(1)).toInstant())
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun equalCompletion_usesDatabaseMicrosecondsAndInstantInsteadOfOffset() {
        val storedVersion = t1.plusNanos(123456700)
        LegacyBidNoticeWriterFixture(dsl, clock).insert(base(storedVersion, ContractMethod.LIMITED))
        val before = row().filterKeys { it !in detailColumns }
        val observedVersion = storedVersion.minusNanos(100).withOffsetSameInstant(java.time.ZoneOffset.ofHours(9))
        val result = port.upsertAll(listOf(detailed(observedVersion, ContractMethod.LIMITED, 5, "제한경쟁(5등급)")))
        assertThat(result.unchangedCount).isEqualTo(1)
        assertThat(result.appliedNoticeKeys).isEmpty()
        assertThat(row().filterKeys { it !in detailColumns }).isEqualTo(before)
        assertThat(found().sourceVersionAt).isEqualTo(t1.plusNanos(123457000).toInstant())
        assertThat(found().detailStatus).isEqualTo(DetailStatus.CURRENT)
        assertThat(found().detailGrade).isEqualTo(5)
    }

    private fun base(
        version: OffsetDateTime,
        method: ContractMethod,
    ) = BidNoticeUpsertCommand(key, "00", version, "synthetic", contractMethod = method)

    private fun detailed(
        version: OffsetDateTime,
        method: ContractMethod,
        grade: Int?,
        raw: String,
    ) = base(version, method).copy(contractMethodGrade = grade, contractMethodRaw = raw, contractMethodDetailSourcePayloadId = payload())

    private fun found() = StoredContract(row())

    /** 저장된 본문과 계약방법 상세를 함께 읽고, 두 원문 버전·방법으로 상세가 현재 값인지 구분한다. */
    private class StoredContract(
        row: Map<String, Any?>,
    ) {
        val contractMethod = row["contract_method"] as String?
        val sourceVersionAt: Instant? = (row["source_version_at"] as Timestamp?)?.toInstant()
        val detailSourceVersionAt: Instant? = (row["contract_method_detail_source_version_at"] as Timestamp?)?.toInstant()
        val detailSourcePayloadId = row["contract_method_detail_source_payload_id"] as Long?
        val detailGrade = row["contract_method_grade"] as Int?
        val detailRaw = row["contract_method_raw"] as String?
        val detailStatus =
            when {
                detailSourceVersionAt == null || detailSourcePayloadId == null || sourceVersionAt == null -> DetailStatus.UNAVAILABLE
                detailSourceVersionAt < sourceVersionAt -> DetailStatus.STALE
                detailSourceVersionAt == sourceVersionAt && row["contract_method_detail_method"] == contractMethod -> DetailStatus.CURRENT
                else -> DetailStatus.UNAVAILABLE
            }
    }

    private enum class DetailStatus { CURRENT, STALE, UNAVAILABLE }

    private fun row() = jdbc.queryForMap("SELECT * FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'", key)

    private fun detailRow() = row().filterKeys { it in detailColumns }

    private fun payload(json: String = "{}"): Long =
        jdbc.queryForObject(
            """
            WITH job AS (
                INSERT INTO nara_source_payload_processing_jobs
                    (payload_type, request_key, business_type, query_type, status, item_count)
                VALUES ('BID_NOTICE_LIST', ?, 'CONSTRUCTION', 'REGISTERED_AT', 'RECEIVED', 1) RETURNING id
            )
            INSERT INTO bid_notice_source_payloads
                (source, operation, collection_mode, request_key, request_params, payload_json, fetched_at, item_count, processing_job_id)
            SELECT 'NARA', 'GET_BID_PBLANC_LIST_INFO_CNSTWK', 'REALTIME', ?, '{}'::jsonb, ?::jsonb, now(), 1, id FROM job RETURNING id
            """.trimIndent(),
            Long::class.java,
            "mixed-job-${UUID.randomUUID()}",
            "mixed-raw-${UUID.randomUUID()}",
            json,
        )!!
}
