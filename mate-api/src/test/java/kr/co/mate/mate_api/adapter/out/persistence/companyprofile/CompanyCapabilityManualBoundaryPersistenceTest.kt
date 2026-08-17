package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CreateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyCapabilityManualBoundaryPersistenceTest {
    @Autowired
    private lateinit var adapter: CompanyCapabilityManualPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private var accountId = 0L
    private var companyId = 0L
    private val temporaryIndustryIds = mutableListOf<Long>()

    @BeforeEach
    fun setUp() {
        accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,password_hash,status) VALUES (?,'encoded','ACTIVE') RETURNING id",
                    Long::class.java,
                    "manual-boundary-${UUID.randomUUID()}@example.com",
                ),
            )
        companyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','manual-boundary',?,'representative','LEGACY') RETURNING id",
                    Long::class.java,
                    (businessSequence++).toString(),
                ),
            )
    }

    @AfterEach
    fun tearDown() {
        jdbc.update("DELETE FROM company_construction_capability_entry_history WHERE company_id=?", companyId)
        jdbc.update("DELETE FROM company_construction_capability_entries WHERE company_id=?", companyId)
        jdbc.update("DELETE FROM companies WHERE id=?", companyId)
        temporaryIndustryIds.forEach { jdbc.update("DELETE FROM industries WHERE id=?", it) }
        jdbc.update("DELETE FROM accounts WHERE id=?", accountId)
    }

    @Test
    fun `capability POST는 inactive 또는 soft-deleted industry를 거부한다`() {
        val inactiveId = insertIndustry(active = false, deleted = false)
        val deletedId = insertIndustry(active = true, deleted = true)
        val base = createCommand("업종검증", accountId, industryId())

        listOf(inactiveId, deletedId).forEach { targetIndustryId ->
            val error =
                assertThrows<MateException> {
                    tx { adapter.create(base.copy(industryId = targetIndustryId)) }
                }
            assertThat(error.errorCode).isEqualTo(CompanyProfileManualErrorCode.INDUSTRY_NOT_FOUND)
        }
        assertThat(entryCount()).isZero()
    }

    @Test
    fun `history write 실패는 앞선 current update까지 rollback한다`() {
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,assessment_year,value_source,version,is_active,confirmed_by_account_id,confirmed_at,created_at,updated_at) VALUES (?,?,?,'rollback','rollback',100,2025,'ADMIN_MANUAL',1,TRUE,?,?,?,?)",
            id,
            companyId,
            industryId(),
            accountId,
            NOW,
            NOW,
            NOW,
        )

        assertThrows<MateException> {
            tx {
                adapter.update(
                    UpdateCompanyCapabilityManualPersistenceCommand(
                        companyId,
                        accountId,
                        id,
                        CompanyCapabilityManualValues(BigDecimal("200"), 2026, false),
                        1L,
                        NOW.plusMinutes(1),
                    ),
                )
            }
        }

        val current =
            jdbc.queryForMap(
                "SELECT amount_krw,assessment_year,representative_license,version,confirmed_at FROM company_construction_capability_entries WHERE id=?",
                id,
            )
        assertThat(current["amount_krw"].toString()).isEqualTo("100")
        assertThat(current["assessment_year"]).isEqualTo(2025)
        assertThat(current["representative_license"]).isNull()
        assertThat(current["version"]).isEqualTo(1L)
        assertThat((current["confirmed_at"] as java.sql.Timestamp).toInstant()).isEqualTo(NOW.toInstant())
    }

    @Test
    fun `알 수 없는 FK constraint는 409 MateException으로 축약하지 않는다`() {
        val invalid = createCommand("잘못된확정자", Long.MAX_VALUE, industryId())

        val error = assertThrows<RuntimeException> { tx { adapter.create(invalid) } }

        assertThat(error).isNotInstanceOf(MateException::class.java)
        assertThat(entryCount()).isZero()
    }

    private fun createCommand(
        subject: String,
        confirmerId: Long,
        targetIndustryId: Long,
    ) = CreateCompanyCapabilityManualPersistenceCommand(
        companyId,
        confirmerId,
        targetIndustryId,
        CompanyCapabilityManualPolicy.validateCreate(subject, BigDecimal("100"), 2025, null, 2026),
        NOW,
    )

    private fun insertIndustry(
        active: Boolean,
        deleted: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO industries(name,code,is_active,deleted_at) VALUES ('manual-industry',?,?,?) RETURNING id",
                Long::class.java,
                "M${UUID.randomUUID().toString().replace("-", "").take(16)}",
                active,
                if (deleted) NOW else null,
            ),
        ).also(temporaryIndustryIds::add)

    private fun industryId(): Long = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))

    private fun entryCount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entries WHERE company_id=?",
                Long::class.java,
                companyId,
            ),
        )

    private fun <T> tx(block: () -> T): T = requireNotNull(transactionTemplate.execute { block() })

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        var businessSequence = 8_800_000_000L
    }
}
