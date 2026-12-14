package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeBusinessTypeConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeReannouncementHistoryConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeUpsertResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListPayloadParser
import kr.co.mate.mate_api.application.service.bid.toUpsertCommand
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.aop.framework.Advised
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.interceptor.TransactionInterceptor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticePersistenceAdapter::class, TestcontainersConfiguration::class, FixedClockConfiguration::class)
class BidNoticePersistenceAdapterTest {
    @Autowired
    private lateinit var payloadParser: NaraBidNoticeListPayloadParser

    @Autowired
    private lateinit var bidNoticePersistencePort: BidNoticePersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var userPublicationStore: BidNoticeUserPublicationStore

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM bid_notice_user_publications")
        jdbcTemplate.update("DELETE FROM bid_notice_user_publication_requirements")
        jdbcTemplate.update(
            "DELETE FROM bid_notice_a_value_component_definitions WHERE review_status = 'NEEDS_REVIEW'",
        )
        jdbcTemplate.update("UPDATE bid_notices SET previous_bid_notice_id = NULL")
        jdbcTemplate.update("DELETE FROM bid_notices")
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["0", "99.999", "100", "100.0", "100.000", "100.0000", "87.745000"])
    @DisplayName("하한율 경계값은 실제 insert와 최신 update 뒤 DB와 조회 도메인에 그대로 남는다")
    fun upsertAll_lowerBoundRate_roundTripsInsertAndUpdate(raw: String?) {
        val expected = raw?.toBigDecimal()
        val inserted = command(bidNtceNo = "MAT278-INSERT").copy(lowerBoundRate = expected)
        assertThat(bidNoticePersistencePort.upsertAll(listOf(inserted)).insertedCount).isEqualTo(1)
        assertLowerBoundRate(inserted, expected)

        val original = command(bidNtceNo = "MAT278-UPDATE").copy(lowerBoundRate = BigDecimal("42.123"))
        assertThat(bidNoticePersistencePort.upsertAll(listOf(original)).insertedCount).isEqualTo(1)
        val updated = original.copy(sourceVersionAt = original.sourceVersionAt.plusHours(1), lowerBoundRate = expected)
        assertThat(bidNoticePersistencePort.upsertAll(listOf(updated)).updatedCount).isEqualTo(1)
        assertLowerBoundRate(updated, expected)
    }

    private fun assertLowerBoundRate(
        input: BidNoticeUpsertCommand,
        expected: BigDecimal?,
    ) {
        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd(input.bidNtceNo, input.bidNtceOrd)!!
        val stored = findRow(input.bidNtceNo, input.bidNtceOrd)["lower_bound_rate"] as BigDecimal?
        if (expected == null) {
            assertThat(found.lowerBoundRate).isNull()
            assertThat(stored).isNull()
        } else {
            assertThat(found.lowerBoundRate).isEqualByComparingTo(expected)
            assertThat(stored).isEqualByComparingTo(expected)
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7])
    @DisplayName("제한경쟁 등급과 공백 포함 원문을 DB에 저장하고 도메인으로 읽는다")
    fun upsertAll_gradedContract_roundTrips(grade: Int) {
        val raw = "  제한경쟁(${grade}등급)  "
        val input = detailCommand(grade, raw)
        val result = bidNoticePersistencePort.upsertAll(listOf(input))
        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd(input.bidNtceNo, input.bidNtceOrd)!!

        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(found.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(found.contractMethodGrade).isEqualTo(grade)
        assertThat(found.contractMethodRaw).isEqualTo(raw)
        assertThat(findRow(input.bidNtceNo, input.bidNtceOrd)["contract_method_raw"]).isEqualTo(raw)
    }

    @ParameterizedTest
    @ValueSource(strings = ["  제한경쟁(7등급)  ", "협상계약"])
    @DisplayName("실제 parser와 mapper를 거친 등급과 협상계약 원문이 DB와 조회 도메인까지 보존된다")
    fun upsertAll_parsedContract_preservesDetailsAcrossRealBoundaries(raw: String) {
        val payload =
            JsonMapper.builder().build().readTree(
                """
                {"response":{"header":{"resultCode":"00","resultMsg":"OK"},"body":{"items":[{
                  "bidNtceNo":"MAT277-FLOW", "bidNtceOrd":"00", "bidNtceNm":"synthetic flow",
                  "bidNtceDt":"2026-06-24 08:00:00", "rgstDt":"2026-06-24 08:00:00",
                  "cntrctCnclsMthdNm":"$raw", "ntceKindNm":"등록공고",
                  "bidBeginDt":"2026-06-24 09:00:00", "bidClseDt":"2026-06-25 10:00:00",
                  "opengDt":"2026-06-26 11:00:00", "asignBdgtAmt":"1000", "presmptPrce":"2000",
                  "dcmtgOprtnDt":"2026-06-25 09:30:00", "ntceDscrptYn":"Y"
                }],"totalCount":1}}}
                """.trimIndent(),
            )
        val parsed = payloadParser.parse(payload, BidType.CONSTRUCTION)
        assertThat(parsed.itemFailures).isEmpty()
        val item = parsed.parsedItems.single()
        val input = item.toUpsertCommand().copy(contractMethodDetailSourcePayloadId = insertDetailPayload(payload.toString()))
        assertThat(bidNoticePersistencePort.upsertAll(listOf(input)).insertedCount).isEqualTo(1)
        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd(input.bidNtceNo, input.bidNtceOrd)!!
        assertThat(found.contractMethod).isEqualTo(if (raw == "협상계약") ContractMethod.NEGOTIATED else ContractMethod.LIMITED)
        assertThat(found.contractMethodGrade).isEqualTo(if (raw == "협상계약") null else 7)
        assertThat(found.contractMethodRaw).isEqualTo(raw)
        assertThat(item.rawItemJson.path("cntrctCnclsMthdNm").stringValue()).isEqualTo(found.contractMethodRaw)
        assertThat(findRow(input.bidNtceNo, input.bidNtceOrd)["contract_method_raw"]).isEqualTo(found.contractMethodRaw)
        assertThat(input.siteExplanationAt).isEqualTo(OffsetDateTime.parse("2026-06-25T09:30:00+09:00"))
        assertThat(input.siteExplanationSourceYn).isTrue()
        assertThat(input.isSiteExplanationRequired).isTrue()
        assertThat(findRow(input.bidNtceNo, input.bidNtceOrd)["site_explanation_source_yn"]).isEqualTo(true)
        assertThat(findRow(input.bidNtceNo, input.bidNtceOrd)["site_explanation_observed"]).isEqualTo(true)

        val before = findRow(input.bidNtceNo, input.bidNtceOrd)
        val malformed =
            JsonMapper.builder().build().readTree(
                payload
                    .toString()
                    .replace("2026-06-25 09:30:00", "2026-02-30 09:30:00")
                    .replace("2026-06-24 08:00:00", "2026-06-27 08:00:00"),
            )
        val rejected = payloadParser.parse(malformed, BidType.CONSTRUCTION)
        assertThat(rejected.itemFailures).hasSize(1)
        assertThat(rejected.parsedItems).isEmpty()
        bidNoticePersistencePort.upsertAll(rejected.parsedItems.map { it.toUpsertCommand() })
        assertThat(findRow(input.bidNtceNo, input.bidNtceOrd)).isEqualTo(before)
    }

    @Test
    fun upsertAll_siteExplanation_obeysSourceVersionAndPreservesLegacyUnknown() {
        val initial =
            command(bidNtceNo = "SITE-VERSION").copy(
                siteExplanationAt = OffsetDateTime.parse("2026-07-30T09:00:00+09:00"),
                siteExplanationSourceYn = true,
                siteExplanationObserved = true,
                isSiteExplanationRequired = true,
            )
        bidNoticePersistencePort.upsertAll(listOf(initial))
        val before = findRow(initial.bidNtceNo, initial.bidNtceOrd)
        bidNoticePersistencePort.upsertAll(listOf(initial.copy(siteExplanationSourceYn = false, isSiteExplanationRequired = false)))
        assertThat(findRow(initial.bidNtceNo, initial.bidNtceOrd)).isEqualTo(before)
        bidNoticePersistencePort.upsertAll(
            listOf(
                initial.copy(
                    sourceVersionAt = initial.sourceVersionAt.plusHours(1),
                    siteExplanationSourceYn = false,
                    isSiteExplanationRequired = false,
                ),
            ),
        )
        assertThat(findRow(initial.bidNtceNo, initial.bidNtceOrd)["site_explanation_source_yn"]).isEqualTo(false)
        val legacy = command(bidNtceNo = "SITE-LEGACY")
        bidNoticePersistencePort.upsertAll(listOf(legacy))
        assertThat(findRow(legacy.bidNtceNo, legacy.bidNtceOrd)["site_explanation_source_yn"]).isNull()
        assertThat(findRow(legacy.bidNtceNo, legacy.bidNtceOrd)["site_explanation_observed"]).isEqualTo(false)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 8, 65537])
    @DisplayName("잘못된 최신 등급 갱신이 실패하면 이전 행 전체를 보존한다")
    fun upsertAll_invalidNewerGrade_preservesOriginalRow(grade: Int) {
        val original = detailCommand(3, " 제한경쟁(3등급) ")
        bidNoticePersistencePort.upsertAll(listOf(original))
        val before = findRow(original.bidNtceNo, original.bidNtceOrd)
        assertThatThrownBy {
            bidNoticePersistencePort.upsertAll(
                listOf(original.copy(sourceVersionAt = original.sourceVersionAt.plusHours(1), contractMethodGrade = grade)),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(findRow(original.bidNtceNo, original.bidNtceOrd)).isEqualTo(before)
    }

    @Test
    @DisplayName("더 최신 무등급 입력은 기존 등급을 지우고 원문을 교체한다")
    fun upsertAll_newerUngradedContract_clearsGrade() {
        val original = detailCommand(5, "제한경쟁(5등급)")
        bidNoticePersistencePort.upsertAll(listOf(original))
        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    original.copy(
                        sourceVersionAt = original.sourceVersionAt.plusHours(1),
                        contractMethodGrade = null,
                        contractMethodRaw = " 제한경쟁 ",
                    ),
                ),
            )
        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd(original.bidNtceNo, original.bidNtceOrd)!!

        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(found.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(found.contractMethodGrade).isNull()
        assertThat(found.contractMethodRaw).isEqualTo(" 제한경쟁 ")
    }

    @ParameterizedTest
    @ValueSource(longs = [-1, 0])
    @DisplayName("과거 또는 동일 버전은 저장된 등급과 원문을 덮어쓰지 않는다")
    fun upsertAll_staleContract_preservesDetails(hours: Long) {
        val original = detailCommand(7, " 제한경쟁(7등급) ")
        bidNoticePersistencePort.upsertAll(listOf(original))
        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    original.copy(
                        sourceVersionAt = original.sourceVersionAt.plusHours(hours),
                        contractMethodGrade = null,
                        contractMethodRaw = "제한경쟁",
                    ),
                ),
            )
        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd(original.bidNtceNo, original.bidNtceOrd)!!

        assertThat(result.unchangedCount).isEqualTo(1)
        assertThat(found.contractMethodGrade).isEqualTo(7)
        assertThat(found.contractMethodRaw).isEqualTo(" 제한경쟁(7등급) ")
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 8, -1, 65537])
    @DisplayName("잘못된 등급은 SQL 제약 또는 SMALLINT 범위 검사로 거절되고 행을 남기지 않는다")
    fun upsertAll_invalidGrade_rejectsWithoutNarrowing(grade: Int) {
        val input = detailCommand(grade, "synthetic invalid grade")
        assertThatThrownBy { bidNoticePersistencePort.upsertAll(listOf(input)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(countRows()).isZero()
    }

    @Test
    @DisplayName("DB 제약은 계약방법 NULL 또는 다른 방법에 연결된 등급을 거절한다")
    fun database_gradeWithNullOrOtherMethod_rejects() {
        bidNoticePersistencePort.upsertAll(listOf(detailCommand(null, "제한경쟁")))
        listOf(null, "GENERAL").forEach { method ->
            assertThatThrownBy {
                jdbcTemplate.update("UPDATE bid_notices SET contract_method_detail_method = ?, contract_method_grade = 1", method)
            }.isInstanceOf(DataIntegrityViolationException::class.java)
        }
        val row = findRow("2024001", "00")
        assertThat(row["contract_method_grade"]).isNull()
        assertThat(row["contract_method_raw"]).isEqualTo("제한경쟁")
    }

    @Test
    @DisplayName("신규 공고는 insert된다")
    fun upsertAll_newNotice_insertsRow() {
        val result = bidNoticePersistencePort.upsertAll(listOf(command(noticeName = "신규 공고")))

        val row = findRow("2024001", "00")
        val baseAmountState = findStateRow("bid_notice_base_amount_collection_states", "2024001", "00")
        val aValueState = findStateRow("bid_notice_a_values", "2024001", "00")

        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isZero()
        assertThat(row["notice_name"]).isEqualTo("신규 공고")
        assertThat(row["budget_amount"]).isEqualTo(1000L)
        assertThat(row["created_at"]).isNotNull()
        assertThat(row["updated_at"]).isNotNull()
        assertThat(baseAmountState["publication_status"]).isEqualTo("UNCHECKED")
        assertThat(baseAmountState["last_checked_at"]).isNull()
        assertThat(baseAmountState["next_check_at"].toInstant()).isEqualTo(FIXED_INSTANT)
        assertThat(aValueState["acquisition_status"]).isEqualTo("WAITING_BASE_AMOUNT")
        assertThat(aValueState["calculation_status"]).isEqualTo("NOT_REQUESTED")
        assertThat(aValueState["last_checked_at"]).isNull()
        assertThat(aValueState["next_check_at"]).isNull()
    }

    @Test
    @DisplayName("더 최신 정정 원문에 재공고 필드가 없어도 기존 재공고 이력은 유지한다")
    fun upsertAll_newerCorrectionWithoutReannouncementFields_preservesHistory() {
        val firstVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "2023999"),
                command(
                    sourceVersionAt = firstVersion,
                    status = BidNoticeStatus.REBID,
                    isReannouncement = true,
                    previousBidNoticeNo = "2023999",
                ),
            ),
        )
        val previousBidNoticeId = findId("2023999", "00")
        linkPreviousNotice("2024001", "00", previousBidNoticeId)

        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    sourceVersionAt = firstVersion.plusHours(1),
                    status = BidNoticeStatus.MODIFIED,
                    isReannouncement = false,
                    previousBidNoticeNo = null,
                ),
            ),
        )

        val row = findRow("2024001", "00")
        assertThat(row["status"]).isEqualTo(BidNoticeStatus.MODIFIED.name)
        assertThat(row["is_reannouncement"]).isEqualTo(true)
        assertThat(row["previous_bid_notice_no"]).isEqualTo("2023999")
        assertThat(row["previous_bid_notice_id"]).isEqualTo(previousBidNoticeId)
    }

    @Test
    @DisplayName("연결된 이전 공고와 다른 명시 번호는 전체 저장을 거부하고 기존 스냅샷을 유지한다")
    fun upsertAll_linkedReannouncementWithDifferentExplicitPreviousNo_rejectsAndRollsBackBatch() {
        val originalVersion = OffsetDateTime.parse("2026-07-29T08:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "P1"),
                command(bidNtceNo = "P2"),
                command(
                    bidNtceNo = "TARGET",
                    noticeName = "기존 재공고",
                    sourceVersionAt = originalVersion,
                    status = BidNoticeStatus.REBID,
                    isReannouncement = true,
                    previousBidNoticeNo = "P1",
                ),
            ),
        )
        val previousBidNoticeId = findId("P1", "00")
        linkPreviousNotice("TARGET", "00", previousBidNoticeId)

        assertThatThrownBy {
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(bidNtceNo = "NEW-IN-BATCH", noticeName = "롤백될 신규 공고"),
                    command(
                        bidNtceNo = "TARGET",
                        noticeName = "잘못된 최신 재공고",
                        sourceVersionAt = originalVersion.plusHours(1),
                        status = BidNoticeStatus.MODIFIED,
                        isReannouncement = true,
                        previousBidNoticeNo = "P2",
                    ),
                ),
            )
        }.isInstanceOf(BidNoticeReannouncementHistoryConflictException::class.java)

        val row = findRow("TARGET", "00")
        assertThat(countRows()).isEqualTo(3)
        assertThat(row["notice_name"]).isEqualTo("기존 재공고")
        assertThat(row["status"]).isEqualTo(BidNoticeStatus.REBID.name)
        assertThat(row["source_version_at"].toInstant()).isEqualTo(originalVersion.toInstant())
        assertThat(row["is_reannouncement"]).isEqualTo(true)
        assertThat(row["previous_bid_notice_no"]).isEqualTo("P1")
        assertThat(row["previous_bid_notice_id"]).isEqualTo(previousBidNoticeId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notices WHERE bid_ntce_no = ?",
                Int::class.java,
                "NEW-IN-BATCH",
            ),
        ).isZero()
    }

    @ParameterizedTest
    @ValueSource(longs = [-1, 0])
    @DisplayName("과거·동일 버전의 모순된 이전번호는 기존 스냅샷과 연결을 유지하고 같은 배치의 신규 공고를 저장한다")
    fun upsertAll_staleOrEqualContradictoryPreviousNo_preservesSnapshotAndInsertsOtherNotice(versionOffsetHours: Long) {
        val storedVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "P1"),
                command(bidNtceNo = "P2"),
                command(
                    bidNtceNo = "TARGET",
                    noticeName = "기존 재공고",
                    sourceVersionAt = storedVersion,
                    status = BidNoticeStatus.REBID,
                    isReannouncement = true,
                    previousBidNoticeNo = "P1",
                ),
            ),
        )
        val previousBidNoticeId = findId("P1", "00")
        linkPreviousNotice("TARGET", "00", previousBidNoticeId)
        val before = findRow("TARGET", "00")
        assertThat(before["previous_bid_notice_no"]).isEqualTo("P1")
        assertThat(before["previous_bid_notice_id"]).isEqualTo(previousBidNoticeId)

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        bidNtceNo = "TARGET",
                        noticeName = "반영되면 안 되는 재공고",
                        budgetAmount = Money.wons(9000L),
                        sourceVersionAt = storedVersion.plusHours(versionOffsetHours),
                        status = BidNoticeStatus.MODIFIED,
                        isReannouncement = true,
                        previousBidNoticeNo = "P2",
                    ),
                    command(
                        bidNtceNo = "NEW-IN-BATCH",
                        noticeName = "함께 저장할 신규 공고",
                        sourceVersionAt = storedVersion.plusHours(1),
                    ),
                ),
            )

        assertThat(result.insertedCount).isOne()
        assertThat(result.updatedCount).isZero()
        assertThat(result.unchangedCount).isOne()
        assertThat(result.appliedNoticeKeys).containsExactly(BidNoticeSourceKey("NEW-IN-BATCH", "00"))
        assertThat(findRow("TARGET", "00")).isEqualTo(before)
        assertThat(countRows()).isEqualTo(4)
        assertThat(findRow("NEW-IN-BATCH", "00")["notice_name"]).isEqualTo("함께 저장할 신규 공고")
    }

    @Test
    @DisplayName("같은 공고번호의 이전 차수로 연결된 뒤 동일 명시 번호가 오면 갱신을 허용한다")
    fun upsertAll_fallbackLinkedReannouncementWithSameExplicitPreviousNo_allowsUpdate() {
        val originalVersion = OffsetDateTime.parse("2026-07-29T08:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "FALLBACK", bidNtceOrd = "00"),
                command(
                    bidNtceNo = "FALLBACK",
                    bidNtceOrd = "01",
                    noticeName = "번호 없는 재공고",
                    sourceVersionAt = originalVersion,
                    status = BidNoticeStatus.REBID,
                    isReannouncement = true,
                ),
            ),
        )
        val previousBidNoticeId = findId("FALLBACK", "00")
        linkPreviousNotice("FALLBACK", "01", previousBidNoticeId)

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        bidNtceNo = "FALLBACK",
                        bidNtceOrd = "01",
                        noticeName = "번호가 확인된 재공고",
                        sourceVersionAt = originalVersion.plusHours(1),
                        status = BidNoticeStatus.REBID,
                        isReannouncement = true,
                        previousBidNoticeNo = "FALLBACK",
                    ),
                ),
            )

        val row = findRow("FALLBACK", "01")
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(row["notice_name"]).isEqualTo("번호가 확인된 재공고")
        assertThat(row["previous_bid_notice_no"]).isEqualTo("FALLBACK")
        assertThat(row["previous_bid_notice_id"]).isEqualTo(previousBidNoticeId)
    }

    @Test
    @DisplayName("이전 공고가 아직 연결되지 않았으면 더 최신 원문의 명시 번호로 갱신한다")
    fun upsertAll_unresolvedReannouncementWithNewExplicitPreviousNo_updatesHistory() {
        val originalVersion = OffsetDateTime.parse("2026-07-29T08:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    bidNtceNo = "UNRESOLVED",
                    sourceVersionAt = originalVersion,
                    status = BidNoticeStatus.REBID,
                    isReannouncement = true,
                    previousBidNoticeNo = "P1",
                ),
            ),
        )

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        bidNtceNo = "UNRESOLVED",
                        noticeName = "새 번호가 확인된 재공고",
                        sourceVersionAt = originalVersion.plusHours(1),
                        status = BidNoticeStatus.REBID,
                        isReannouncement = true,
                        previousBidNoticeNo = "P2",
                    ),
                ),
            )

        val row = findRow("UNRESOLVED", "00")
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(row["notice_name"]).isEqualTo("새 번호가 확인된 재공고")
        assertThat(row["previous_bid_notice_no"]).isEqualTo("P2")
        assertThat(row["previous_bid_notice_id"]).isNull()
    }

    @Test
    @DisplayName("공고 저장은 공사 3개와 물품·용역 4개 공개 checklist를 만들고 재수집에도 그대로 둔다")
    fun upsertAll_activeNotices_ensuresBusinessTypeChecklistWithoutReplayMutation() {
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "CHECK-CONSTRUCTION", bidType = BidType.CONSTRUCTION),
                command(bidNtceNo = "CHECK-GOODS", bidType = BidType.GOODS),
                command(bidNtceNo = "CHECK-SERVICE", bidType = BidType.SERVICE),
            ),
        )
        val beforeReplay = publicationRequirements()

        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "CHECK-CONSTRUCTION", bidType = BidType.CONSTRUCTION, noticeName = "재수집 공사"),
                command(bidNtceNo = "CHECK-GOODS", bidType = BidType.GOODS, noticeName = "재수집 물품"),
                command(bidNtceNo = "CHECK-SERVICE", bidType = BidType.SERVICE, noticeName = "재수집 용역"),
            ),
        )

        assertThat(beforeReplay.groupBy { it["bid_ntce_no"] }.mapValues { it.value.map { row -> row["requirement_type"] } })
            .containsEntry("CHECK-CONSTRUCTION", listOf("BASE_AMOUNT", "LICENSE_LIMIT", "PARTICIPATION_REGION"))
            .containsEntry("CHECK-GOODS", listOf("BASE_AMOUNT", "LICENSE_LIMIT", "PARTICIPATION_REGION", "PURCHASE_ITEM"))
            .containsEntry("CHECK-SERVICE", listOf("BASE_AMOUNT", "LICENSE_LIMIT", "PARTICIPATION_REGION", "PURCHASE_ITEM"))
        assertThat(publicationRequirements()).isEqualTo(beforeReplay)
    }

    @ParameterizedTest
    @EnumSource(value = BidType::class, names = ["GOODS", "SERVICE"])
    @DisplayName("물품·용역 신규 공고는 저장 시각부터 기초금액 재확인을 활성화하고 A는 비적용으로 생성한다")
    fun upsertAll_nonConstructionNotice_activatesBaseAmountAndCreatesNotApplicableAState(bidType: BidType) {
        bidNoticePersistencePort.upsertAll(listOf(command(bidType = bidType)))

        val baseAmountState = findStateRow("bid_notice_base_amount_collection_states", "2024001", "00")
        val aValueState = findStateRow("bid_notice_a_values", "2024001", "00")

        assertThat(baseAmountState["publication_status"]).isEqualTo("UNCHECKED")
        assertThat(baseAmountState["next_check_at"].toInstant()).isEqualTo(FIXED_INSTANT)
        assertThat(aValueState["acquisition_status"]).isEqualTo("NOT_APPLICABLE")
        assertThat(aValueState["is_applicable"]).isEqualTo(false)
        assertThat(aValueState["calculation_status"]).isEqualTo("NOT_REQUESTED")
        assertThat(aValueState["next_check_at"]).isNull()
    }

    @Test
    @DisplayName("공고 재수집은 기존 기초금액과 A 상태를 초기화하지 않는다")
    fun upsertAll_existingNotice_preservesBaseAmountAndAValueStates() {
        bidNoticePersistencePort.upsertAll(listOf(command()))
        jdbcTemplate.update(
            """
            UPDATE bid_notice_base_amount_collection_states
            SET publication_status = 'RECHECK_EXHAUSTED',
                next_check_at = NULL,
                recheck_ended_at = CURRENT_TIMESTAMP,
                recheck_end_reason = '테스트 재확인 종료'
            WHERE bid_notice_id = (
                SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?
            )
            """.trimIndent(),
            "2024001",
            "00",
        )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_a_values
            SET acquisition_status = 'NOT_APPLICABLE',
                is_applicable = FALSE
            WHERE bid_notice_id = (
                SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?
            )
            """.trimIndent(),
            "2024001",
            "00",
        )

        bidNoticePersistencePort.upsertAll(listOf(command(noticeName = "재수집 공고")))

        val baseAmountState = findStateRow("bid_notice_base_amount_collection_states", "2024001", "00")
        val aValueState = findStateRow("bid_notice_a_values", "2024001", "00")
        assertThat(baseAmountState["publication_status"]).isEqualTo("RECHECK_EXHAUSTED")
        assertThat(aValueState["acquisition_status"]).isEqualTo("NOT_APPLICABLE")
        assertThat(aValueState["is_applicable"]).isEqualTo(false)
        assertThat(countStateRows("bid_notice_base_amount_collection_states")).isEqualTo(1)
        assertThat(countStateRows("bid_notice_a_values")).isEqualTo(1)
    }

    @Test
    @DisplayName("기본 상태 생성은 요청한 공고번호와 차수의 정확한 복합 key만 선택한다")
    fun upsertAll_initialStates_selectOnlyExactCompositeKeys() {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status,
                created_at,
                updated_at
            )
            VALUES (?, ?, ?, 'CONSTRUCTION', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """.trimIndent(),
            "CROSS",
            "02",
            "교차 조합 공고",
        )

        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "CROSS", bidNtceOrd = "01"),
                command(bidNtceNo = "OTHER", bidNtceOrd = "02"),
            ),
        )

        assertThat(countStateRows("bid_notice_base_amount_collection_states")).isEqualTo(2)
        assertThat(countStateRows("bid_notice_a_values")).isEqualTo(2)
        assertThat(countStateRowsForNotice("bid_notice_base_amount_collection_states", "CROSS", "02")).isZero()
        assertThat(countStateRowsForNotice("bid_notice_a_values", "CROSS", "02")).isZero()
    }

    @Test
    @DisplayName("A 구성항목 정의는 서로 다른 미승인 필드를 허용하고 같은 필드 후보만 거부한다")
    fun componentDefinitionSchema_reviewCandidates_enforcesFieldUniquenessWithoutNullCodeCollision() {
        val officialSeeds =
            jdbcTemplate.queryForList(
                """
                SELECT
                    component_code,
                    first_detected_source_operation,
                    first_detected_source_payload_id,
                    first_detected_item_index
                FROM bid_notice_a_value_component_definitions
                WHERE review_status = 'APPROVED'
                  AND official_source = '조달청 공식 명세'
                """.trimIndent(),
            )

        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_value_component_definitions (
                component_code,
                source_amount_field,
                review_status
            )
            VALUES (NULL, 'newInsuranceAmt', 'NEEDS_REVIEW')
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_a_value_component_definitions (
                component_code,
                source_amount_field,
                review_status
            )
            VALUES (NULL, 'newSafetyCost', 'NEEDS_REVIEW')
            """.trimIndent(),
        )

        assertThat(officialSeeds).hasSize(8)
        assertThat(officialSeeds).allSatisfy { seed ->
            assertThat(seed["component_code"]).isNotNull()
            assertThat(seed["first_detected_source_operation"]).isNull()
            assertThat(seed["first_detected_source_payload_id"]).isNull()
            assertThat(seed["first_detected_item_index"]).isNull()
        }
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM bid_notice_a_value_component_definitions
                WHERE review_status = 'NEEDS_REVIEW'
                """.trimIndent(),
                Int::class.java,
            ),
        ).isEqualTo(2)
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_a_value_component_definitions (
                    component_code,
                    source_amount_field,
                    review_status
                )
                VALUES (NULL, 'newInsuranceAmt', 'NEEDS_REVIEW')
                """.trimIndent(),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("같은 공고번호와 차수는 목록 필드를 update하되 공식 제한 boolean은 보존한다")
    fun upsertAll_sameNoticeKey_updatesRowWithoutRestrictionBooleans() {
        bidNoticePersistencePort.upsertAll(listOf(command(noticeName = "기존 공고", budgetAmount = Money.wons(1000L))))
        jdbcTemplate.update(
            "UPDATE bid_notices SET is_local_restricted = true, is_industry_restricted = true WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            "2024001",
            "00",
        )

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        noticeName = "수정 공고",
                        budgetAmount = Money.wons(2000L),
                        sourceVersionAt = OffsetDateTime.parse("2026-07-29T10:00:00+09:00"),
                    ),
                ),
            )
        val row = findRow("2024001", "00")
        val count = countRows()

        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(count).isEqualTo(1)
        assertThat(row["notice_name"]).isEqualTo("수정 공고")
        assertThat(row["budget_amount"]).isEqualTo(2000L)
        assertThat(row["is_local_restricted"]).isEqualTo(true)
        assertThat(row["is_industry_restricted"]).isEqualTo(true)
    }

    @Test
    @DisplayName("신규 공고의 제한 boolean은 공식 보강 수집 전 DB 기본값 false를 사용한다")
    fun upsertAll_newNotice_usesRestrictionPlaceholderDefaults() {
        bidNoticePersistencePort.upsertAll(listOf(command()))

        val row = findRow("2024001", "00")

        assertThat(row["is_local_restricted"]).isEqualTo(false)
        assertThat(row["is_industry_restricted"]).isEqualTo(false)
    }

    @Test
    @DisplayName("기존 활성 공고의 업무 유형은 더 최신 원문이어도 변경할 수 없다")
    fun upsertAll_sameKeyWithDifferentBusinessType_rejectsNewerVersion() {
        val originalVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(command(noticeName = "공사 원본", bidType = BidType.CONSTRUCTION, sourceVersionAt = originalVersion)),
        )

        assertThatThrownBy {
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        noticeName = "물품으로 변경 시도",
                        bidType = BidType.GOODS,
                        sourceVersionAt = originalVersion.plusSeconds(1),
                    ),
                ),
            )
        }.isInstanceOf(BidNoticeBusinessTypeConflictException::class.java)

        val row = findRow("2024001", "00")
        assertThat(row["notice_name"]).isEqualTo("공사 원본")
        assertThat(row["bid_type"]).isEqualTo(BidType.CONSTRUCTION.name)
        assertThat(row["source_version_at"].toInstant()).isEqualTo(originalVersion.toInstant())
    }

    @Test
    @DisplayName("batch 중 한 공고의 업무 유형이 충돌하면 앞선 신규 공고도 함께 rollback된다")
    fun upsertAll_batchBusinessTypeConflict_rollsBackNewNotice() {
        bidNoticePersistencePort.upsertAll(
            listOf(command(bidNtceNo = "CONFLICT", bidType = BidType.CONSTRUCTION)),
        )

        assertThatThrownBy {
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(bidNtceNo = "NEW-BEFORE-CONFLICT", bidType = BidType.SERVICE),
                    command(bidNtceNo = "CONFLICT", bidType = BidType.GOODS),
                ),
            )
        }.isInstanceOf(BidNoticeBusinessTypeConflictException::class.java)

        assertThat(countRows()).isEqualTo(1)
        assertThat(bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("NEW-BEFORE-CONFLICT", "00")).isNull()
        assertThat(findRow("CONFLICT", "00")["bid_type"]).isEqualTo(BidType.CONSTRUCTION.name)
    }

    @Test
    @DisplayName("같거나 오래된 원본 버전은 정상 no-op으로 집계하고 최신 공고를 보존한다")
    fun upsertAll_equalAndOlderVersions_preserveLatestAsUnchanged() {
        val latestVersion = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    noticeName = "최신 공고",
                    sourceVersionAt = latestVersion,
                    status = BidNoticeStatus.MODIFIED,
                    noticeChangedAt = latestVersion,
                    changeReason = "최신 사유",
                    amountMetadata = BidNoticeAmountMetadata(budgetAmount = Money.wons(300L)),
                    procedureMetadata = BidNoticeProcedureMetadata(referenceNumber = "LATEST-REF"),
                ),
            ),
        )

        val equalResult =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        noticeName = "같은 버전의 다른 내용",
                        sourceVersionAt = latestVersion,
                        status = BidNoticeStatus.CANCELLED,
                        noticeChangedAt = latestVersion.minusHours(1),
                        changeReason = "같은 버전 사유",
                        amountMetadata = BidNoticeAmountMetadata(budgetAmount = Money.wons(200L)),
                        procedureMetadata = BidNoticeProcedureMetadata(referenceNumber = "EQUAL-REF"),
                    ),
                ),
            )
        val olderResult =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        noticeName = "과거 공고",
                        sourceVersionAt = latestVersion.minusSeconds(1),
                        status = BidNoticeStatus.CANCELLED,
                        noticeChangedAt = latestVersion.minusHours(2),
                        changeReason = "과거 사유",
                        amountMetadata = BidNoticeAmountMetadata(budgetAmount = Money.wons(100L)),
                        procedureMetadata = BidNoticeProcedureMetadata(referenceNumber = "OLDER-REF"),
                    ),
                ),
            )

        assertThat(equalResult.insertedCount).isZero()
        assertThat(equalResult.updatedCount).isZero()
        assertThat(equalResult.unchangedCount).isOne()
        assertThat(olderResult.insertedCount).isZero()
        assertThat(olderResult.updatedCount).isZero()
        assertThat(olderResult.unchangedCount).isOne()
        val row = findRow("2024001", "00")
        assertThat(row["notice_name"]).isEqualTo("최신 공고")
        assertThat(row["source_version_at"].toInstant()).isEqualTo(latestVersion.toInstant())
        assertThat(row["status"]).isEqualTo(BidNoticeStatus.MODIFIED.name)
        assertThat(row["notice_changed_at"].toInstant()).isEqualTo(latestVersion.toInstant())
        assertThat(row["change_reason"]).isEqualTo("최신 사유")
        assertThat(row["budget_amount"]).isEqualTo(300L)
        assertThat(row["reference_number"]).isEqualTo("LATEST-REF")
    }

    @Test
    @DisplayName("더 최신 등록공고는 이전 상태를 NORMAL로 바꾸고 정정 정보를 null로 제거한다")
    fun upsertAll_newerNormalNotice_clearsPreviousChangeMetadata() {
        val changedVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    sourceVersionAt = changedVersion,
                    status = BidNoticeStatus.MODIFIED,
                    noticeChangedAt = changedVersion,
                    changeReason = "이전 사유",
                ),
            ),
        )

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        sourceVersionAt = changedVersion.plusSeconds(1),
                        status = BidNoticeStatus.NORMAL,
                    ),
                ),
            )

        val row = findRow("2024001", "00")
        assertThat(result.updatedCount).isOne()
        assertThat(row["status"]).isEqualTo(BidNoticeStatus.NORMAL.name)
        assertThat(row["notice_changed_at"]).isNull()
        assertThat(row["change_reason"]).isNull()
    }

    @Test
    @DisplayName("기존 공고의 원본 버전이 null이면 최초 유효 버전으로 갱신한다")
    fun upsertAll_existingNullSourceVersion_acceptsFirstKnownVersion() {
        bidNoticePersistencePort.upsertAll(listOf(command(noticeName = "버전 미상")))
        jdbcTemplate.update(
            "UPDATE bid_notices SET source_version_at = NULL WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            "2024001",
            "00",
        )
        val sourceVersion = OffsetDateTime.parse("2026-07-29T08:00:00+09:00")

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(command(noticeName = "버전 확인", sourceVersionAt = sourceVersion)),
            )

        assertThat(result.updatedCount).isOne()
        assertThat(result.unchangedCount).isZero()
        assertThat(findRow("2024001", "00")["notice_name"]).isEqualTo("버전 확인")
        assertThat(findRow("2024001", "00")["source_version_at"].toInstant()).isEqualTo(sourceVersion.toInstant())
    }

    @Test
    @DisplayName("insert update equal older가 섞인 batch는 건수와 활성 공고 key를 정확히 반환한다")
    fun upsertAll_mixedFreshness_returnsExactCountsAndActiveKeys() {
        val baseVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "UPDATE", noticeName = "update-before", sourceVersionAt = baseVersion),
                command(bidNtceNo = "EQUAL", noticeName = "equal-before", sourceVersionAt = baseVersion),
                command(bidNtceNo = "OLDER", noticeName = "older-before", sourceVersionAt = baseVersion),
            ),
        )

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(bidNtceNo = "NEW", noticeName = "new", sourceVersionAt = baseVersion),
                    command(
                        bidNtceNo = "UPDATE",
                        noticeName = "update-after",
                        sourceVersionAt = baseVersion.plusSeconds(1),
                    ),
                    command(bidNtceNo = "EQUAL", noticeName = "equal-after", sourceVersionAt = baseVersion),
                    command(
                        bidNtceNo = "OLDER",
                        noticeName = "older-after",
                        sourceVersionAt = baseVersion.minusSeconds(1),
                    ),
                ),
            )

        assertThat(result.insertedCount).isOne()
        assertThat(result.updatedCount).isOne()
        assertThat(result.unchangedCount).isEqualTo(2)
        assertThat(result.totalCount).isEqualTo(4)
        assertThat(result.activeNoticeKeys)
            .containsExactlyInAnyOrder(
                BidNoticeSourceKey("NEW", "00"),
                BidNoticeSourceKey("UPDATE", "00"),
                BidNoticeSourceKey("EQUAL", "00"),
                BidNoticeSourceKey("OLDER", "00"),
            )
        assertThat(findRow("UPDATE", "00")["notice_name"]).isEqualTo("update-after")
        assertThat(findRow("EQUAL", "00")["notice_name"]).isEqualTo("equal-before")
        assertThat(findRow("OLDER", "00")["notice_name"]).isEqualTo("older-before")
    }

    @Test
    @DisplayName("최신 갱신이 row lock을 가진 동안 대기한 과거 버전은 commit 후 no-op한다")
    fun upsertAll_olderVersionBlockedByNewerTransaction_noOpsAfterNewerCommit() {
        val baselineVersion = OffsetDateTime.parse("2026-07-29T08:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    bidNtceNo = "CONCURRENT",
                    noticeName = "기존",
                    sourceVersionAt = baselineVersion,
                ),
            ),
        )

        val executor = Executors.newFixedThreadPool(2)
        val newerUpdated = CountDownLatch(1)
        val releaseNewerCommit = CountDownLatch(1)
        val olderBackendPid = CompletableFuture<Int>()
        val allowOlderWrite = CountDownLatch(1)
        val newerVersion = OffsetDateTime.parse("2026-07-29T10:00:00+09:00")
        val olderVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        val newer =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    val result =
                        bidNoticePersistencePort.upsertAll(
                            listOf(
                                command(
                                    bidNtceNo = "CONCURRENT",
                                    noticeName = "최신",
                                    sourceVersionAt = newerVersion,
                                    status = BidNoticeStatus.MODIFIED,
                                    noticeChangedAt = newerVersion,
                                    changeReason = "최신 사유",
                                    amountMetadata = BidNoticeAmountMetadata(vatAmount = Money.wons(30L)),
                                    procedureMetadata = BidNoticeProcedureMetadata(referenceNumber = "NEWER-REF"),
                                ),
                            ),
                        )
                    check(result.updatedCount == 1)
                    newerUpdated.countDown()
                    check(releaseNewerCommit.await(30, TimeUnit.SECONDS))
                }
            }
        val older: Future<BidNoticeUpsertResult?> =
            executor.submit<BidNoticeUpsertResult?> {
                TransactionTemplate(transactionManager).execute {
                    val backendPid =
                        requireNotNull(
                            jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java),
                        )
                    olderBackendPid.complete(backendPid)
                    check(allowOlderWrite.await(30, TimeUnit.SECONDS))
                    bidNoticePersistencePort.upsertAll(
                        listOf(
                            command(
                                bidNtceNo = "CONCURRENT",
                                noticeName = "과거",
                                sourceVersionAt = olderVersion,
                                status = BidNoticeStatus.CANCELLED,
                                noticeChangedAt = olderVersion,
                                changeReason = "과거 사유",
                                amountMetadata = BidNoticeAmountMetadata(vatAmount = Money.wons(20L)),
                                procedureMetadata = BidNoticeProcedureMetadata(referenceNumber = "OLDER-REF"),
                            ),
                        ),
                    )
                }
            }

        try {
            assertThat(newerUpdated.await(5, TimeUnit.SECONDS)).isTrue()
            val backendPid = olderBackendPid.get(5, TimeUnit.SECONDS)
            allowOlderWrite.countDown()
            assertThat(awaitBidNoticeWriteLockWait(backendPid)).isTrue()

            releaseNewerCommit.countDown()
            newer.get(5, TimeUnit.SECONDS)
            val olderResult = requireNotNull(older.get(5, TimeUnit.SECONDS))
            assertThat(olderResult.insertedCount).isZero()
            assertThat(olderResult.updatedCount).isZero()
            assertThat(olderResult.unchangedCount).isOne()
        } finally {
            allowOlderWrite.countDown()
            releaseNewerCommit.countDown()
            executor.shutdownNow()
        }

        val row = findRow("CONCURRENT", "00")
        assertThat(row["notice_name"]).isEqualTo("최신")
        assertThat(row["source_version_at"].toInstant()).isEqualTo(newerVersion.toInstant())
        assertThat(row["status"]).isEqualTo(BidNoticeStatus.MODIFIED.name)
        assertThat(row["notice_changed_at"].toInstant()).isEqualTo(newerVersion.toInstant())
        assertThat(row["change_reason"]).isEqualTo("최신 사유")
        assertThat(row["vat_amount"]).isEqualTo(30L)
        assertThat(row["reference_number"]).isEqualTo("NEWER-REF")
    }

    @Test
    @DisplayName("같은 공고의 다른 업무 유형 갱신이 row lock을 기다려도 commit 후 유형 변경을 거부한다")
    fun upsertAll_differentBusinessTypeBlockedByUpdate_rejectsAfterCommit() {
        val baselineVersion = OffsetDateTime.parse("2026-07-29T08:00:00+09:00")
        val latestVersion = baselineVersion.plusHours(1)
        bidNoticePersistencePort.upsertAll(
            listOf(command(bidNtceNo = "TYPE-RACE", noticeName = "기존 공사", sourceVersionAt = baselineVersion)),
        )

        val executor = Executors.newFixedThreadPool(2)
        val holderUpdated = CountDownLatch(1)
        val releaseHolder = CountDownLatch(1)
        val contenderPid = CompletableFuture<Int>()
        val startContender = CountDownLatch(1)
        val holder =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    bidNoticePersistencePort.upsertAll(
                        listOf(
                            command(
                                bidNtceNo = "TYPE-RACE",
                                noticeName = "최신 공사",
                                sourceVersionAt = latestVersion,
                            ),
                        ),
                    )
                    holderUpdated.countDown()
                    check(releaseHolder.await(30, TimeUnit.SECONDS))
                }
            }
        val contender =
            executor.submit<Throwable?> {
                try {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        contenderPid.complete(
                            requireNotNull(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)),
                        )
                        check(startContender.await(30, TimeUnit.SECONDS))
                        bidNoticePersistencePort.upsertAll(
                            listOf(
                                command(
                                    bidNtceNo = "TYPE-RACE",
                                    noticeName = "물품 변경",
                                    bidType = BidType.GOODS,
                                    sourceVersionAt = latestVersion.plusSeconds(1),
                                ),
                            ),
                        )
                    }
                    null
                } catch (throwable: Throwable) {
                    throwable
                }
            }

        try {
            assertThat(holderUpdated.await(5, TimeUnit.SECONDS)).isTrue()
            val backendPid = contenderPid.get(5, TimeUnit.SECONDS)
            startContender.countDown()
            assertThat(awaitBidNoticeWriteLockWait(backendPid)).isTrue()
            releaseHolder.countDown()
            holder.get(5, TimeUnit.SECONDS)
            assertThat(contender.get(5, TimeUnit.SECONDS))
                .isInstanceOf(BidNoticeBusinessTypeConflictException::class.java)
        } finally {
            startContender.countDown()
            releaseHolder.countDown()
            executor.shutdownNow()
        }

        val row = findRow("TYPE-RACE", "00")
        assertThat(row["notice_name"]).isEqualTo("최신 공사")
        assertThat(row["bid_type"]).isEqualTo(BidType.CONSTRUCTION.name)
        assertThat(row["source_version_at"].toInstant()).isEqualTo(latestVersion.toInstant())
    }

    @Test
    @DisplayName("같은 공고번호라도 차수가 다르면 별도 row로 insert된다")
    fun upsertAll_sameNoticeNoDifferentOrder_insertsSeparateRows() {
        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(bidNtceNo = "2024001", bidNtceOrd = "00"),
                    command(bidNtceNo = "2024001", bidNtceOrd = "01"),
                ),
            )

        assertThat(result.insertedCount).isEqualTo(2)
        assertThat(result.updatedCount).isZero()
        assertThat(countRows()).isEqualTo(2)
    }

    @Test
    @DisplayName("복수 차수 공고는 공고번호와 차수로 정확히 단건 조회된다")
    fun findByBidNtceNoAndBidNtceOrd_multipleOrders_returnsExactOrder() {
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceOrd = "00", noticeName = "최초 공고"),
                command(bidNtceOrd = "01", noticeName = "변경 공고"),
            ),
        )

        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("2024001", "01")

        assertThat(found?.bidNtceOrd).isEqualTo("01")
        assertThat(found?.noticeName).isEqualTo("변경 공고")
    }

    @Test
    @DisplayName("같은 공고번호의 다른 차수가 있어도 존재하지 않는 차수는 null을 반환한다")
    fun findByBidNtceNoAndBidNtceOrd_missingOrder_returnsNull() {
        bidNoticePersistencePort.upsertAll(listOf(command(bidNtceOrd = "00")))

        val found = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("2024001", "99")

        assertThat(found).isNull()
    }

    @Test
    @DisplayName("요청한 차수가 soft-delete되면 같은 번호의 active 차수로 대체하지 않는다")
    fun findByBidNtceNoAndBidNtceOrd_softDeletedOrder_returnsNullWithoutSubstitution() {
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceOrd = "00", noticeName = "active 공고"),
                command(bidNtceOrd = "01", noticeName = "삭제 공고"),
            ),
        )
        jdbcTemplate.update(
            "UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            "2024001",
            "01",
        )

        val deletedOrder = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("2024001", "01")
        val activeOrder = bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("2024001", "00")

        assertThat(deletedOrder).isNull()
        assertThat(activeOrder?.noticeName).isEqualTo("active 공고")
    }

    @Test
    @DisplayName("빈 command 목록은 DB를 변경하지 않고 빈 결과를 반환한다")
    fun upsertAll_emptyCommands_returnsEmptyResultWithoutRows() {
        val result = bidNoticePersistencePort.upsertAll(emptyList())

        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(countRows()).isZero()
    }

    @Test
    @DisplayName("한 batch의 동일 key는 배열 순서로 임의 선택하지 않는다")
    fun upsertAll_duplicateKeyInBatch_rejectsAmbiguousCommands() {
        assertThatThrownBy {
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(noticeName = "첫 번째 공고"),
                    command(noticeName = "마지막 공고", budgetAmount = Money.wons(3000L)),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(countRows()).isZero()
    }

    @Test
    @DisplayName("batch upsert 중 제약 위반이 발생하면 앞선 저장도 롤백된다")
    fun upsertAll_constraintViolation_rollsBackEntireBatch() {
        val commands =
            listOf(
                command(bidNtceNo = "VALID", noticeName = "정상 공고"),
                command(bidNtceNo = "INVALID", noticeName = "가".repeat(501)),
            )

        assertThatThrownBy { bidNoticePersistencePort.upsertAll(commands) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(countRows()).isZero()
    }

    @Test
    @DisplayName("기존 row update 후 제약 위반이 발생하면 원래 값으로 롤백된다")
    fun upsertAll_updateThenConstraintViolation_restoresOriginalRow() {
        bidNoticePersistencePort.upsertAll(listOf(command(bidNtceNo = "EXISTING", noticeName = "원래 공고")))
        val commands =
            listOf(
                command(bidNtceNo = "EXISTING", noticeName = "수정 공고"),
                command(bidNtceNo = "INVALID", noticeName = "가".repeat(501)),
            )

        assertThatThrownBy { bidNoticePersistencePort.upsertAll(commands) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(countRows()).isEqualTo(1)
        assertThat(findRow("EXISTING", "00")["notice_name"]).isEqualTo("원래 공고")
    }

    @Test
    @DisplayName("정정 사유 4000자 초과로 update가 실패하면 기존 상태·정정 정보를 롤백한다")
    fun upsertAll_changeReasonOverLimit_restoresOriginalMetadata() {
        val originalVersion = OffsetDateTime.parse("2026-07-29T09:00:00+09:00")
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    sourceVersionAt = originalVersion,
                    status = BidNoticeStatus.MODIFIED,
                    noticeChangedAt = originalVersion,
                    changeReason = "원래 사유",
                ),
            ),
        )

        assertThatThrownBy {
            bidNoticePersistencePort.upsertAll(
                listOf(
                    command(
                        sourceVersionAt = originalVersion.plusSeconds(1),
                        status = BidNoticeStatus.CANCELLED,
                        noticeChangedAt = originalVersion.plusSeconds(1),
                        changeReason = "가".repeat(4_001),
                    ),
                ),
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val row = findRow("2024001", "00")
        assertThat(row["status"]).isEqualTo(BidNoticeStatus.MODIFIED.name)
        assertThat(row["notice_changed_at"].toInstant()).isEqualTo(originalVersion.toInstant())
        assertThat(row["change_reason"]).isEqualTo("원래 사유")
    }

    @Test
    @DisplayName("repository bean은 transaction advisor를 가진 Spring AOP proxy이다")
    fun repositoryBean_springContext_hasTransactionAdvisor() {
        assertThat(AopUtils.isAopProxy(bidNoticePersistencePort)).isTrue()

        val advices = (bidNoticePersistencePort as Advised).advisors.map { it.advice }
        assertThat(advices).anyMatch { it is TransactionInterceptor }
    }

    @Test
    @DisplayName("전체 공고 필드는 insert와 domain 조회에서 보존된다")
    fun upsertAll_completeCommand_roundTripsAllFields() {
        val completeCommand = completeCommand()

        bidNoticePersistencePort.upsertAll(listOf(completeCommand))

        val found =
            requireNotNull(
                bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd(
                    completeCommand.bidNtceNo,
                    completeCommand.bidNtceOrd,
                ),
            )
        assertThat(found.bidNtceOrd).isEqualTo(completeCommand.bidNtceOrd)
        assertThat(found.noticeName).isEqualTo(completeCommand.noticeName)
        assertThat(found.bidType).isEqualTo(BidType.SERVICE)
        assertThat(found.status).isEqualTo(BidNoticeStatus.MODIFIED)
        assertThat(found.noticePublishedAt).isEqualTo(completeCommand.noticePublishedAt?.toLocalDateTime())
        assertThat(found.bidQualificationRegistrationDeadlineAt)
            .isEqualTo(completeCommand.bidQualificationRegistrationDeadlineAt?.toLocalDateTime())
        assertThat(found.noticeChangedAt).isEqualTo(completeCommand.noticeChangedAt?.toLocalDateTime())
        assertThat(found.changeReason).isEqualTo(completeCommand.changeReason)
        assertThat(found.bidBeginDate).isEqualTo(completeCommand.bidBeginDate)
        assertThat(found.bidEndDate).isEqualTo(completeCommand.bidEndDate)
        assertThat(found.openDate).isEqualTo(completeCommand.openDate)
        assertThat(found.orderAgencyName).isEqualTo(completeCommand.orderAgencyName)
        assertThat(found.demandAgencyName).isEqualTo(completeCommand.demandAgencyName)
        assertThat(found.orderingRegionName).isEqualTo(completeCommand.orderingRegionName)
        assertThat(found.amountMetadata).isEqualTo(completeCommand.amountMetadata)
        assertThat(found.contractMethod).isEqualTo(completeCommand.contractMethod)
        assertThat(found.successfulBidMethod).isEqualTo(completeCommand.successfulBidMethod)
        assertThat(found.lowerBoundRate).isEqualByComparingTo(completeCommand.lowerBoundRate)
        assertThat(found.isLocalRestricted).isFalse()
        assertThat(found.isIndustryRestricted).isFalse()
        assertThat(found.isSiteExplanationRequired).isTrue()
        assertThat(found.isPqRequired).isTrue()
        assertThat(found.eligibilityMetadata).isEqualTo(completeCommand.eligibilityMetadata)
        assertThat(found.isDetailedBid).isTrue()
        assertThat(found.bidMethod).isEqualTo(completeCommand.bidMethod)
        assertThat(found.jointSupplyMetadata).isEqualTo(completeCommand.jointSupplyMetadata)
        assertThat(found.noticeUrl).isEqualTo(completeCommand.noticeUrl)
    }

    @Test
    @DisplayName("기존 공고 update는 created_at을 유지하고 updated_at만 갱신한다")
    fun upsertAll_existingNotice_preservesCreatedAtAndUpdatesUpdatedAt() {
        bidNoticePersistencePort.upsertAll(listOf(command()))
        val oldTimestamp = OffsetDateTime.parse("2025-01-01T00:00:00Z")
        jdbcTemplate.update(
            "UPDATE bid_notices SET created_at = ?, updated_at = ? WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            oldTimestamp,
            oldTimestamp,
            "2024001",
            "00",
        )

        bidNoticePersistencePort.upsertAll(
            listOf(
                command(
                    noticeName = "수정 공고",
                    sourceVersionAt = OffsetDateTime.parse("2026-07-29T10:00:00+09:00"),
                ),
            ),
        )

        val row = findRow("2024001", "00")
        assertThat(row["created_at"].toInstant()).isEqualTo(oldTimestamp.toInstant())
        assertThat(row["updated_at"].toInstant()).isEqualTo(FIXED_INSTANT)
    }

    @Test
    @DisplayName("soft-delete된 공고를 upsert해도 삭제 상태를 복원하지 않는다")
    fun upsertAll_softDeletedNotice_keepsDeletedAndExcludedFromActiveReads() {
        bidNoticePersistencePort.upsertAll(listOf(command(noticeName = "삭제 전 공고")))
        jdbcTemplate.update("DELETE FROM bid_notice_base_amount_collection_states")
        jdbcTemplate.update("DELETE FROM bid_notice_a_values")
        jdbcTemplate.update(
            "UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            "2024001",
            "00",
        )

        val result =
            bidNoticePersistencePort.upsertAll(
                listOf(command(noticeName = "삭제 후 수정 공고", bidType = BidType.GOODS)),
            )

        val row = findRow("2024001", "00")
        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(result.unchangedCount).isEqualTo(1)
        assertThat(result.activeNoticeKeys).isEmpty()
        assertThat(row["notice_name"]).isEqualTo("삭제 전 공고")
        assertThat(row["deleted_at"]).isNotNull()
        assertThat(bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("2024001", "00")).isNull()
        assertThat(countStateRows("bid_notice_base_amount_collection_states")).isZero()
        assertThat(countStateRows("bid_notice_a_values")).isZero()
    }

    @Test
    @DisplayName("active 조회는 deleted_at이 없는 공고만 반환한다")
    fun findByBidNtceNoInAndBidNtceOrdIn_excludesSoftDeletedRows() {
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "2024001", bidNtceOrd = "00"),
                command(bidNtceNo = "2024001", bidNtceOrd = "01"),
            ),
        )
        jdbcTemplate.update(
            "UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            "2024001",
            "00",
        )

        val found = bidNoticePersistencePort.findByBidNtceNoInAndBidNtceOrdIn(listOf("2024001"), listOf("00", "01"))

        assertThat(found).hasSize(1)
        assertThat(found.single().bidNtceOrd).isEqualTo("01")
    }

    @Test
    @DisplayName("조회 API는 빈 입력을 빈 결과로 반환하고 soft-delete된 공고를 제외한다")
    fun findMethods_emptyAndSoftDeletedInput_returnOnlyActiveRows() {
        bidNoticePersistencePort.upsertAll(
            listOf(
                command(bidNtceNo = "ACTIVE", bidNtceOrd = "00"),
                command(bidNtceNo = "DELETED", bidNtceOrd = "00"),
            ),
        )
        jdbcTemplate.update("UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_ntce_no = ?", "DELETED")

        assertThat(bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("ACTIVE", "00")).isNotNull()
        assertThat(bidNoticePersistencePort.findByBidNtceNoAndBidNtceOrd("DELETED", "00")).isNull()
        assertThat(bidNoticePersistencePort.findByBidNtceNoIn(emptyList())).isEmpty()
        assertThat(bidNoticePersistencePort.findByBidNtceNoIn(listOf("ACTIVE", "DELETED")))
            .extracting<String> { it.bidNtceNo }
            .containsExactly("ACTIVE")
        assertThat(bidNoticePersistencePort.findByBidNtceNoInAndBidNtceOrdIn(emptyList(), listOf("00"))).isEmpty()
        assertThat(bidNoticePersistencePort.findByBidNtceNoInAndBidNtceOrdIn(listOf("ACTIVE"), emptyList())).isEmpty()
    }

    @Test
    fun upsertAll_deadlineBasis_preservesSameDeadlineAndResetsOnlyRealChanges() {
        val clock = ReminderClock()
        val sqls = CopyOnWriteArrayList<String>()
        val adapter = reminderAdapter(clock, sqls)
        val first = command().copy(bidEndDate = LocalDateTime.of(2026, 8, 10, 18, 0, 0, 123456000))

        fun save(value: BidNoticeUpsertCommand): BidNoticeUpsertResult =
            requireNotNull(TransactionTemplate(transactionManager).execute { adapter.upsertAll(listOf(value)) })

        assertThat(save(first).insertedCount).isOne()
        assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(FIXED_INSTANT)
        clock.now.set(FIXED_INSTANT.plusSeconds(60))
        val titleOnly = first.copy(noticeName = "제목만 변경", sourceVersionAt = first.sourceVersionAt.plusHours(1))
        assertThat(save(titleOnly).updatedCount).isOne()
        assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(FIXED_INSTANT)

        // 더 작은 정밀도의 차이는 DB에 저장되는 같은 마감 시각이다.
        val sameDatabaseDeadline =
            titleOnly.copy(
                bidEndDate = first.bidEndDate!!.plusNanos(100),
                sourceVersionAt = first.sourceVersionAt.plusHours(2),
            )
        assertThat(save(sameDatabaseDeadline).updatedCount).isOne()
        assertThat(findRow("2024001", "00")["bid_end_date"].toInstant())
            .isEqualTo(first.bidEndDate.atZone(clock.zone).toInstant())
        assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(FIXED_INSTANT)
        for (stale in listOf(sameDatabaseDeadline, first)) {
            val result = save(stale.copy(bidEndDate = first.bidEndDate.plusDays(1)))
            assertThat(result.updatedCount).isZero()
            assertThat(result.unchangedCount).isOne()
            assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(FIXED_INSTANT)
        }

        val changed = first.copy(bidEndDate = first.bidEndDate.plusDays(1), sourceVersionAt = first.sourceVersionAt.plusHours(3))
        assertThat(save(changed).updatedCount).isOne()
        assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(clock.now.get())
        assertThat(save(changed.copy(bidEndDate = null, sourceVersionAt = first.sourceVersionAt.plusHours(4))).updatedCount).isOne()
        assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"]).isNull()
        clock.now.set(FIXED_INSTANT.plusSeconds(120))
        assertThat(save(first.copy(sourceVersionAt = first.sourceVersionAt.plusHours(5))).updatedCount).isOne()
        assertThat(findRow("2024001", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(clock.now.get())

        val updateSql = sqls.first { it.startsWith("update", ignoreCase = true) && it.contains("deadline_reminder_eligible_from") }
        assertThat(updateSql).contains("is distinct from", "case", "else", "timestamp(6) with time zone")
        assertThat(updateSql).contains("\"bid_end_date\" = ", "\"bid_notices\".\"bid_end_date\" is distinct from")
        assertThat(updateSql).contains("\"source_version_at\" is null", "\"source_version_at\" <")
        println("MAT176_DEADLINE_UPDATE_SQL=$updateSql")
    }

    @Test
    fun upsertAll_deadlineBasis_mixedBatchKeepsCountsAndUnknownDeadline() {
        val clock = ReminderClock()
        val adapter = reminderAdapter(clock)
        val deadline = LocalDateTime.of(2026, 8, 10, 18, 0)
        val old = command(bidNtceNo = "BASIS-UPDATE").copy(bidEndDate = deadline)
        val equal = command(bidNtceNo = "BASIS-EQUAL").copy(bidEndDate = deadline)
        TransactionTemplate(transactionManager).executeWithoutResult { adapter.upsertAll(listOf(old, equal)) }
        clock.now.set(FIXED_INSTANT.plusSeconds(60))
        val result =
            requireNotNull(
                TransactionTemplate(transactionManager).execute {
                    adapter.upsertAll(
                        listOf(
                            old.copy(bidEndDate = deadline.plusHours(1), sourceVersionAt = old.sourceVersionAt.plusHours(1)),
                            equal.copy(bidEndDate = null),
                            command(bidNtceNo = "BASIS-UNKNOWN"),
                        ),
                    )
                },
            )
        assertThat(result.insertedCount).isOne()
        assertThat(result.updatedCount).isOne()
        assertThat(result.unchangedCount).isOne()
        assertThat(result.appliedNoticeKeys).containsExactlyInAnyOrder(old.key, BidNoticeSourceKey("BASIS-UNKNOWN", "00"))
        assertThat(findRow("BASIS-UPDATE", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(clock.now.get())
        assertThat(findRow("BASIS-EQUAL", "00")["deadline_reminder_eligible_from"].toInstant()).isEqualTo(FIXED_INSTANT)
        assertThat(findRow("BASIS-UNKNOWN", "00")["deadline_reminder_eligible_from"]).isNull()
    }

    @Test
    fun upsertAll_deadlineBasis_usesClockAfterObservedPostgresRowLockWait() {
        val clock = ReminderClock()
        val adapter = reminderAdapter(clock)
        val original = command(bidNtceNo = "BASIS-LOCK").copy(bidEndDate = LocalDateTime.of(2026, 8, 10, 18, 0))
        TransactionTemplate(transactionManager).executeWithoutResult { adapter.upsertAll(listOf(original)) }
        clock.reads.clear()
        val executor = Executors.newSingleThreadExecutor()
        val backendPid = CompletableFuture<Int>()
        var future: Future<BidNoticeUpsertResult?>? = null
        val afterWait = FIXED_INSTANT.plusSeconds(300)
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbcTemplate.queryForObject("SELECT id FROM bid_notices WHERE bid_ntce_no = 'BASIS-LOCK' FOR UPDATE", Long::class.java)
                future =
                    executor.submit<BidNoticeUpsertResult?> {
                        TransactionTemplate(transactionManager).execute {
                            backendPid.complete(requireNotNull(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Int::class.java)))
                            adapter.upsertAll(
                                listOf(
                                    original.copy(
                                        bidEndDate = original.bidEndDate!!.plusDays(1),
                                        sourceVersionAt = original.sourceVersionAt.plusHours(1),
                                    ),
                                ),
                            )
                        }
                    }
                val pid = backendPid.get(5, TimeUnit.SECONDS)
                assertThat(awaitBidNoticeWriteLockWait(pid)).isTrue()
                assertThat(clock.reads).containsExactly(FIXED_INSTANT)
                // DB가 실제로 잠금을 기다리는 것을 확인한 뒤 시각을 진행하고 holder transaction을 commit한다.
                clock.now.set(afterWait)
                println("MAT176_DEADLINE_LOCK_OBSERVED=true savedAt=$FIXED_INSTANT afterWait=$afterWait")
            }
            assertThat(requireNotNull(future).get(10, TimeUnit.SECONDS)!!.updatedCount).isOne()
            assertThat(clock.reads).containsExactly(FIXED_INSTANT, afterWait)
            val row = findRow("BASIS-LOCK", "00")
            assertThat(row["updated_at"].toInstant()).isEqualTo(FIXED_INSTANT)
            assertThat(row["deadline_reminder_eligible_from"].toInstant()).isEqualTo(afterWait)
        } finally {
            executor.shutdown()
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun reminderAdapter(
        clock: Clock,
        sqls: MutableList<String> = CopyOnWriteArrayList(),
    ): BidNoticePersistenceAdapter {
        val listener =
            object : ExecuteListener {
                override fun executeStart(ctx: ExecuteContext) {
                    sqls.addAll(ctx.batchSQL().filterNotNull())
                    ctx.sql()?.let { sqls.add(it) }
                }
            }
        val observedDsl = DSL.using(dsl.configuration().deriveAppending(DefaultExecuteListenerProvider(listener)))
        return BidNoticePersistenceAdapter(observedDsl, clock, userPublicationStore)
    }

    private class ReminderClock(
        val now: AtomicReference<Instant> = AtomicReference(FIXED_INSTANT),
        private val clockZone: ZoneId = ZoneId.of("Asia/Seoul"),
    ) : Clock() {
        val reads = CopyOnWriteArrayList<Instant>()

        override fun getZone(): ZoneId = clockZone

        override fun withZone(zone: ZoneId): Clock = ReminderClock(now, zone)

        override fun instant(): Instant = now.get().also { reads.add(it) }
    }

    private fun detailCommand(
        grade: Int?,
        raw: String,
    ): BidNoticeUpsertCommand =
        command().copy(
            contractMethod = ContractMethod.LIMITED,
            contractMethodGrade = grade,
            contractMethodRaw = raw,
            contractMethodDetailSourcePayloadId = insertDetailPayload(),
        )

    private fun insertDetailPayload(payload: String = "{}"): Long =
        jdbcTemplate.queryForObject(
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
            "detail-job-${java.util.UUID.randomUUID()}",
            "detail-raw-${java.util.UUID.randomUUID()}",
            payload,
        )!!

    private fun command(
        bidNtceNo: String = "2024001",
        bidNtceOrd: String = "00",
        noticeName: String = "테스트 공고",
        budgetAmount: Money? = Money.wons(1000L),
        sourceVersionAt: OffsetDateTime = OffsetDateTime.parse("2026-07-29T09:00:00+09:00"),
        bidType: BidType = BidType.CONSTRUCTION,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        noticeChangedAt: OffsetDateTime? = null,
        changeReason: String? = null,
        amountMetadata: BidNoticeAmountMetadata = BidNoticeAmountMetadata(budgetAmount = budgetAmount),
        procedureMetadata: BidNoticeProcedureMetadata = BidNoticeProcedureMetadata(),
        isReannouncement: Boolean = false,
        previousBidNoticeNo: String? = null,
    ): BidNoticeUpsertCommand =
        BidNoticeUpsertCommand(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            sourceVersionAt = sourceVersionAt,
            noticeName = noticeName,
            bidType = bidType,
            status = status,
            noticeChangedAt = noticeChangedAt,
            changeReason = changeReason,
            amountMetadata = amountMetadata,
            procedureMetadata = procedureMetadata,
            isReannouncement = isReannouncement,
            previousBidNoticeNo = previousBidNoticeNo,
        )

    private fun completeCommand(): BidNoticeUpsertCommand =
        BidNoticeUpsertCommand(
            bidNtceNo = "COMPLETE-001",
            bidNtceOrd = "02",
            sourceVersionAt = OffsetDateTime.parse("2026-07-29T09:00:00+09:00"),
            noticeName = "전체 필드 공고",
            bidType = BidType.SERVICE,
            status = BidNoticeStatus.MODIFIED,
            noticePublishedAt = OffsetDateTime.parse("2026-07-29T07:00:00+09:00"),
            bidQualificationRegistrationDeadlineAt = OffsetDateTime.parse("2026-07-29T18:00:00+09:00"),
            noticeChangedAt = OffsetDateTime.parse("2026-07-29T08:30:00+09:00"),
            changeReason = "  전체 필드 원문 사유  ",
            bidBeginDate = LocalDateTime.of(2026, 6, 22, 9, 0),
            bidEndDate = LocalDateTime.of(2026, 6, 23, 18, 0),
            openDate = LocalDateTime.of(2026, 6, 24, 10, 30),
            orderAgencyName = "공고기관",
            demandAgencyName = "수요기관",
            orderingRegionName = "서울특별시",
            amountMetadata =
                BidNoticeAmountMetadata(
                    budgetAmount = Money.wons(100_000L),
                    estimatedPrice = Money.wons(90_000L),
                    vatAmount = Money.wons(9_000L),
                ),
            contractMethod = ContractMethod.LIMITED,
            successfulBidMethod = "적격심사",
            lowerBoundRate = BigDecimal("87.745"),
            isSiteExplanationRequired = true,
            isPqRequired = true,
            eligibilityMetadata =
                BidNoticeEligibilityMetadata(
                    performanceCompetition = true,
                    manufacturingRestrictionRequired = true,
                ),
            isDetailedBid = true,
            bidMethod = "전자입찰",
            jointSupplyMetadata = BidNoticeJointSupplyMetadata(methodName = "공동이행"),
            noticeUrl = "https://example.com/notices/COMPLETE-001",
        )

    private fun findRow(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            bidNtceNo,
            bidNtceOrd,
        )

    private fun countRows(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bid_notices", Int::class.java) ?: 0

    private fun findId(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
                Long::class.java,
                bidNtceNo,
                bidNtceOrd,
            ),
        )

    private fun linkPreviousNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
        previousBidNoticeId: Long,
    ) {
        jdbcTemplate.update(
            "UPDATE bid_notices SET previous_bid_notice_id = ? WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            previousBidNoticeId,
            bidNtceNo,
            bidNtceOrd,
        )
    }

    private fun awaitBidNoticeWriteLockWait(backendPid: Int): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val blocked =
                jdbcTemplate.queryForObject(
                    """
                    SELECT cardinality(pg_blocking_pids(?)) > 0
                    """.trimIndent(),
                    Boolean::class.java,
                    backendPid,
                ) ?: false
            if (blocked) return true
            Thread.sleep(10)
        }
        return false
    }

    private fun findStateRow(
        tableName: String,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT state.*
            FROM $tableName state
            JOIN bid_notices notice ON notice.id = state.bid_notice_id
            WHERE notice.bid_ntce_no = ? AND notice.bid_ntce_ord = ?
            """.trimIndent(),
            bidNtceNo,
            bidNtceOrd,
        )

    private fun countStateRows(tableName: String): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Int::class.java) ?: 0

    private fun countStateRowsForNotice(
        tableName: String,
        bidNtceNo: String,
        bidNtceOrd: String,
    ): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM $tableName state
            JOIN bid_notices notice ON notice.id = state.bid_notice_id
            WHERE notice.bid_ntce_no = ? AND notice.bid_ntce_ord = ?
            """.trimIndent(),
            Int::class.java,
            bidNtceNo,
            bidNtceOrd,
        ) ?: 0

    private fun publicationRequirements(): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            """
            SELECT notice.bid_ntce_no, requirement.requirement_type,
                   requirement.first_attempted_at, requirement.first_outcome,
                   requirement.evidence_kind, requirement.evidence_collection_run_id,
                   requirement.created_at, requirement.updated_at
            FROM bid_notice_user_publication_requirements requirement
            JOIN bid_notices notice ON notice.id = requirement.bid_notice_id
            WHERE notice.bid_ntce_no LIKE 'CHECK-%'
            ORDER BY notice.bid_ntce_no, requirement.requirement_type
            """.trimIndent(),
        )

    private fun Any?.toInstant(): Instant =
        when (this) {
            is OffsetDateTime -> toInstant()
            is Timestamp -> toInstant()
            else -> error("Unsupported timestamp value: $this")
        }

    companion object {
        private val FIXED_INSTANT: Instant = Instant.parse("2026-06-22T00:00:00Z")
    }
}

@TestConfiguration(proxyBeanMethods = false)
class FixedClockConfiguration {
    @Bean
    @Primary
    fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-06-22T00:00:00Z"), ZoneId.of("Asia/Seoul"))
}
