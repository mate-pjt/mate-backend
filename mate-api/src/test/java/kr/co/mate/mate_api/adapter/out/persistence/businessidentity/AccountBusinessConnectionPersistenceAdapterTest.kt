package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionClearOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCreationOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionIndustryCandidate
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClaimAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CreateAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailExhaustedConnectionEnrichmentLeaseCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ScheduleAccountBusinessConnectionEnrichmentRetryCommand
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AccountBusinessConnectionPersistenceAdapterTest {
    @Autowired
    private lateinit var connectionPort: AccountBusinessConnectionPersistencePort

    @Autowired
    private lateinit var enrichmentPort: AccountBusinessConnectionEnrichmentPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var createUseCase: CreateAccountBusinessConnectionUseCase

    private val digester = CompanyOnboardingRequestDigester()

    @BeforeEach
    fun setUp() {
        cleanFixtures()
    }

    @AfterEach
    fun tearDown() {
        cleanFixtures()
    }

    @Test
    fun `최초 생성은 connection request와 signup run 세 step을 원자 생성하고 같은 번호 새 멱등 키는 재사용한다`() {
        val accountId = insertAccount("first@example.com")
        val first = create(accountId, UUID.randomUUID())
        val second = create(accountId, UUID.randomUUID())

        assertThat(first).isInstanceOf(AccountBusinessConnectionCreationOutcome.Accepted::class.java)
        assertThat((first as AccountBusinessConnectionCreationOutcome.Accepted).replayed).isFalse()
        assertThat(second).isInstanceOf(AccountBusinessConnectionCreationOutcome.Accepted::class.java)
        assertThat((second as AccountBusinessConnectionCreationOutcome.Accepted).current.connection.id)
            .isEqualTo(first.current.connection.id)
        assertThat(second.replayed).isTrue()
        assertThat(count("account_business_connections")).isEqualTo(1)
        assertThat(count("account_business_connection_requests")).isEqualTo(2)
        assertThat(count("account_business_connection_enrichment_jobs")).isZero()
        assertThat(count("company_profile_enrichment_runs")).isEqualTo(1)
        assertThat(
            jdbcTemplate
                .queryForObject(
                    "SELECT business_number FROM company_profile_enrichment_runs WHERE id=?",
                    String::class.java,
                    first.current.enrichmentRun.id,
                )?.trim(),
        ).isEqualTo(BUSINESS_NUMBER.value)
        assertThat(count("company_profile_enrichment_steps")).isEqualTo(3)
    }

    @Test
    fun `같은 멱등 키의 하이픈 포함과 미포함 번호는 동일 payload replay로 수렴한다`() {
        val accountId = insertAccount("canonical@example.com")
        val key = UUID.randomUUID()

        val first = createUseCase.create(CreateAccountBusinessConnectionCommand(accountId, key, "123-45-67891"))
        val replay = createUseCase.create(CreateAccountBusinessConnectionCommand(accountId, key, "1234567891"))

        assertThat(replay.connectionId).isEqualTo(first.connectionId)
        assertThat(count("account_business_connection_requests")).isEqualTo(1)
        assertThat(count("account_business_connection_enrichment_jobs")).isZero()
        assertThat(count("company_profile_enrichment_runs")).isEqualTo(1)
        assertThat(count("company_profile_enrichment_steps")).isEqualTo(3)
    }

    @Test
    fun `서로 다른 Account는 같은 미인증 사업자번호에 각자 연결할 수 있다`() {
        create(insertAccount("one@example.com"), UUID.randomUUID())
        create(insertAccount("two@example.com"), UUID.randomUUID())

        assertThat(count("business_identities")).isEqualTo(1)
        assertThat(count("account_business_connections")).isEqualTo(2)
        assertThat(count("account_business_connection_enrichment_jobs")).isZero()
        assertThat(count("company_profile_enrichment_runs")).isEqualTo(2)
        assertThat(count("company_profile_enrichment_steps")).isEqualTo(6)
    }

    @Test
    fun `같은 멱등 키의 다른 번호와 같은 Account의 다른 active 번호는 각각 충돌하고 고아 identity를 남기지 않는다`() {
        val accountId = insertAccount("conflict@example.com")
        val key = UUID.randomUUID()
        create(accountId, key)
        val otherNumber = BusinessNumber("1111111119")
        val otherCommand =
            CreateAccountBusinessConnectionPersistenceCommand(
                connectionId = UUID.randomUUID(),
                enrichmentRunId = UUID.randomUUID(),
                enrichmentStepIds = stepIds(),
                accountId = accountId,
                businessNumber = otherNumber,
                idempotencyKey = key,
                requestDigest = digester.digestNumberOnly(otherNumber),
                connectedAt = NOW,
            )
        assertThat(connectionPort.create(otherCommand))
            .isEqualTo(AccountBusinessConnectionCreationOutcome.IdempotencyConflict)

        assertThat(connectionPort.create(otherCommand.copy(idempotencyKey = UUID.randomUUID())))
            .isEqualTo(AccountBusinessConnectionCreationOutcome.ActiveConnectionConflict)
        assertThat(count("business_identities")).isEqualTo(1)
        assertThat(count("account_business_connection_requests")).isEqualTo(1)
    }

    @Test
    fun `기존 회사 또는 활성 company membership은 번호-only 연결을 만들지 않는다`() {
        val companyAccount = insertAccount("company@example.com")
        insertCompany("1234567891")
        assertThat(create(companyAccount, UUID.randomUUID()))
            .isEqualTo(AccountBusinessConnectionCreationOutcome.BusinessAlreadyVerified)

        val membershipAccount = insertAccount("membership@example.com")
        val membershipCompany = insertCompany("1111111119")
        jdbcTemplate.insertCompanyMembershipFixture(
            membershipAccount,
            membershipCompany,
            "VIEWER",
            "ACTIVE",
            NOW,
        )
        assertThat(create(membershipAccount, UUID.randomUUID()))
            .isEqualTo(AccountBusinessConnectionCreationOutcome.AccountAlreadyHasCompany)
        assertThat(count("account_business_connections")).isZero()
    }

    @Test
    fun `탈퇴로 닫힌 회사의 사업자번호는 다시 연결할 수 있다`() {
        val companyId = insertCompany("1234567891")
        jdbcTemplate.update("UPDATE companies SET deleted_at=now() WHERE id=?", companyId)

        assertThat(create(insertAccount("closed@example.com"), UUID.randomUUID()))
            .isInstanceOf(AccountBusinessConnectionCreationOutcome.Accepted::class.java)
    }

    @Test
    fun `같은 번호의 회사 등록이 끝나기를 기다린 연결 요청은 그 회사를 보고 거절된다`() {
        val accountId = insertAccount("waiting@example.com")
        jdbcTemplate.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            BUSINESS_NUMBER.value,
            NOW,
            NOW,
        )
        val executor = Executors.newSingleThreadExecutor()
        try {
            val connection =
                requireNotNull(
                    TransactionTemplate(transactionManager).execute {
                        jdbcTemplate.queryForList(
                            "SELECT status FROM business_identities WHERE business_number=? FOR UPDATE",
                            BUSINESS_NUMBER.value,
                        )
                        val waiting =
                            executor.submit<AccountBusinessConnectionCreationOutcome> { create(accountId, UUID.randomUUID()) }
                        awaitBlockedByCurrentTransaction()
                        insertCompany(BUSINESS_NUMBER.value)
                        waiting
                    },
                )

            assertThat(connection.get(10, TimeUnit.SECONDS))
                .isEqualTo(AccountBusinessConnectionCreationOutcome.BusinessAlreadyVerified)
        } finally {
            executor.shutdownNow()
        }
        assertThat(count("account_business_connections")).isZero()
    }

    @Test
    fun `뒤 등록순 representative가 앞 등록순 non-representative보다 주력업종으로 우선한다`() {
        val firstIndustry = insertIndustry("1440", "앞 일반 업종")
        val representativeIndustry = insertIndustry("4991", "뒤 대표 업종")
        val accountId = insertAccount("representative@example.com")
        completeSignupNara(accountId, listOf(candidate(1, "1440", false), candidate(2, "4991", true)))

        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry?.industryId).isEqualTo(representativeIndustry)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry?.industryId).isNotEqualTo(firstIndustry)
    }

    @Test
    fun `representative 복수와 없음은 임의 업종을 고르지 않는다`() {
        insertIndustry("1440", "등록순 1")
        insertIndustry("4991", "등록순 2")

        val tiedAccount = insertAccount("tie@example.com")
        completeSignupNara(tiedAccount, listOf(candidate(2, "4991", true), candidate(1, "1440", true)))
        assertThat(connectionPort.findCurrent(tiedAccount)?.primaryIndustry).isNull()

        val noRepresentativeAccount = insertAccount("none@example.com")
        completeSignupNara(
            noRepresentativeAccount,
            listOf(candidate(2, "4991", false), candidate(1, "1440", false)),
        )
        assertThat(connectionPort.findCurrent(noRepresentativeAccount)?.primaryIndustry).isNull()
    }

    @Test
    fun `context FK의 업종 master가 inactive 또는 soft-deleted면 현재 조회는 주력업종 null을 반환한다`() {
        val industryId = insertIndustry("1440", "활성 업종")
        val accountId = insertAccount("inactive@example.com")
        completeSignupNara(accountId, listOf(candidate(1, "1440", true)))
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry?.industryId).isEqualTo(industryId)

        jdbcTemplate.update("UPDATE industries SET is_active = false WHERE id = ?", industryId)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry).isNull()

        jdbcTemplate.update("UPDATE industries SET is_active = true, deleted_at = CURRENT_TIMESTAMP WHERE id = ?", industryId)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry).isNull()
        assertThat(count("account_business_connection_filter_contexts")).isZero()
        assertThat(count("company_industry_observations")).isEqualTo(1)
    }

    @Test
    fun `미매핑 나라장터 업종은 job만 SUCCEEDED로 끝내고 context를 만들지 않는다`() {
        val accountId = insertAccount("unmapped@example.com")
        completeSignupNara(accountId, listOf(candidate(1, "0000", true)))

        assertThat(connectionPort.findCurrent(accountId)?.enrichmentStatus)
            .isEqualTo(AccountBusinessConnectionEnrichmentStatus.SUCCEEDED)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry).isNull()
        assertThat(count("account_business_connection_filter_contexts")).isZero()
    }

    @Test
    fun `첫 Nara 실패는 5초 뒤 같은 job 재시도로 예약하고 connection은 ACTIVE로 유지한다`() {
        val accountId = insertAccount("retry@example.com")
        val claim = createLegacyAndClaim(accountId)

        assertThat(
            enrichmentPort.scheduleRetry(
                ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
                    claim.jobId,
                    claim.connectionId,
                    claim.leaseOwner,
                    1,
                    AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
                ),
            ),
        ).isTrue()

        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT EXTRACT(EPOCH FROM (next_attempt_at - updated_at))::INTEGER
                FROM account_business_connection_enrichment_jobs
                WHERE id = ?
                """.trimIndent(),
                Int::class.java,
                claim.jobId,
            ),
        ).isEqualTo(5)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connections WHERE id=?",
                String::class.java,
                claim.connectionId,
            ),
        ).isEqualTo("ACTIVE")
    }

    @Test
    fun `이전 연결의 해제 요청이 늦게 도착해도 같은 번호로 다시 만든 연결과 보강 작업을 보존한다`() {
        val accountId = insertAccount("reconnected@example.com")
        val first = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        val clear = ClearAccountBusinessConnectionPersistenceCommand(accountId, NOW.plusMinutes(1), first.current.connection.id)

        assertThat(connectionPort.clearCurrent(clear)).isInstanceOf(AccountBusinessConnectionClearOutcome.Cleared::class.java)
        assertThat(connectionPort.clearCurrent(clear)).isEqualTo(AccountBusinessConnectionClearOutcome.NotConnected)

        val second = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        assertThat(connectionPort.clearCurrent(clear)).isEqualTo(AccountBusinessConnectionClearOutcome.ActiveConnectionConflict)
        val current = requireNotNull(connectionPort.findCurrent(accountId))
        assertThat(current.connection.id).isEqualTo(second.current.connection.id)
        assertThat(current.enrichmentRun).isEqualTo(second.current.enrichmentRun)
    }

    @Test
    fun `해제는 context를 삭제하고 job을 취소하며 processing worker의 늦은 완료를 차단한다`() {
        val industryId = insertIndustry("1440", "활성 업종")
        val accountId = insertAccount("clear@example.com")
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        val claim = insertClaimedLegacyJob(accepted.current.connection.id)
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_filter_contexts
                (connection_id, primary_industry_id, source_industry_code, source_industry_name,
                 enriched_at, created_at, updated_at)
            VALUES (?, ?, '1440', '활성 업종', ?, ?, ?)
            """.trimIndent(),
            claim.connectionId,
            industryId,
            NOW,
            NOW,
            NOW,
        )
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)

        connectionPort.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(accountId, NOW.plusMinutes(1)))

        assertThat(count("account_business_connection_filter_contexts")).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id = ?",
                String::class.java,
                claim.jobId,
            ),
        ).isEqualTo(AccountBusinessConnectionEnrichmentStatus.CANCELLED.name)
        assertThat(
            enrichmentPort.complete(completion(claim, listOf(candidate(1, "1440", true)))),
        ).isFalse()
        assertThat(count("account_business_connection_filter_contexts")).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connections WHERE id = ?",
                String::class.java,
                claim.connectionId,
            ),
        ).isEqualTo("CLEARED")
        assertThat(count("account_business_connections")).isEqualTo(1)
        assertThat(count("account_business_connection_requests")).isEqualTo(1)
        assertThat(count("accounts")).isEqualTo(1)
    }

    @Test
    fun `활성 connection의 signup run이 없으면 해제 transaction은 connection을 CLEARED로 진행하지 않는다`() {
        val accountId = insertAccount("missing-run@example.com")
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        val industryId = insertIndustry("1440", "rollback 업종")
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_filter_contexts
                (connection_id, primary_industry_id, source_industry_code, source_industry_name,
                 enriched_at, created_at, updated_at)
            VALUES (?, ?, '1440', 'rollback 업종', ?, ?, ?)
            """.trimIndent(),
            accepted.current.connection.id,
            industryId,
            NOW,
            NOW,
            NOW,
        )
        jdbcTemplate.update("DELETE FROM company_profile_enrichment_steps WHERE run_id=?", accepted.current.enrichmentRun.id)
        jdbcTemplate.update("DELETE FROM company_profile_enrichment_runs WHERE id=?", accepted.current.enrichmentRun.id)

        assertThatThrownBy {
            connectionPort.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(accountId, NOW.plusMinutes(1)))
        }.isInstanceOf(MateException::class.java)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connections WHERE id = ?",
                String::class.java,
                accepted.current.connection.id,
            ),
        ).isEqualTo("ACTIVE")
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)
    }

    @Test
    fun `signup run connection의 네 번째 legacy lease 만료는 회수 대상에서 제외된다`() {
        val accountId = insertAccount("expired@example.com")
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        val jobId = insertClaimedLegacyJob(accepted.current.connection.id, 4).jobId

        assertThat(enrichmentPort.failNextExhaustedLease(FailExhaustedConnectionEnrichmentLeaseCommand())).isFalse()
        assertThat(
            jdbcTemplate.queryForMap(
                """
                SELECT status, attempt_count, last_failure_category
                FROM account_business_connection_enrichment_jobs
                WHERE id = ?
                """.trimIndent(),
                jobId,
            ),
        ).containsEntry("status", "PROCESSING")
            .containsEntry("attempt_count", 4)
            .containsEntry("last_failure_category", null)
    }

    @Test
    fun `signup run이 있으면 legacy claim과 이미 선점된 retry complete fail을 모두 거부한다`() {
        val accountId = insertAccount("legacy-fence@example.com")
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        val jobId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_enrichment_jobs
                (id, connection_id, status, attempt_count, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, 'PENDING', 0, ?, ?, ?)
            """.trimIndent(),
            jobId,
            accepted.current.connection.id,
            NOW,
            NOW,
            NOW,
        )
        assertThat(
            enrichmentPort.claimNext(ClaimAccountBusinessConnectionEnrichmentCommand(LEASE_OWNER, Duration.ofMinutes(1))),
        ).isNull()
        val startedAt = NOW.plusSeconds(1)
        jdbcTemplate.update(
            """
            UPDATE account_business_connection_enrichment_jobs
            SET status='PROCESSING', attempt_count=1, next_attempt_at=NULL, lease_owner=?, lease_until=?,
                last_attempt_started_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            LEASE_OWNER,
            startedAt.plusMinutes(1),
            startedAt,
            startedAt,
            jobId,
        )

        assertThat(
            enrichmentPort.scheduleRetry(
                ScheduleAccountBusinessConnectionEnrichmentRetryCommand(
                    jobId,
                    accepted.current.connection.id,
                    LEASE_OWNER,
                    1,
                    AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
                ),
            ),
        ).isFalse()
        assertThat(
            enrichmentPort.complete(
                CompleteAccountBusinessConnectionEnrichmentCommand(
                    jobId,
                    accepted.current.connection.id,
                    LEASE_OWNER,
                    1,
                    listOf(candidate(1, "1440", true)),
                ),
            ),
        ).isFalse()
        assertThat(
            enrichmentPort.markFailed(
                FailAccountBusinessConnectionEnrichmentCommand(
                    jobId,
                    accepted.current.connection.id,
                    LEASE_OWNER,
                    4,
                    AccountBusinessConnectionEnrichmentFailureCategory.NARA_UNAVAILABLE,
                ),
            ),
        ).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id=?",
                String::class.java,
                jobId,
            ),
        ).isEqualTo("PROCESSING")
        assertThat(count("account_business_connection_filter_contexts")).isZero()
    }

    @Test
    fun `signup run이 없는 기존 legacy 네 번째 lease는 기존 정책대로 회수한다`() {
        val claim = createLegacyAndClaim(insertAccount("legacy-expired@example.com"))
        jdbcTemplate.update(
            """
            UPDATE account_business_connection_enrichment_jobs
            SET attempt_count=4,
                last_attempt_started_at=CURRENT_TIMESTAMP - INTERVAL '2 seconds',
                lease_until=CURRENT_TIMESTAMP - INTERVAL '1 second',
                updated_at=CURRENT_TIMESTAMP - INTERVAL '2 seconds'
            WHERE id=?
            """.trimIndent(),
            claim.jobId,
        )

        assertThat(enrichmentPort.failNextExhaustedLease(FailExhaustedConnectionEnrichmentLeaseCommand())).isTrue()
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status, attempt_count, last_failure_category FROM account_business_connection_enrichment_jobs WHERE id=?",
                claim.jobId,
            ),
        ).containsEntry("status", "FAILED")
            .containsEntry("attempt_count", 4)
            .containsEntry("last_failure_category", "PROCESSING_TIMEOUT")
    }

    @Test
    fun `connection clear는 completed signup run과 terminal step을 불변으로 보존한다`() {
        val accountId = insertAccount("completed-clear@example.com")
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        completeSignupRun(accepted.current.enrichmentRun.id)

        connectionPort.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(accountId, NOW.plusMinutes(1)))

        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status, completed_steps FROM company_profile_enrichment_runs WHERE id=?",
                accepted.current.enrichmentRun.id,
            ),
        ).containsEntry("status", "COMPLETED").containsEntry("completed_steps", 3)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_profile_enrichment_steps WHERE run_id=? AND status='NO_DATA'",
                Long::class.java,
                accepted.current.enrichmentRun.id,
            ),
        ).isEqualTo(3)
    }

    private fun create(
        accountId: Long,
        idempotencyKey: UUID,
    ): AccountBusinessConnectionCreationOutcome =
        connectionPort.create(
            CreateAccountBusinessConnectionPersistenceCommand(
                connectionId = UUID.randomUUID(),
                enrichmentRunId = UUID.randomUUID(),
                enrichmentStepIds = stepIds(),
                accountId = accountId,
                businessNumber = BUSINESS_NUMBER,
                idempotencyKey = idempotencyKey,
                requestDigest = digester.digestNumberOnly(BUSINESS_NUMBER),
                connectedAt = NOW,
            ),
        )

    /** 다른 연결이 지금 transaction의 잠금을 기다리기 시작할 때까지 확인한다. */
    private fun awaitBlockedByCurrentTransaction() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (
            jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))",
                Boolean::class.java,
            ) != true
        ) {
            check(System.nanoTime() < deadline) { "잠금을 기다리는 연결이 없습니다." }
            Thread.sleep(20)
        }
    }

    private fun stepIds() = CompanyProfileEnrichmentPolicy.STEP_ORDER.associateWith { UUID.randomUUID() }

    private fun createLegacyAndClaim(
        accountId: Long,
    ): kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentClaim {
        val connectionId = insertLegacyConnection(accountId)
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_enrichment_jobs
                (id, connection_id, status, attempt_count, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, 'PENDING', 0, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            connectionId,
            NOW,
            NOW,
            NOW,
        )
        return requireNotNull(
            enrichmentPort.claimNext(
                ClaimAccountBusinessConnectionEnrichmentCommand(LEASE_OWNER, Duration.ofMinutes(1)),
            ),
        )
    }

    private fun insertLegacyConnection(accountId: Long): UUID {
        jdbcTemplate.update(
            """
            INSERT INTO business_identities(business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            ON CONFLICT (business_number) DO NOTHING
            """.trimIndent(),
            BUSINESS_NUMBER.value,
            NOW,
            NOW,
        )
        val connectionId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            accountId,
            BUSINESS_NUMBER.value,
            NOW,
            NOW,
            NOW,
        )
        return connectionId
    }

    private fun insertClaimedLegacyJob(
        connectionId: UUID,
        attemptCount: Int = 1,
    ): kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentClaim {
        val jobId = UUID.randomUUID()
        val startedAt = NOW.plusSeconds(1)
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_enrichment_jobs
                (id, connection_id, status, attempt_count, next_attempt_at, lease_owner, lease_until,
                 last_attempt_started_at, created_at, updated_at)
            VALUES (?, ?, 'PROCESSING', ?, NULL, ?, ?, ?, ?, ?)
            """.trimIndent(),
            jobId,
            connectionId,
            attemptCount,
            LEASE_OWNER,
            startedAt.plusSeconds(1),
            startedAt,
            NOW,
            startedAt,
        )
        return kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentClaim(
            jobId,
            connectionId,
            LEASE_OWNER,
            attemptCount,
            startedAt.plusSeconds(1),
            BUSINESS_NUMBER.value,
        )
    }

    private fun completeSignupNara(
        accountId: Long,
        candidates: List<AccountBusinessConnectionIndustryCandidate>,
    ) {
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        val runId = accepted.current.enrichmentRun.id
        val stepId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM company_profile_enrichment_steps WHERE run_id=? AND step_type='NARA_REGISTERED_INDUSTRIES'",
                    UUID::class.java,
                    runId,
                ),
            )
        candidates.forEach { candidate ->
            val industryId =
                jdbcTemplate
                    .query(
                        "SELECT id FROM industries WHERE code=?",
                        { rs, _ -> rs.getLong(1) },
                        candidate.code,
                    ).singleOrNull()
            jdbcTemplate.update(
                """
                INSERT INTO company_industry_observations
                    (run_id, step_id, registration_order, raw_industry_code, raw_industry_name,
                     representative, normalized_source_name, resolution_status, resolution_kind,
                     matched_industry_id, observed_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                runId,
                stepId,
                candidate.registrationOrder,
                candidate.code,
                candidate.sourceName,
                candidate.representative,
                candidate.sourceName?.replace(" ", "")?.lowercase(),
                if (industryId == null) "UNMAPPED" else "RESOLVED",
                if (industryId == null) null else "CURRENT_CODE",
                industryId,
                NOW.plusSeconds(2),
                NOW.plusSeconds(2),
            )
        }
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_steps
            SET status='SUCCESS', attempt_count=1, next_attempt_at=NULL, lease_owner=NULL, lease_until=NULL,
                last_attempt_started_at=?, completed_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            NOW.plusSeconds(1),
            NOW.plusSeconds(2),
            NOW.plusSeconds(2),
            stepId,
        )
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_runs
            SET status='RUNNING', completed_steps=1, started_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            NOW.plusSeconds(1),
            NOW.plusSeconds(2),
            runId,
        )
    }

    private fun completeSignupRun(runId: UUID) {
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_steps
            SET status='NO_DATA', attempt_count=1, next_attempt_at=NULL,
                last_attempt_started_at=?, completed_at=?, updated_at=?
            WHERE run_id=?
            """.trimIndent(),
            NOW.plusSeconds(1),
            NOW.plusSeconds(2),
            NOW.plusSeconds(2),
            runId,
        )
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_runs
            SET status='COMPLETED', completed_steps=3, started_at=?, completed_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            NOW.plusSeconds(1),
            NOW.plusSeconds(2),
            NOW.plusSeconds(2),
            runId,
        )
    }

    private fun completion(
        claim: kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentClaim,
        candidates: List<AccountBusinessConnectionIndustryCandidate>,
    ) = CompleteAccountBusinessConnectionEnrichmentCommand(
        claim.jobId,
        claim.connectionId,
        claim.leaseOwner,
        claim.attemptCount,
        candidates,
    )

    private fun candidate(
        order: Int,
        code: String,
        representative: Boolean,
    ) = AccountBusinessConnectionIndustryCandidate(order, code, "나라장터 업종 $code", representative)

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long {
        jdbcTemplate.update(
            "INSERT INTO industries (code, name, is_active) VALUES (?, ?, true) ON CONFLICT (code) DO NOTHING",
            code,
            name,
        )
        return requireNotNull(
            jdbcTemplate.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code),
        )
    }

    private fun insertCompany(businessNumber: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '테스트 회사', ?, '대표자', 'LEGACY')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )

    private fun count(table: String): Long = requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Long::class.java))

    private fun cleanFixtures() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts, companies, business_identities CASCADE")
        jdbcTemplate.update("DELETE FROM industries WHERE code IN ('1440')")
        jdbcTemplate.update(
            "UPDATE industries SET is_active=TRUE, deleted_at=NULL WHERE code IN (${V55_ANCHOR_CODES.joinToString { "?" }})",
            *V55_ANCHOR_CODES.toTypedArray(),
        )
    }

    private companion object {
        val V55_ANCHOR_CODES = listOf("4989", "4991", "4992", "4993", "4995", "4998", "4999", "6201", "6202", "6203")
        val BUSINESS_NUMBER = BusinessNumber("1234567891")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2020-08-13T01:00:00Z")
        val LEASE_OWNER: UUID = UUID.fromString("00000000-0000-0000-0000-000000000062")
    }
}
