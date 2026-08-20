package kr.co.mate.mate_api.adapter.out.persistence.companypreference

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferencePersistencePort
import kr.co.mate.mate_api.application.port.out.companypreference.UpdateCompanyBidNoticePreferencePersistenceCommand
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyBidNoticePreferencePersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyBidNoticePreferencePersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE companies CASCADE")
    }

    @AfterEach
    fun tearDown() {
        jdbcTemplate.execute("TRUNCATE TABLE companies CASCADE")
    }

    @Test
    fun `active 회사는 미설정 null과 명시적 ANY를 구분하고 같은 값과 마지막 값을 반환한다`() {
        val companyId = insertCompany()

        assertThat(port.findActive(companyId)?.preferredBidNoticeAmountRange).isNull()
        assertThat(update(companyId, PreferredBidNoticeAmountRange.ANY)?.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(update(companyId, PreferredBidNoticeAmountRange.ANY)?.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(update(companyId, PreferredBidNoticeAmountRange.FROM_1_BILLION_TO_5_BILLION)?.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.FROM_1_BILLION_TO_5_BILLION)
        assertThat(port.findActive(companyId)?.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.FROM_1_BILLION_TO_5_BILLION)
        assertThat(
            jdbcTemplate.queryForObject("SELECT updated_at FROM companies WHERE id = ?", OffsetDateTime::class.java, companyId),
        ).isEqualTo(NOW)
    }

    @Test
    @DisplayName("동시 transaction은 row lock을 기다린 뒤 마지막으로 commit된 회사 선호를 보존한다")
    fun updateActive_concurrentTransactions_lastCommitWins() {
        val companyId = insertCompany()
        val firstUpdateLocked = CountDownLatch(1)
        val releaseFirstCommit = CountDownLatch(1)
        val secondUpdateStarted = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val firstCommit =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        assertThat(
                            update(
                                companyId,
                                PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION,
                                FIRST_UPDATED_AT,
                            )?.preferredBidNoticeAmountRange,
                        ).isEqualTo(PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION)
                        firstUpdateLocked.countDown()
                        check(releaseFirstCommit.await(5, TimeUnit.SECONDS)) {
                            "첫 번째 회사 선호 transaction이 시간 내에 해제되지 않았습니다."
                        }
                    }
                }
            assertThat(firstUpdateLocked.await(5, TimeUnit.SECONDS)).isTrue()

            val secondCommit =
                executor.submit<Unit> {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        secondUpdateStarted.countDown()
                        assertThat(
                            update(
                                companyId,
                                PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION,
                                SECOND_UPDATED_AT,
                            )?.preferredBidNoticeAmountRange,
                        ).isEqualTo(PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION)
                    }
                }
            assertThat(secondUpdateStarted.await(5, TimeUnit.SECONDS)).isTrue()
            assertThatThrownBy { secondCommit.get(200, TimeUnit.MILLISECONDS) }
                .isInstanceOf(TimeoutException::class.java)

            releaseFirstCommit.countDown()
            firstCommit.get(10, TimeUnit.SECONDS)
            secondCommit.get(10, TimeUnit.SECONDS)

            assertThat(port.findActive(companyId)?.preferredBidNoticeAmountRange)
                .isEqualTo(PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION)
            assertThat(
                jdbcTemplate.queryForObject("SELECT updated_at FROM companies WHERE id = ?", OffsetDateTime::class.java, companyId),
            ).isEqualTo(SECOND_UPDATED_AT)
        } finally {
            releaseFirstCommit.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `미존재와 soft-delete 회사는 조회·수정하지 않고 저장값을 보존한다`() {
        val deletedCompanyId = insertCompany(PreferredBidNoticeAmountRange.ANY)
        jdbcTemplate.update("UPDATE companies SET deleted_at = ? WHERE id = ?", NOW, deletedCompanyId)

        assertThat(port.findActive(Long.MAX_VALUE)).isNull()
        assertThat(update(Long.MAX_VALUE, PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION)).isNull()
        assertThat(port.findActive(deletedCompanyId)).isNull()
        assertThat(update(deletedCompanyId, PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION)).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT preferred_bid_notice_amount_range FROM companies WHERE id = ?",
                String::class.java,
                deletedCompanyId,
            ),
        ).isEqualTo("ANY")
    }

    private fun update(
        companyId: Long,
        range: PreferredBidNoticeAmountRange,
        updatedAt: OffsetDateTime = NOW,
    ) = port.updateActive(UpdateCompanyBidNoticePreferencePersistenceCommand(companyId, range, updatedAt))

    private fun insertCompany(range: PreferredBidNoticeAmountRange? = null): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO companies(
                    type, company_name, business_number, representative_name,
                    verification_status, preferred_bid_notice_amount_range, created_at, updated_at
                ) VALUES ('CLIENT', 'MAT-120 preference', ?, '대표자', 'LEGACY', ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                nextBusinessNumber(),
                range?.name,
                NOW,
                NOW,
            ),
        )

    private fun nextBusinessNumber(): String = BUSINESS_NUMBER_SEQUENCE.incrementAndGet().toString().padStart(10, '0')

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-21T12:00:00+09:00")
        val FIRST_UPDATED_AT: OffsetDateTime = NOW.minusMinutes(1)
        val SECOND_UPDATED_AT: OffsetDateTime = NOW
        val BUSINESS_NUMBER_SEQUENCE = AtomicInteger(1_200_000_000)
    }
}
