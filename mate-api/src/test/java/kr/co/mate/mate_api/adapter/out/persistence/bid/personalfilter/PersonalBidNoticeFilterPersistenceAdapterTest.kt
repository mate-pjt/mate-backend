package kr.co.mate.mate_api.adapter.out.persistence.bid.personalfilter

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSourceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterReferenceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.command.ReplacePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.result.PersonalBidNoticeFilterReplaceResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class PersonalBidNoticeFilterPersistenceAdapterTest {
    @Autowired
    private lateinit var snapshots: PersonalBidNoticeFilterPersistencePort

    @Autowired
    private lateinit var references: PersonalBidNoticeFilterReferenceQueryPort

    @Autowired
    private lateinit var companySources: CurrentCompanyBidNoticeFilterSourceQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE accounts, companies RESTART IDENTITY CASCADE")
        jdbc.update("DELETE FROM industries WHERE code LIKE 'PF-%'")
    }

    @AfterEach
    fun tearDown() {
        jdbc.execute("TRUNCATE TABLE accounts, companies RESTART IDENTITY CASCADE")
        jdbc.update("DELETE FROM industries WHERE code LIKE 'PF-%'")
    }

    @Test
    fun `row 없음과 명시적 empty row를 구분하고 같은 empty 재시도는 version을 올리지 않는다`() {
        val accountId = insertAccount()

        assertThat(snapshots.find(accountId)).isNull()
        val first = replace(accountId, null, PersonalBidNoticeFilter.empty()).saved()
        val retry = replace(accountId, null, PersonalBidNoticeFilter.empty()).saved()

        assertThat(first.version).isEqualTo(1L)
        assertThat(retry.version).isEqualTo(1L)
        assertThat(retry.filter).isEqualTo(PersonalBidNoticeFilter.empty())
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_bid_notice_filters", Int::class.java)).isEqualTo(1)
    }

    @Test
    fun `협상계약을 기존 네 계약방법과 함께 저장하고 복원한다`() {
        val accountId = insertAccount()
        val filter = PersonalBidNoticeFilter(contractMethods = ContractMethod.entries.toSet())

        replace(accountId, null, filter).saved()

        val restored = requireNotNull(snapshots.find(accountId)).filter.contractMethods
        assertThat(restored).containsExactlyInAnyOrderElementsOf(filter.contractMethods)
        assertThat(restored).contains(ContractMethod.NEGOTIATED)
    }

    @Test
    fun `전체 snapshot은 canonical 순서로 round trip하고 같은 값 stale retry는 현재 version을 반환한다`() {
        val accountId = insertAccount()
        val filter =
            PersonalBidNoticeFilter(
                bidTypes = linkedSetOf(BidType.SERVICE, BidType.CONSTRUCTION),
                regionCodes = linkedSetOf("26", "11"),
                industryCodes = linkedSetOf("PF-B", "PF-A"),
                contractMethods = linkedSetOf(ContractMethod.PRIVATE, ContractMethod.GENERAL),
                dateType = PersonalBidNoticeDateType.BID_CLOSE,
                dateFrom = LocalDate.parse("2026-08-01"),
                dateTo = LocalDate.parse("2026-08-31"),
                amountType = PersonalBidNoticeAmountType.BASE_PRICE,
                amountMin = 100L,
                amountMax = 200L,
                regionOnly = true,
                jointContract = PersonalBidNoticeJointContract.REQUIRED,
            )

        val first = replace(accountId, null, PersonalBidNoticeFilter.empty()).saved()
        val current = replace(accountId, first.version, filter).saved()
        val retry = replace(accountId, first.version, filter.copy()).saved()

        assertThat(first.version).isEqualTo(1L)
        assertThat(current.version).isEqualTo(2L)
        assertThat(retry.version).isEqualTo(2L)
        assertThat(snapshots.find(accountId)?.filter).isEqualTo(filter)
        assertThat(
            jdbc.queryForObject(
                "SELECT array_to_string(region_codes, ',') FROM account_bid_notice_filters WHERE account_id=?",
                String::class.java,
                accountId,
            ),
        ).isEqualTo("11,26")
    }

    @Test
    fun `같은 expectedVersion의 서로 다른 동시 수정은 하나만 저장한다`() {
        val accountId = insertAccount()
        replace(accountId, null, PersonalBidNoticeFilter.empty()).saved()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                listOf("11", "26").map { region ->
                    executor.submit<PersonalBidNoticeFilterReplaceResult> {
                        check(start.await(5, TimeUnit.SECONDS))
                        replace(accountId, 1L, PersonalBidNoticeFilter(regionCodes = setOf(region)))
                    }
                }
            start.countDown()
            val results = futures.map { it.get(10, TimeUnit.SECONDS) }

            assertThat(results.count { it is PersonalBidNoticeFilterReplaceResult.Saved }).isEqualTo(1)
            assertThat(results.count { it is PersonalBidNoticeFilterReplaceResult.Conflict }).isEqualTo(1)
            assertThat(snapshots.find(accountId)?.version).isEqualTo(2L)
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `reference validation은 global active master를 보고 company source는 active own industry만 반환한다`() {
        val accountId = insertAccount()
        val companyId = insertCompany("ANY")
        val activeIndustry = insertIndustry("PF-A", active = true)
        val inactiveIndustry = insertIndustry("PF-I", active = false)
        insertCompanyIndustry(companyId, activeIndustry)
        insertCompanyIndustry(companyId, inactiveIndustry)

        val source = requireNotNull(companySources.findActive(companyId))

        assertThat(source.regionCode).isNotBlank()
        assertThat(source.industryCodes).containsExactly("PF-A")
        assertThat(source.preferredAmountRange).isEqualTo(PreferredBidNoticeAmountRange.ANY)
        assertThat(references.findActiveIndustryCodes(setOf("PF-A", "PF-I"))).containsExactly("PF-A")
        assertThat(references.findActiveRegionCodes(setOf(requireNotNull(source.regionCode), "missing")))
            .containsExactly(requireNotNull(source.regionCode))
        assertThat(accountId).isPositive()
    }

    private fun replace(
        accountId: Long,
        expectedVersion: Long?,
        filter: PersonalBidNoticeFilter,
    ): PersonalBidNoticeFilterReplaceResult =
        snapshots.replace(ReplacePersonalBidNoticeFilterCommand(accountId, expectedVersion, filter, NOW))

    private fun PersonalBidNoticeFilterReplaceResult.saved() = (this as PersonalBidNoticeFilterReplaceResult.Saved).snapshot

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "personal-filter-${System.nanoTime()}@example.com",
            ),
        )

    private fun insertCompany(preference: String?): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(
                    type, company_name, business_number, representative_name, verification_status,
                    preferred_bid_notice_amount_range, region_id
                ) VALUES ('CLIENT', '필터 회사', ?, '대표자', 'LEGACY', ?,
                    (SELECT id FROM regions WHERE is_active=TRUE AND deleted_at IS NULL ORDER BY depth, id LIMIT 1)
                ) RETURNING id
                """.trimIndent(),
                Long::class.java,
                nextBusinessNumber(),
                preference,
            ),
        )

    private fun insertIndustry(
        code: String,
        active: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO industries(code,name,is_active) VALUES (?, ?, ?) RETURNING id",
                Long::class.java,
                code,
                "테스트 $code",
                active,
            ),
        )

    private fun insertCompanyIndustry(
        companyId: Long,
        industryId: Long,
    ) {
        jdbc.update(
            "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source) VALUES (?,?,FALSE,'USER_CONFIRMED')",
            companyId,
            industryId,
        )
    }

    private fun nextBusinessNumber(): String = (System.nanoTime() % 10_000_000_000L).toString().padStart(10, '0')

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T12:00:00Z")
    }
}
