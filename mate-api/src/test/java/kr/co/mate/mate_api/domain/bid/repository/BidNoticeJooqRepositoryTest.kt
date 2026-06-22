package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.vo.Money
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeJooqRepository::class, TestcontainersConfiguration::class, FixedClockConfiguration::class)
class BidNoticeJooqRepositoryTest {
    @Autowired
    private lateinit var bidNoticeRepository: BidNoticeRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("신규 공고는 insert된다")
    fun upsertAll_newNotice_insertsRow() {
        val result = bidNoticeRepository.upsertAll(listOf(command(noticeName = "신규 공고")))

        val row = findRow("2024001", "00")

        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isZero()
        assertThat(row["notice_name"]).isEqualTo("신규 공고")
        assertThat(row["budget_amount"]).isEqualTo(1000L)
        assertThat(row["created_at"]).isNotNull()
        assertThat(row["updated_at"]).isNotNull()
    }

    @Test
    @DisplayName("같은 공고번호와 차수는 기존 row를 update한다")
    fun upsertAll_sameNoticeKey_updatesRow() {
        bidNoticeRepository.upsertAll(listOf(command(noticeName = "기존 공고", budgetAmount = Money.wons(1000L))))

        val result =
            bidNoticeRepository.upsertAll(
                listOf(
                    command(
                        noticeName = "수정 공고",
                        budgetAmount = Money.wons(2000L),
                        isLocalRestricted = true,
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
    }

    @Test
    @DisplayName("같은 공고번호라도 차수가 다르면 별도 row로 insert된다")
    fun upsertAll_sameNoticeNoDifferentOrder_insertsSeparateRows() {
        val result =
            bidNoticeRepository.upsertAll(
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
    @DisplayName("빈 command 목록은 DB를 변경하지 않고 빈 결과를 반환한다")
    fun upsertAll_emptyCommands_returnsEmptyResultWithoutRows() {
        val result = bidNoticeRepository.upsertAll(emptyList())

        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(countRows()).isZero()
    }

    @Test
    @DisplayName("한 batch의 동일 key는 마지막 command 값으로 한 번 저장된다")
    fun upsertAll_duplicateKeyInBatch_persistsLastCommandOnce() {
        val result =
            bidNoticeRepository.upsertAll(
                listOf(
                    command(noticeName = "첫 번째 공고"),
                    command(noticeName = "마지막 공고", budgetAmount = Money.wons(3000L)),
                ),
            )

        val row = findRow("2024001", "00")
        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isZero()
        assertThat(countRows()).isEqualTo(1)
        assertThat(row["notice_name"]).isEqualTo("마지막 공고")
        assertThat(row["budget_amount"]).isEqualTo(3000L)
    }

    @Test
    @DisplayName("전체 공고 필드는 insert와 domain 조회에서 보존된다")
    fun upsertAll_completeCommand_roundTripsAllFields() {
        val completeCommand = completeCommand()

        bidNoticeRepository.upsertAll(listOf(completeCommand))

        val found = requireNotNull(bidNoticeRepository.findByBidNtceNo(completeCommand.bidNtceNo))
        assertThat(found.bidNtceOrd).isEqualTo(completeCommand.bidNtceOrd)
        assertThat(found.noticeName).isEqualTo(completeCommand.noticeName)
        assertThat(found.bidType).isEqualTo(BidType.SERVICE)
        assertThat(found.status).isEqualTo(BidNoticeStatus.MODIFIED)
        assertThat(found.bidBeginDate).isEqualTo(completeCommand.bidBeginDate)
        assertThat(found.bidEndDate).isEqualTo(completeCommand.bidEndDate)
        assertThat(found.openDate).isEqualTo(completeCommand.openDate)
        assertThat(found.orderAgencyName).isEqualTo(completeCommand.orderAgencyName)
        assertThat(found.demandAgencyName).isEqualTo(completeCommand.demandAgencyName)
        assertThat(found.orderingRegionName).isEqualTo(completeCommand.orderingRegionName)
        assertThat(found.budgetAmount).isEqualTo(completeCommand.budgetAmount)
        assertThat(found.estimatedPrice).isEqualTo(completeCommand.estimatedPrice)
        assertThat(found.basePrice).isEqualTo(completeCommand.basePrice)
        assertThat(found.contractMethod).isEqualTo(completeCommand.contractMethod)
        assertThat(found.successfulBidMethod).isEqualTo(completeCommand.successfulBidMethod)
        assertThat(found.lowerBoundRate).isEqualByComparingTo(completeCommand.lowerBoundRate)
        assertThat(found.isHasAValue).isTrue()
        assertThat(found.pureConstructionCost).isEqualTo(completeCommand.pureConstructionCost)
        assertThat(found.isLocalRestricted).isTrue()
        assertThat(found.isIndustryRestricted).isTrue()
        assertThat(found.isSiteExplanationRequired).isTrue()
        assertThat(found.isJointVentureMandatory).isTrue()
        assertThat(found.isPqRequired).isTrue()
        assertThat(found.isPerformanceRecordRequired).isTrue()
        assertThat(found.isCrossMarketAllowed).isTrue()
        assertThat(found.isDetailedBid).isTrue()
        assertThat(found.bidMethod).isEqualTo(completeCommand.bidMethod)
        assertThat(found.jointVentureMethod).isEqualTo(completeCommand.jointVentureMethod)
        assertThat(found.noticeUrl).isEqualTo(completeCommand.noticeUrl)
    }

    @Test
    @DisplayName("기존 공고 update는 created_at을 유지하고 updated_at만 갱신한다")
    fun upsertAll_existingNotice_preservesCreatedAtAndUpdatesUpdatedAt() {
        bidNoticeRepository.upsertAll(listOf(command()))
        val oldTimestamp = OffsetDateTime.parse("2025-01-01T00:00:00Z")
        jdbcTemplate.update(
            "UPDATE bid_notices SET created_at = ?, updated_at = ? WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            oldTimestamp,
            oldTimestamp,
            "2024001",
            "00",
        )

        bidNoticeRepository.upsertAll(listOf(command(noticeName = "수정 공고")))

        val row = findRow("2024001", "00")
        assertThat(row["created_at"].toInstant()).isEqualTo(oldTimestamp.toInstant())
        assertThat(row["updated_at"].toInstant()).isEqualTo(FIXED_INSTANT)
    }

    @Test
    @DisplayName("soft-delete된 공고를 upsert해도 삭제 상태를 복원하지 않는다")
    fun upsertAll_softDeletedNotice_keepsDeletedAndExcludedFromActiveReads() {
        bidNoticeRepository.upsertAll(listOf(command(noticeName = "삭제 전 공고")))
        jdbcTemplate.update(
            "UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_ntce_no = ? AND bid_ntce_ord = ?",
            "2024001",
            "00",
        )

        val result = bidNoticeRepository.upsertAll(listOf(command(noticeName = "삭제 후 수정 공고")))

        val row = findRow("2024001", "00")
        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(row["notice_name"]).isEqualTo("삭제 후 수정 공고")
        assertThat(row["deleted_at"]).isNotNull()
        assertThat(bidNoticeRepository.findByBidNtceNo("2024001")).isNull()
    }

    @Test
    @DisplayName("active 조회는 deleted_at이 없는 공고만 반환한다")
    fun findByBidNtceNoInAndBidNtceOrdIn_excludesSoftDeletedRows() {
        bidNoticeRepository.upsertAll(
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

        val found = bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(listOf("2024001"), listOf("00", "01"))

        assertThat(found).hasSize(1)
        assertThat(found.single().bidNtceOrd).isEqualTo("01")
    }

    @Test
    @DisplayName("조회 API는 빈 입력을 빈 결과로 반환하고 soft-delete된 공고를 제외한다")
    fun findMethods_emptyAndSoftDeletedInput_returnOnlyActiveRows() {
        bidNoticeRepository.upsertAll(
            listOf(
                command(bidNtceNo = "ACTIVE", bidNtceOrd = "00"),
                command(bidNtceNo = "DELETED", bidNtceOrd = "00"),
            ),
        )
        jdbcTemplate.update("UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE bid_ntce_no = ?", "DELETED")

        assertThat(bidNoticeRepository.findByBidNtceNo("ACTIVE")).isNotNull()
        assertThat(bidNoticeRepository.findByBidNtceNo("DELETED")).isNull()
        assertThat(bidNoticeRepository.findByBidNtceNoIn(emptyList())).isEmpty()
        assertThat(bidNoticeRepository.findByBidNtceNoIn(listOf("ACTIVE", "DELETED")))
            .extracting<String> { it.bidNtceNo }
            .containsExactly("ACTIVE")
        assertThat(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(emptyList(), listOf("00"))).isEmpty()
        assertThat(bidNoticeRepository.findByBidNtceNoInAndBidNtceOrdIn(listOf("ACTIVE"), emptyList())).isEmpty()
    }

    private fun command(
        bidNtceNo: String = "2024001",
        bidNtceOrd: String = "00",
        noticeName: String = "테스트 공고",
        budgetAmount: Money? = Money.wons(1000L),
        isLocalRestricted: Boolean = false,
    ): BidNoticeUpsertCommand =
        BidNoticeUpsertCommand(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            noticeName = noticeName,
            budgetAmount = budgetAmount,
            isLocalRestricted = isLocalRestricted,
        )

    private fun completeCommand(): BidNoticeUpsertCommand =
        BidNoticeUpsertCommand(
            bidNtceNo = "COMPLETE-001",
            bidNtceOrd = "02",
            noticeName = "전체 필드 공고",
            bidType = BidType.SERVICE,
            status = BidNoticeStatus.MODIFIED,
            bidBeginDate = LocalDateTime.of(2026, 6, 22, 9, 0),
            bidEndDate = LocalDateTime.of(2026, 6, 23, 18, 0),
            openDate = LocalDateTime.of(2026, 6, 24, 10, 30),
            orderAgencyName = "공고기관",
            demandAgencyName = "수요기관",
            orderingRegionName = "서울특별시",
            budgetAmount = Money.wons(100_000L),
            estimatedPrice = Money.wons(90_000L),
            basePrice = Money.wons(80_000L),
            contractMethod = ContractMethod.LIMITED,
            successfulBidMethod = "적격심사",
            lowerBoundRate = BigDecimal("87.745"),
            isHasAValue = true,
            pureConstructionCost = Money.wons(70_000L),
            isLocalRestricted = true,
            isIndustryRestricted = true,
            isSiteExplanationRequired = true,
            isJointVentureMandatory = true,
            isPqRequired = true,
            isPerformanceRecordRequired = true,
            isCrossMarketAllowed = true,
            isDetailedBid = true,
            bidMethod = "전자입찰",
            jointVentureMethod = "공동이행",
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
