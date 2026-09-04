package kr.co.mate.mate_api.application.service.bidnoticealert

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert.AccountBidNoticeAlertCategoryConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert.AccountBidNoticeAlertManagedListQueryPersistenceAdapter
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Connection
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AccountBidNoticeAlertRepeatableReadIntegrationTest.SnapshotGateConfiguration::class)
class AccountBidNoticeAlertRepeatableReadIntegrationTest {
    @Autowired private lateinit var service: AccountBidNoticeAlertUseCase

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var gate: ManagedListSnapshotGate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE account_bid_notice_alerts, bid_notices, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `get page keeps category count and content in one repeatable read snapshot across a committed disable`() {
        val accountId = insertAccount()
        val bidNoticeId = insertBidNotice()
        insertAlert(accountId, bidNoticeId)
        val executor = Executors.newSingleThreadExecutor()
        val mutation =
            executor.submit<Int> {
                check(gate.countFetched.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    "managed-list count query was not observed"
                }
                try {
                    requireNotNull(
                        TransactionTemplate(transactionManager).execute {
                            jdbc.update(
                                "UPDATE account_bid_notice_alerts SET disabled_at=?, updated_at=? WHERE account_id=? AND bid_notice_id=? AND disabled_at IS NULL",
                                NOW.plusMinutes(1),
                                NOW.plusMinutes(1),
                                accountId,
                                bidNoticeId,
                            )
                        },
                    )
                } finally {
                    gate.mutationCommitted.countDown()
                }
            }

        try {
            assertThat(AopUtils.isAopProxy(service)).isTrue()
            assertThat(AopUtils.getTargetClass(service)).isEqualTo(AccountBidNoticeAlertService::class.java)

            val result =
                service.getPage(
                    AccountBidNoticeAlertPageQuery(accountId, AccountBidNoticeAlertCategory.GENERAL, 0, 20),
                )

            assertThat(mutation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1)
            assertThat(gate.contentFetched.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue()
            assertThat(gate.transactionIsolation.get()).isEqualTo(Connection.TRANSACTION_REPEATABLE_READ)
            assertThat(gate.autoCommit.get()).isFalse()
            assertThat(result.content.map { it.bidNoticeId }).containsExactly(bidNoticeId)
            assertThat(result.totalElements).isEqualTo(1)
            assertThat(result.counts.total).isEqualTo(1)
            assertThat(result.counts.general).isEqualTo(1)
            assertThat(result.counts.corrected).isZero()
            assertThat(result.counts.closed).isZero()
            assertThat(result.counts.resultCompleted).isZero()
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM account_bid_notice_alerts WHERE account_id=? AND disabled_at IS NULL",
                    Int::class.java,
                    accountId,
                ),
            ).isZero()
        } finally {
            gate.mutationCommitted.countDown()
            executor.shutdownNow()
            check(executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "snapshot mutation executor did not terminate" }
        }
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES ('snapshot-alert@example.com','ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private fun insertBidNotice(): Long {
        val bidNoticeId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status) VALUES ('SNAPSHOT-1','00','snapshot 공고','CONSTRUCTION','NORMAL') RETURNING id",
                    Long::class.java,
                ),
            )
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)",
            bidNoticeId,
            NOW,
        )
        return bidNoticeId
    }

    private fun insertAlert(
        accountId: Long,
        bidNoticeId: Long,
    ) {
        jdbc.update(
            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) VALUES (?,?,?,?,?)",
            accountId,
            bidNoticeId,
            NOW,
            NOW,
            NOW,
        )
    }

    @TestConfiguration(proxyBeanMethods = false)
    class SnapshotGateConfiguration {
        @Bean
        fun managedListSnapshotGate(): ManagedListSnapshotGate = ManagedListSnapshotGate()

        @Bean
        @Primary
        fun observedManagedList(
            dsl: DSLContext,
            progressConditions: BidNoticeProgressConditionFactory,
            categoryConditions: AccountBidNoticeAlertCategoryConditionFactory,
            publicationConditions: BidNoticeUserPublicationConditionFactory,
            gate: ManagedListSnapshotGate,
        ): AccountBidNoticeAlertManagedListQueryPort {
            val listener =
                object : ExecuteListener {
                    override fun fetchEnd(ctx: ExecuteContext) {
                        gate.afterFetch(ctx)
                    }
                }
            val observedDsl = DSL.using(dsl.configuration().derive(DefaultExecuteListenerProvider(listener)))
            return AccountBidNoticeAlertManagedListQueryPersistenceAdapter(
                observedDsl,
                progressConditions,
                categoryConditions,
                publicationConditions,
            )
        }
    }

    class ManagedListSnapshotGate {
        val countFetched = CountDownLatch(1)
        val mutationCommitted = CountDownLatch(1)
        val contentFetched = CountDownLatch(1)
        val transactionIsolation = AtomicInteger()
        val autoCommit = AtomicBoolean(true)

        fun afterFetch(ctx: ExecuteContext) {
            val sql = ctx.query()?.sql?.lowercase() ?: return
            when {
                "total_count" in sql -> {
                    transactionIsolation.set(ctx.connection().transactionIsolation)
                    autoCommit.set(ctx.connection().autoCommit)
                    countFetched.countDown()
                    check(mutationCommitted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        "separate alert disable transaction did not commit"
                    }
                }

                "progress_state" in sql -> contentFetched.countDown()
            }
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 10L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-31T10:00:00+09:00")
    }
}
