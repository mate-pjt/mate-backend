package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestDecision
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipChangeConcurrencyIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var create: CreateCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var decide: DecideCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var cancel: CancelCompanyMembershipChangeRequestUseCase

    @Autowired private lateinit var direct: CompanyMembershipCommandUseCase

    @Autowired private lateinit var memberships: CompanyMembershipPort
    private lateinit var fixture: MembershipChangeContractFixture

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE TABLE accounts,companies RESTART IDENTITY CASCADE")
        fixture = MembershipChangeContractFixture(jdbc)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun accept_twoAdminReductionsWithObservedLockWait_preservesOneAdmin(firstTarget: Boolean) {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val first = create.create(fixture.proposal(actor, target, permissions = fixture.agent)).request!!.changeRequestId
        val second = create.create(fixture.proposal(target, actor, permissions = fixture.agent)).request!!.changeRequestId
        val outcomes =
            race(
                company,
                firstTarget,
                { decide.decide(decision(target.account, first)) },
                { decide.decide(decision(actor.account, second)) },
            )
        assertThat(outcomes.count { it.isSuccess }).isEqualTo(1)
        assertThat(
            (
                outcomes
                    .single {
                        it.isFailure
                    }.exceptionOrNull() as MateException
            ).errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(memberships.countActiveAdmins(company)).isEqualTo(1)
        assertThat(
            jdbc.queryForList("SELECT status FROM company_membership_change_requests ORDER BY id", String::class.java),
        ).containsExactlyInAnyOrder("APPLIED", "PENDING")
        assertThat(
            jdbc.queryForList("SELECT version FROM company_memberships ORDER BY id", Long::class.java),
        ).containsExactlyInAnyOrder(1L, 2L)
        assertThat(fixture.count("company_membership_change_request_commands")).isEqualTo(3)
    }

    @ParameterizedTest
    @CsvSource("true,LEAVE", "false,LEAVE", "true,DEMOTE", "false,DEMOTE")
    fun acceptRemoval_racesExistingAdminExit_preservesOneAdmin(
        acceptFirst: Boolean,
        operation: String,
    ) {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val request = create.create(fixture.proposal(actor, target)).request!!.changeRequestId
        val command = decision(target.account, request)
        val outcomes =
            race(company, acceptFirst, { decide.decide(command) }, {
                if (operation == "LEAVE") {
                    direct.leave(CompanyMembershipLeaveCommand(actor.account, actor.membership, 1))
                } else {
                    direct.selfDemote(
                        CompanyMembershipSelfDemotionCommand(actor.account, actor.membership, 1, fixture.agent.map { it.name }),
                    )
                }
            })
        assertThat(outcomes[0].isSuccess).isEqualTo(acceptFirst)
        assertThat(outcomes[1].isSuccess).isEqualTo(!acceptFirst)
        assertThat(
            (
                outcomes
                    .single {
                        it.isFailure
                    }.exceptionOrNull() as MateException
            ).errorCode,
        ).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(memberships.countActiveAdmins(company)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_membership_change_requests WHERE id=?", String::class.java, request),
        ).isEqualTo(if (acceptFirst) "APPLIED" else "PENDING")
        assertThat(fixture.count("company_membership_change_request_commands")).isEqualTo(if (acceptFirst) 2 else 1)
        if (!acceptFirst) {
            fixture.member(company)
            assertThat(decide.decide(command).status).isEqualTo(CompanyMembershipChangeRequestStatus.APPLIED)
        }
    }

    @ParameterizedTest
    @CsvSource("true,REJECT", "false,REJECT", "true,CANCEL", "false,CANCEL")
    fun decisions_competeOnSameRequest_onlyFirstTerminalWrites(
        acceptFirst: Boolean,
        operation: String,
    ) {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val request = create.create(fixture.proposal(actor, target, position = fixture.position(company))).request!!.changeRequestId
        val accept = decision(target.account, request)
        val reject = decision(target.account, request, CompanyMembershipChangeRequestDecision.REJECT)
        val cancellation = CancelCompanyMembershipChangeRequestCommand(actor.account, request, 1, UUID.randomUUID())
        val outcomes =
            race(company, acceptFirst, { decide.decide(accept) }, {
                if (operation ==
                    "REJECT"
                ) {
                    decide.decide(reject)
                } else {
                    cancel.cancel(cancellation)
                }
            })
        assertThat(outcomes[0].isSuccess).isEqualTo(acceptFirst)
        assertThat(outcomes[1].isSuccess).isEqualTo(!acceptFirst)
        assertThat(
            (
                outcomes
                    .single {
                        it.isFailure
                    }.exceptionOrNull() as MateException
            ).errorCode,
        ).isEqualTo(CompanyMembershipChangeRequestErrorCode.STALE_CHANGE_REQUEST_VERSION)
        val snapshot = fixture.snapshot(target)
        assertThat(snapshot["version"]).isEqualTo(if (acceptFirst) 2L else 1L)
        val replay =
            if (acceptFirst) {
                decide.decide(accept)
            } else if (operation ==
                "REJECT"
            ) {
                decide.decide(reject)
            } else {
                cancel.cancel(cancellation)
            }
        assertThat(replay.status.name).isEqualTo(
            if (acceptFirst) {
                "APPLIED"
            } else if (operation == "REJECT") {
                "REJECTED"
            } else {
                "CANCELED"
            },
        )
        assertThat(fixture.snapshot(target)).isEqualTo(snapshot)
        assertThat(fixture.count("company_membership_change_request_commands")).isEqualTo(2)
    }

    @ParameterizedTest
    @ValueSource(strings = ["SAME_KEY", "NEW_KEY", "DIFFERENT_PROPOSAL"])
    fun create_competesForSameTarget_preservesSinglePendingAndNotification(mode: String) {
        val company = fixture.company()
        val actor = fixture.member(company)
        val target = fixture.member(company)
        val first = fixture.proposal(actor, target, position = fixture.position(company))
        val second =
            first.copy(
                requestKey =
                    if (mode ==
                        "SAME_KEY"
                    ) {
                        first.requestKey
                    } else {
                        UUID.randomUUID()
                    },
                positionId =
                    if (mode ==
                        "DIFFERENT_PROPOSAL"
                    ) {
                        fixture.position(company)
                    } else {
                        first.positionId
                    },
            )
        val outcomes = race(company, true, { create.create(first) }, { create.create(second) })
        assertThat(outcomes[0].isSuccess).isTrue()
        if (mode ==
            "DIFFERENT_PROPOSAL"
        ) {
            assertThat(
                (outcomes[1].exceptionOrNull() as MateException).errorCode,
            ).isEqualTo(CompanyMembershipChangeRequestErrorCode.PENDING_CHANGE_REQUEST_CONFLICT)
        } else {
            assertThat(outcomes[1].isSuccess).isTrue()
            assertThat(
                (outcomes[0].getOrThrow() as CreateCompanyMembershipChangeRequestResult).request!!.changeRequestId,
            ).isEqualTo((outcomes[1].getOrThrow() as CreateCompanyMembershipChangeRequestResult).request!!.changeRequestId)
        }
        assertThat(fixture.count("company_membership_change_requests")).isEqualTo(1)
        assertThat(fixture.count("account_notifications")).isEqualTo(1)
        assertThat(fixture.count("company_membership_change_request_commands")).isEqualTo(if (mode == "NEW_KEY") 2 else 1)
        assertThat(fixture.snapshot(target)["version"]).isEqualTo(1L)
    }

    private fun decision(
        account: Long,
        request: Long,
        decision: CompanyMembershipChangeRequestDecision = CompanyMembershipChangeRequestDecision.ACCEPT,
    ) = DecideCompanyMembershipChangeRequestCommand(account, request, 1, UUID.randomUUID(), decision)

    /** 두 실제 connection의 회사 lock 대기를 확인한 뒤 선행 transaction을 해제한다. 반환 순서는 입력 action 순서다. */
    private fun race(
        company: Long,
        firstWins: Boolean,
        first: () -> Any,
        second: () -> Any,
    ): List<Result<Any>> {
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holderPid = AtomicInteger()
        val waiterPid = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        val transaction = TransactionTemplate(transactions).apply { timeout = 20 }
        try {
            val holder =
                executor.submit<Result<Any>> {
                    runCatching {
                        transaction.execute {
                            holderPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                            jdbc.queryForObject("SELECT id FROM companies WHERE id=? FOR UPDATE", Long::class.java, company)
                            locked.countDown()
                            check(release.await(10, TimeUnit.SECONDS))
                            if (firstWins) first() else second()
                        }!!
                    }
                }
            check(locked.await(10, TimeUnit.SECONDS))
            val waiter =
                executor.submit<Result<Any>> {
                    runCatching {
                        transaction.execute {
                            waiterPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                            if (firstWins) second() else first()
                        }!!
                    }
                }
            await().atMost(Duration.ofSeconds(10)).untilAsserted {
                assertThat(waiterPid.get()).isPositive()
                assertThat(
                    jdbc.queryForObject("SELECT ?=ANY(pg_blocking_pids(?))", Boolean::class.java, holderPid.get(), waiterPid.get()),
                ).isTrue()
            }
            release.countDown()
            val results = listOf(holder.get(20, TimeUnit.SECONDS), waiter.get(20, TimeUnit.SECONDS))
            return if (firstWins) results else results.reversed()
        } finally {
            release.countDown()
            executor.shutdownNow()
            check(executor.awaitTermination(20, TimeUnit.SECONDS))
        }
    }
}
