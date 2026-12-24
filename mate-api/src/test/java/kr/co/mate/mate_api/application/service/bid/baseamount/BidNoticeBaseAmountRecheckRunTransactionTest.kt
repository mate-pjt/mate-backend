package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeBaseAmountRecheckRunTransactionTest {
    @MockitoBean
    private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var service: BidNoticeBaseAmountRecheckRunService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoBean
    private lateinit var collectionTargetPort: BidNoticeBaseAmountCollectionTargetPort

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("snapshot batch insert가 실패하면 Run과 BASE_AMOUNT operation도 rollback한다")
    fun create_snapshotInsertFails_rollsBackRunAndOperation() {
        `when`(collectionTargetPort.refreshLockAndFindTargets(anyReadQuery()))
            .thenReturn(
                BidNoticeBaseAmountCollectionTargetReadResult(
                    items =
                        listOf(
                            BidNoticeBaseAmountCollectionTargetReadModel(
                                bidNoticeId = Long.MAX_VALUE,
                                bidNtceNo = "R26BK-NOT-FOUND",
                                bidNtceOrd = "00",
                                recheckBaseDate = NOW.plusDays(1),
                                nextCheckAt = NOW.minusMinutes(10),
                                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                                businessType = BidType.CONSTRUCTION,
                            ),
                        ),
                    missingBidEndDateCount = 0,
                ),
            )

        assertThatThrownBy { service.create(command("rollback-run")) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(count("nara_collection_runs")).isZero()
        assertThat(count("nara_collection_run_operations")).isZero()
        assertThat(count("bid_notice_base_amount_collection_run_targets")).isZero()
    }

    private fun count(table: String): Int = requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Int::class.java))

    private fun command(key: String) =
        BidNoticeBaseAmountRecheckRunCreateCommand(
            collectionRunKey = key,
            windowStart = NOW.minusMinutes(5),
            windowEnd = NOW,
            limit = 100,
        )

    @Suppress("UNCHECKED_CAST")
    private fun anyReadQuery(): BidNoticeBaseAmountCollectionTargetReadQuery =
        any(BidNoticeBaseAmountCollectionTargetReadQuery::class.java) ?: readQueryPlaceholder()

    private fun readQueryPlaceholder() = BidNoticeBaseAmountCollectionTargetReadQuery(NOW, 1)

    private companion object {
        private val NOW = OffsetDateTime.parse("2026-08-05T01:00:00Z")
    }
}
