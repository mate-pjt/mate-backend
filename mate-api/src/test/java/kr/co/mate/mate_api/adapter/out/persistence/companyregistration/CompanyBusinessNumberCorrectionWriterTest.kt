package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyBusinessNumberCorrectionWriterTest {
    @Autowired
    private lateinit var writer: CompanyBusinessNumberCorrectionWriter

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() = cleanFixtures()

    @AfterEach
    fun tearDown() = cleanFixtures()

    @Test
    fun `빈 새 번호로 옮겨도 회사와 구성원 직급 권한 식별자는 그대로 보존한다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        val before = ownershipRows(fixture)

        val outcome = correct(fixture.companyId)

        assertThat(outcome).isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.Corrected)
        assertThat(companyNumber(fixture.companyId)).isEqualTo(TARGET_NUMBER)
        assertThat(identityOwner(OLD_NUMBER)).isNull()
        assertThat(identityOwner(TARGET_NUMBER)).isEqualTo(fixture.companyId)
        assertThat(ownershipRows(fixture)).isEqualTo(before)
    }

    @Test
    fun `새 번호가 인증 회사에 연결되어 있으면 구분된 결과를 반환한다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        insertVerifiedCompany(TARGET_NUMBER)

        assertThat(correct(fixture.companyId))
            .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.TargetAlreadyVerified)
        assertUnchanged(fixture.companyId)
    }

    @Test
    fun `새 번호를 다른 미인증 회사가 사용하면 구분된 결과를 반환한다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        val other = insertOwnedCompany(TARGET_NUMBER, "other@example.com")

        assertThat(correct(fixture.companyId))
            .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.TargetOwnedByAnotherUnverifiedCompany)
        assertUnchanged(fixture.companyId)
        assertThat(identityOwner(TARGET_NUMBER)).isEqualTo(other.companyId)
    }

    @Test
    fun `기존 번호 연결이 더는 회사를 가리키지 않으면 소유 변경 결과를 반환한다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        jdbc.update("UPDATE business_identities SET unverified_company_id=NULL WHERE business_number=?", OLD_NUMBER)

        assertThat(correct(fixture.companyId))
            .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.OldIdentityOwnershipChanged)
        assertThat(companyNumber(fixture.companyId)).isEqualTo(OLD_NUMBER)
        assertThat(identityExists(TARGET_NUMBER)).isFalse()
    }

    @Test
    fun `회사가 더는 미인증 상태가 아니면 회사 상태 변경 결과를 반환한다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        jdbc.update(
            "UPDATE companies SET verification_status='LEGACY', representative_name='기존 대표' WHERE id=?",
            fixture.companyId,
        )

        assertThat(correct(fixture.companyId))
            .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged)
        assertThat(companyNumber(fixture.companyId)).isEqualTo(OLD_NUMBER)
        assertThat(identityExists(TARGET_NUMBER)).isFalse()
    }

    @Test
    fun `회사의 번호가 먼저 바뀌었으면 회사 상태 변경 결과를 반환한다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        insertEmptyIdentity(CHANGED_NUMBER)
        jdbc.update("UPDATE business_identities SET unverified_company_id=NULL WHERE business_number=?", OLD_NUMBER)
        jdbc.update("UPDATE companies SET business_number=? WHERE id=?", CHANGED_NUMBER, fixture.companyId)

        assertThat(correct(fixture.companyId))
            .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged)
        assertThat(companyNumber(fixture.companyId)).isEqualTo(CHANGED_NUMBER)
        assertThat(identityExists(TARGET_NUMBER)).isFalse()
    }

    @Test
    fun `회사 합치기 이력이 있으면 번호를 옮기지 않는다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        insertMergeHistory(fixture)

        assertThat(correct(fixture.companyId))
            .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.MergeHistoryExists)
        assertUnchanged(fixture.companyId)
        assertThat(identityExists(TARGET_NUMBER)).isFalse()
    }

    @Test
    fun `뒤 작업에서 예외가 나면 새 번호 행 생성부터 회사 번호 이동까지 모두 되돌린다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)

        assertThatThrownBy {
            dsl.transaction { configuration ->
                val tx = DSL.using(configuration)
                assertThat(writer.correct(tx, fixture.companyId, oldNumber(), targetNumber(), NOW))
                    .isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.Corrected)
                error("뒤 작업 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertUnchanged(fixture.companyId)
        assertThat(identityExists(TARGET_NUMBER)).isFalse()
    }

    @Test
    fun `두 사업자번호는 한 조회에서 번호 오름차순으로 잠근다`() {
        val fixture = insertOwnedCompany(OLD_NUMBER)
        insertEmptyIdentity(TARGET_NUMBER)
        val lockQueries = mutableListOf<String>()
        val listener =
            object : DefaultExecuteListener() {
                override fun executeStart(ctx: ExecuteContext) {
                    val sql = ctx.query()?.sql?.lowercase() ?: return
                    if (sql.contains("business_identities") && sql.contains("for update")) lockQueries += sql
                }
            }

        val outcome =
            dsl.transactionResult { configuration ->
                val observed = DSL.using(configuration.derive(DefaultExecuteListenerProvider(listener)))
                writer.correct(observed, fixture.companyId, oldNumber(), targetNumber(), NOW)
            }

        assertThat(outcome).isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.Corrected)
        assertThat(lockQueries).hasSize(1)
        assertThat(lockQueries.single()).contains("order by", "business_number\" asc", "for update")
    }

    private fun correct(companyId: Long): CompanyBusinessNumberCorrectionWriteOutcome =
        dsl.transactionResult { configuration ->
            writer.correct(DSL.using(configuration), companyId, oldNumber(), targetNumber(), NOW)
        }

    private fun insertOwnedCompany(
        businessNumber: String,
        email: String = "owner@example.com",
    ): Fixture {
        insertEmptyIdentity(businessNumber)
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name, verification_status, created_at, updated_at)
                    VALUES ('CONSTRUCTION', '미인증 회사', ?, NULL, 'UNVERIFIED', ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "UPDATE business_identities SET unverified_company_id=?, updated_at=? WHERE business_number=?",
            companyId,
            NOW,
            businessNumber,
        )
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    email,
                ),
            )
        val positionId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_positions(company_id, type, name, created_at, updated_at)
                    VALUES (?, 'REPRESENTATIVE', '대표자', ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    NOW,
                    NOW,
                ),
            )
        val membershipId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_memberships
                        (account_id, company_id, position_id, version, status, joined_at, created_at, updated_at)
                    VALUES (?, ?, ?, 1, 'ACTIVE', ?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    accountId,
                    companyId,
                    positionId,
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_membership_permissions(membership_id, permission_code, created_at)
            VALUES (?, 'COMPANY_VERIFICATION_DOCUMENT_MANAGE', ?)
            """.trimIndent(),
            membershipId,
            NOW,
        )
        return Fixture(companyId, accountId, positionId, membershipId)
    }

    private fun insertEmptyIdentity(businessNumber: String) {
        jdbc.update(
            """
            INSERT INTO business_identities(business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            """.trimIndent(),
            businessNumber,
            NOW,
            NOW,
        )
    }

    private fun insertVerifiedCompany(businessNumber: String): Long {
        insertEmptyIdentity(businessNumber)
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name, opening_date,
                         verification_status, verified_at, verification_evidence_purged_at, created_at, updated_at)
                    VALUES ('CONSTRUCTION', '인증 회사', ?, '인증 대표', DATE '2020-01-01',
                            'VERIFIED', ?, ?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                    NOW,
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            """
            UPDATE business_identities
            SET status='VERIFIED', verified_company_id=?, updated_at=?
            WHERE business_number=?
            """.trimIndent(),
            companyId,
            NOW,
            businessNumber,
        )
        return companyId
    }

    private fun insertMergeHistory(fixture: Fixture) {
        jdbc.update(
            """
            INSERT INTO company_merge_cases
                (business_number, type, status, verified_company_id, source_company_id,
                 initiated_by_account_id, initiator_membership_id, revision,
                 review_requested_by_account_id, review_requested_by_membership_id,
                 review_requested_at, manual_settings_decision, created_at, updated_at)
            VALUES (?, 'IN_PLACE_MEMBER_REVIEW', 'REVIEW_PENDING', ?, ?, ?, ?, 1, ?, ?, ?, 'NOT_APPLICABLE', ?, ?)
            """.trimIndent(),
            OLD_NUMBER,
            fixture.companyId,
            fixture.companyId,
            fixture.accountId,
            fixture.membershipId,
            fixture.accountId,
            fixture.membershipId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun ownershipRows(fixture: Fixture): List<Map<String, Any?>> =
        jdbc.queryForList(
            """
            SELECT m.id AS membership_id, m.company_id, m.account_id, m.position_id,
                   p.id AS stored_position_id, permission.membership_id AS permission_membership_id,
                   permission.permission_code
            FROM company_memberships m
            JOIN company_positions p ON p.id=m.position_id AND p.company_id=m.company_id
            JOIN company_membership_permissions permission ON permission.membership_id=m.id
            WHERE m.id=? AND p.id=?
            """.trimIndent(),
            fixture.membershipId,
            fixture.positionId,
        )

    private fun companyNumber(companyId: Long): String =
        requireNotNull(jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId))

    private fun identityOwner(businessNumber: String): Long? =
        jdbc.queryForObject(
            "SELECT unverified_company_id FROM business_identities WHERE business_number=?",
            Long::class.java,
            businessNumber,
        )

    private fun identityExists(businessNumber: String): Boolean =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM business_identities WHERE business_number=?)",
                Boolean::class.java,
                businessNumber,
            ),
        )

    private fun assertUnchanged(companyId: Long) {
        assertThat(companyNumber(companyId)).isEqualTo(OLD_NUMBER)
        assertThat(identityOwner(OLD_NUMBER)).isEqualTo(companyId)
    }

    private fun oldNumber() = BusinessNumber(OLD_NUMBER)

    private fun targetNumber() = BusinessNumber(TARGET_NUMBER)

    private fun cleanFixtures() {
        jdbc.execute("TRUNCATE TABLE accounts, companies, business_identities RESTART IDENTITY CASCADE")
    }

    private data class Fixture(
        val companyId: Long,
        val accountId: Long,
        val positionId: Long,
        val membershipId: Long,
    )

    private companion object {
        const val OLD_NUMBER = "1234567891"
        const val TARGET_NUMBER = "1111111119"
        const val CHANGED_NUMBER = "2222222227"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-30T10:00:00Z")
    }
}
