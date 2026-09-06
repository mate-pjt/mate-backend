package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMergeAdminRetentionConcurrencyTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @ParameterizedTest
    @CsvSource("true,true", "true,false", "false,true", "false,false")
    fun `실제 자기 축소와 최종화는 양쪽 실행 순서에서 회사 잠금으로 직렬화된다`(
        finalizeFirst: Boolean,
        approveAdmin: Boolean,
    ) {
        val f = fixtures.create()
        fixtures.decide(f, CompanyPermissionPreset.ADMIN.takeIf { approveAdmin })
        val revision = fixtures.revision(f)
        val finalizeAction: () -> Unit = {
            review.finalize(f.finalization(revision))
            Unit
        }
        val demoteAction: () -> Unit = {
            mutations.selfDemote(f.demotion())
            Unit
        }
        val firstAction = if (finalizeFirst) finalizeAction else demoteAction
        val secondAction = if (finalizeFirst) demoteAction else finalizeAction
        val firstActionFinished = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstPid = CompletableFuture<Int>()
        val secondPid = CompletableFuture<Int>()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first =
                executor.submit<Throwable?> {
                    runCatching {
                        TransactionTemplate(transactionManager).executeWithoutResult {
                            firstPid.complete(currentBackendPid())
                            // public use case가 실제로 획득한 lock을 outer transaction의 commit 직전까지 유지한다.
                            val outcome = runCatching { firstAction() }
                            firstActionFinished.countDown()
                            check(releaseFirst.await(20, TimeUnit.SECONDS))
                            // 내부 CM006이 rollback-only로 표시한 transaction을 성공으로 반환하지 않고 같은 예외로 종료한다.
                            outcome.getOrThrow()
                        }
                    }.exceptionOrNull()
                }
            assertThat(firstActionFinished.await(15, TimeUnit.SECONDS)).isTrue()
            val second =
                executor.submit<Throwable?> {
                    runCatching {
                        TransactionTemplate(transactionManager).executeWithoutResult {
                            secondPid.complete(currentBackendPid())
                            secondAction()
                        }
                    }.exceptionOrNull()
                }
            assertBlockedBy(firstPid.get(10, TimeUnit.SECONDS), secondPid.get(10, TimeUnit.SECONDS))
            releaseFirst.countDown()
            val firstError = first.get(30, TimeUnit.SECONDS)
            val secondError = second.get(30, TimeUnit.SECONDS)
            val finalizeError = if (finalizeFirst) firstError else secondError
            val demoteError = if (finalizeFirst) secondError else firstError
            assertThat(finalizeError).isNull()
            if (finalizeFirst && approveAdmin) {
                assertThat(demoteError).isNull()
            } else {
                assertThat(demoteError).isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
                }
            }
            // 두 transaction이 모두 종료한 뒤 새 연결의 조회로 실제 commit 결과를 확인한다.
            assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(if (!finalizeFirst && approveAdmin) 2 else 1)
            assertThat(
                jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId),
            ).isEqualTo("FINALIZED")
            assertThat(memberships.findById(f.reviewer.id)?.version).isEqualTo(if (demoteError == null) 2L else 1L)
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun currentBackendPid(): Int = requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))

    private fun assertBlockedBy(
        firstPid: Int,
        secondPid: Int,
    ) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).untilAsserted {
            val state =
                jdbc.queryForMap(
                    "SELECT ? = ANY(pg_blocking_pids(?)) AS blocked_by_first, wait_event_type FROM pg_stat_activity WHERE pid=?",
                    firstPid,
                    secondPid,
                    secondPid,
                )
            assertThat(state["blocked_by_first"]).isEqualTo(true)
            assertThat(state["wait_event_type"]).isEqualTo("Lock")
        }
    }
}
