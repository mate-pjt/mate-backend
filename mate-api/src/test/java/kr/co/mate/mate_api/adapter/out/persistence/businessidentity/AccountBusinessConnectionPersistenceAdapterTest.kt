package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCreationOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionEnrichmentPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionIndustryCandidate
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClaimAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompleteAccountBusinessConnectionEnrichmentCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CreateAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.FailExhaustedConnectionEnrichmentLeaseCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.ScheduleAccountBusinessConnectionEnrichmentRetryCommand
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentFailureCategory
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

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
    private lateinit var createUseCase: CreateAccountBusinessConnectionUseCase

    private val digester = CompanyOnboardingRequestDigester()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts, companies, business_identities, industries CASCADE")
    }

    @Test
    fun `최초 생성은 connection request job을 원자 생성하고 같은 번호 새 멱등 키는 connection만 재사용한다`() {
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
        assertThat(count("account_business_connection_enrichment_jobs")).isEqualTo(1)
    }

    @Test
    fun `같은 멱등 키의 하이픈 포함과 미포함 번호는 동일 payload replay로 수렴한다`() {
        val accountId = insertAccount("canonical@example.com")
        val key = UUID.randomUUID()

        val first = createUseCase.create(CreateAccountBusinessConnectionCommand(accountId, key, "123-45-67891"))
        val replay = createUseCase.create(CreateAccountBusinessConnectionCommand(accountId, key, "1234567891"))

        assertThat(replay.connectionId).isEqualTo(first.connectionId)
        assertThat(count("account_business_connection_requests")).isEqualTo(1)
        assertThat(count("account_business_connection_enrichment_jobs")).isEqualTo(1)
    }

    @Test
    fun `서로 다른 Account는 같은 미인증 사업자번호에 각자 연결할 수 있다`() {
        create(insertAccount("one@example.com"), UUID.randomUUID())
        create(insertAccount("two@example.com"), UUID.randomUUID())

        assertThat(count("business_identities")).isEqualTo(1)
        assertThat(count("account_business_connections")).isEqualTo(2)
        assertThat(count("account_business_connection_enrichment_jobs")).isEqualTo(2)
    }

    @Test
    fun `같은 멱등 키의 다른 번호와 같은 Account의 다른 active 번호는 각각 충돌하고 고아 identity를 남기지 않는다`() {
        val accountId = insertAccount("conflict@example.com")
        val key = UUID.randomUUID()
        create(accountId, key)
        val otherNumber = BusinessNumber("1111111119")
        val otherCommand =
            CreateAccountBusinessConnectionPersistenceCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                accountId,
                otherNumber,
                key,
                digester.digestNumberOnly(otherNumber),
                NOW,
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
        jdbcTemplate.update(
            """
            INSERT INTO company_memberships (account_id, company_id, role, status, joined_at)
            VALUES (?, ?, 'VIEWER', 'ACTIVE', ?)
            """.trimIndent(),
            membershipAccount,
            membershipCompany,
            NOW,
        )
        assertThat(create(membershipAccount, UUID.randomUUID()))
            .isEqualTo(AccountBusinessConnectionCreationOutcome.AccountAlreadyHasCompany)
        assertThat(count("account_business_connections")).isZero()
    }

    @Test
    fun `뒤 등록순 representative가 앞 등록순 non-representative보다 주력업종으로 우선한다`() {
        val firstIndustry = insertIndustry("1440", "앞 일반 업종")
        val representativeIndustry = insertIndustry("4991", "뒤 대표 업종")
        val accountId = insertAccount("representative@example.com")
        val claim = createAndClaim(accountId)

        assertThat(
            enrichmentPort.complete(
                completion(
                    claim,
                    listOf(candidate(1, "1440", false), candidate(2, "4991", true)),
                ),
            ),
        ).isTrue()

        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry?.industryId).isEqualTo(representativeIndustry)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry?.industryId).isNotEqualTo(firstIndustry)
    }

    @Test
    fun `representative 동률과 representative 없음은 각각 registrationOrder 오름차순으로 결정한다`() {
        val orderOne = insertIndustry("1440", "등록순 1")
        val orderTwo = insertIndustry("4991", "등록순 2")

        val tiedAccount = insertAccount("tie@example.com")
        val tiedClaim = createAndClaim(tiedAccount)
        assertThat(
            enrichmentPort.complete(
                completion(
                    tiedClaim,
                    listOf(candidate(2, "4991", true), candidate(1, "1440", true)),
                ),
            ),
        ).isTrue()
        assertThat(connectionPort.findCurrent(tiedAccount)?.primaryIndustry?.industryId).isEqualTo(orderOne)

        val noRepresentativeAccount = insertAccount("none@example.com")
        val noRepresentativeClaim = createAndClaim(noRepresentativeAccount)
        assertThat(
            enrichmentPort.complete(
                completion(
                    noRepresentativeClaim,
                    listOf(candidate(2, "4991", false), candidate(1, "1440", false)),
                ),
            ),
        ).isTrue()
        assertThat(connectionPort.findCurrent(noRepresentativeAccount)?.primaryIndustry?.industryId).isEqualTo(orderOne)
        assertThat(connectionPort.findCurrent(noRepresentativeAccount)?.primaryIndustry?.industryId).isNotEqualTo(orderTwo)
    }

    @Test
    fun `context FK의 업종 master가 inactive 또는 soft-deleted면 현재 조회는 주력업종 null을 반환한다`() {
        val industryId = insertIndustry("1440", "활성 업종")
        val accountId = insertAccount("inactive@example.com")
        val claim = createAndClaim(accountId)
        assertThat(enrichmentPort.complete(completion(claim, listOf(candidate(1, "1440", true))))).isTrue()
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry?.industryId).isEqualTo(industryId)

        jdbcTemplate.update("UPDATE industries SET is_active = false WHERE id = ?", industryId)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry).isNull()

        jdbcTemplate.update("UPDATE industries SET is_active = true, deleted_at = CURRENT_TIMESTAMP WHERE id = ?", industryId)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry).isNull()
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)
    }

    @Test
    fun `미매핑 나라장터 업종은 job만 SUCCEEDED로 끝내고 context를 만들지 않는다`() {
        val accountId = insertAccount("unmapped@example.com")
        val claim = createAndClaim(accountId)

        assertThat(
            enrichmentPort.complete(completion(claim, listOf(candidate(1, "UNMAPPED", true)))),
        ).isTrue()

        assertThat(connectionPort.findCurrent(accountId)?.enrichmentStatus)
            .isEqualTo(AccountBusinessConnectionEnrichmentStatus.SUCCEEDED)
        assertThat(connectionPort.findCurrent(accountId)?.primaryIndustry).isNull()
        assertThat(count("account_business_connection_filter_contexts")).isZero()
    }

    @Test
    fun `첫 Nara 실패는 5초 뒤 같은 job 재시도로 예약하고 connection은 ACTIVE로 유지한다`() {
        val accountId = insertAccount("retry@example.com")
        val claim = createAndClaim(accountId)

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
            connectionPort
                .findCurrent(accountId)
                ?.connection
                ?.status
                ?.name,
        ).isEqualTo("ACTIVE")
        assertThat(connectionPort.findCurrent(accountId)?.enrichmentStatus)
            .isEqualTo(AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT)
    }

    @Test
    fun `해제는 context를 삭제하고 job을 취소하며 processing worker의 늦은 완료를 차단한다`() {
        val industryId = insertIndustry("1440", "활성 업종")
        val accountId = insertAccount("clear@example.com")
        val claim = createAndClaim(accountId)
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
    fun `활성 connection의 job이 없으면 해제 transaction은 connection을 CLEARED로 진행하지 않는다`() {
        val accountId = insertAccount("missing-job@example.com")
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
        jdbcTemplate.update(
            "DELETE FROM account_business_connection_enrichment_jobs WHERE connection_id = ?",
            accepted.current.connection.id,
        )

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
    fun `네 번째 PROCESSING lease 만료는 외부 호출 없이 PROCESSING_TIMEOUT FAILED로 회수한다`() {
        val accountId = insertAccount("expired@example.com")
        val accepted = create(accountId, UUID.randomUUID()) as AccountBusinessConnectionCreationOutcome.Accepted
        jdbcTemplate.update(
            """
            UPDATE account_business_connection_enrichment_jobs
            SET status = 'PROCESSING', attempt_count = 4, next_attempt_at = NULL,
                lease_owner = ?, lease_until = ?, last_attempt_started_at = ?,
                last_failure_category = NULL, completed_at = NULL, updated_at = ?
            WHERE connection_id = ?
            """.trimIndent(),
            LEASE_OWNER,
            NOW.plusSeconds(2),
            NOW.plusSeconds(1),
            NOW.plusSeconds(1),
            accepted.current.connection.id,
        )

        assertThat(enrichmentPort.failNextExhaustedLease(FailExhaustedConnectionEnrichmentLeaseCommand())).isTrue()
        assertThat(
            jdbcTemplate.queryForMap(
                """
                SELECT status, attempt_count, last_failure_category
                FROM account_business_connection_enrichment_jobs
                WHERE connection_id = ?
                """.trimIndent(),
                accepted.current.connection.id,
            ),
        ).containsEntry("status", "FAILED")
            .containsEntry("attempt_count", 4)
            .containsEntry("last_failure_category", "PROCESSING_TIMEOUT")
    }

    private fun create(
        accountId: Long,
        idempotencyKey: UUID,
    ): AccountBusinessConnectionCreationOutcome =
        connectionPort.create(
            CreateAccountBusinessConnectionPersistenceCommand(
                UUID.randomUUID(),
                UUID.randomUUID(),
                accountId,
                BUSINESS_NUMBER,
                idempotencyKey,
                digester.digestNumberOnly(BUSINESS_NUMBER),
                NOW,
            ),
        )

    private fun createAndClaim(accountId: Long) =
        create(accountId, UUID.randomUUID()).let {
            require(it is AccountBusinessConnectionCreationOutcome.Accepted)
            requireNotNull(
                enrichmentPort.claimNext(
                    ClaimAccountBusinessConnectionEnrichmentCommand(LEASE_OWNER, Duration.ofMinutes(1)),
                ),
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
                "INSERT INTO accounts (email, password_hash, status) VALUES (?, 'encoded', 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, true) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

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

    private companion object {
        val BUSINESS_NUMBER = BusinessNumber("1234567891")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2020-08-13T01:00:00Z")
        val LEASE_OWNER: UUID = UUID.fromString("00000000-0000-0000-0000-000000000062")
    }
}
