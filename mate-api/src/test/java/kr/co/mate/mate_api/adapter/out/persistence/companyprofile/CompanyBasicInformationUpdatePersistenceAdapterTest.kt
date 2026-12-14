package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdateOutcome
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyBasicInformationPersistenceCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationAddress
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationEdit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyBasicInformationUpdatePersistenceAdapterTest {
    @Autowired
    private lateinit var adapter: CompanyBasicInformationUpdatePersistenceAdapter

    @Autowired
    private lateinit var reader: CompanyBasicProfileQueryPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `업종 추가·해제·대표 교체와 주소·개업일을 저장하고 재조회에 보인다`() {
        val fixture = fixture("9281000001")

        val outcome = adapter.update(command(fixture, listOf(fixture.codeB, fixture.codeC), fixture.codeC))

        assertThat(outcome).isEqualTo(CompanyBasicInformationUpdateOutcome.Updated)
        val stored = requireNotNull(reader.findActive(fixture.companyId))
        assertThat(stored.primaryIndustry?.code).isEqualTo(fixture.codeC)
        assertThat(stored.primaryIndustries.map { it.code }).containsExactly(fixture.codeB, fixture.codeC)
        assertThat(stored.zipCode).isEqualTo("04524")
        assertThat(stored.baseAddress).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(stored.detailAddress).isNull()
        assertThat(stored.openingDate).isEqualTo(LocalDate.of(2009, 2, 15))
        assertThat(stored.updatedAt).isEqualTo(CHANGED_AT)
        assertThat(stored.companyName).isEqualTo("메이트건설")
        assertThat(stored.businessNumber).isEqualTo("9281000001")
        assertThat(stored.representativeName).isEqualTo("김대표")

        // 목록에서 뺀 업종은 지우지 않고 해제 이력을 남기며, 화면에 안 보이는 업종은 그대로 둔다.
        assertThat(membership(fixture.membershipA)["deleted_at"]).isNotNull()
        assertThat(lastHistoryAction(fixture.membershipA)).isEqualTo("REMOVE")
        assertThat(membership(fixture.hiddenMembership)["deleted_at"]).isNull()
        assertThat(openHistoryCount(fixture.companyId)).isEqualTo(activeMembershipCount(fixture.companyId))
        assertThat(primaryCount(fixture.companyId)).isEqualTo(1)
        assertThat(representativeIndustryCode(fixture.companyId)).isEqualTo(fixture.codeC)

        // 같은 요청을 다시 저장해도 업종 이력이 늘지 않는다.
        val historyRows = historyCount(fixture.companyId)
        adapter.update(command(fixture, listOf(fixture.codeB, fixture.codeC), fixture.codeC))
        assertThat(historyCount(fixture.companyId)).isEqualTo(historyRows)
    }

    @Test
    fun `이미 보유한 다른 업종을 대표로 바꾸고 주소와 개업일을 비울 수 있다`() {
        val fixture = fixture("9281000003")

        adapter.update(command(fixture, listOf(fixture.codeA, fixture.codeB), fixture.codeB, address = null, openingDate = null))

        val stored = requireNotNull(reader.findActive(fixture.companyId))
        assertThat(stored.primaryIndustry?.code).isEqualTo(fixture.codeB)
        assertThat(stored.primaryIndustries.map { it.code }).containsExactly(fixture.codeA, fixture.codeB)
        assertThat(stored.baseAddress).isNull()
        assertThat(stored.zipCode).isNull()
        assertThat(stored.openingDate).isNull()
        assertThat(primaryCount(fixture.companyId)).isEqualTo(1)
    }

    @Test
    fun `모르는 업종이나 비활성 업종이 있으면 아무것도 바꾸지 않는다`() {
        val fixture = fixture("9281000004")
        val before = snapshot(fixture.companyId)

        listOf("T281NONE", fixture.hiddenCode).forEach { invalidCode ->
            val outcome = adapter.update(command(fixture, listOf(fixture.codeB, invalidCode), fixture.codeB))
            assertThat(outcome).isEqualTo(CompanyBasicInformationUpdateOutcome.UnknownIndustryCode)
        }

        assertThat(snapshot(fixture.companyId)).isEqualTo(before)
    }

    @Test
    fun `인증 상태가 허용하지 않는 개업일이면 아무것도 바꾸지 않는다`() {
        // 인증 회사는 개업일을 비울 수 없다.
        val verified = fixture("9281000006")
        jdbc.update(
            "UPDATE companies SET verification_status='VERIFIED', verified_at=created_at, " +
                "verification_evidence_purged_at=created_at WHERE id=?",
            verified.companyId,
        )
        val verifiedBefore = snapshot(verified.companyId)
        assertThat(adapter.update(command(verified, listOf(verified.codeB), verified.codeB, openingDate = null)))
            .isEqualTo(CompanyBasicInformationUpdateOutcome.OpeningDateRequired)
        assertThat(snapshot(verified.companyId)).isEqualTo(verifiedBefore)

        // 미인증 회사는 개업일을 새로 입력할 수 없다.
        val unverified = fixture("9281000007")
        jdbc.update("UPDATE companies SET verification_status='UNVERIFIED', opening_date=NULL WHERE id=?", unverified.companyId)
        val unverifiedBefore = snapshot(unverified.companyId)
        assertThat(adapter.update(command(unverified, listOf(unverified.codeB), unverified.codeB)))
            .isEqualTo(CompanyBasicInformationUpdateOutcome.OpeningDateNotAllowed)
        assertThat(snapshot(unverified.companyId)).isEqualTo(unverifiedBefore)

        // 미인증 회사도 개업일 없이 업종·주소는 저장할 수 있다.
        assertThat(adapter.update(command(unverified, listOf(unverified.codeB), unverified.codeB, openingDate = null)))
            .isEqualTo(CompanyBasicInformationUpdateOutcome.Updated)
    }

    @Test
    fun `인증 해제 뒤 다른 기본 정보를 저장해도 기존 개업일은 남는다`() {
        val fixture = fixture("9281000008")
        jdbc.update("UPDATE companies SET verification_status='UNVERIFIED' WHERE id=?", fixture.companyId)
        val result = adapter.update(command(fixture, listOf(fixture.codeB), fixture.codeB, openingDate = null))
        assertThat(result).isEqualTo(CompanyBasicInformationUpdateOutcome.Updated)
        assertThat(reader.findActive(fixture.companyId)?.openingDate).isEqualTo(LocalDate.of(2001, 1, 1))
    }

    @Test
    fun `삭제된 회사는 바꾸지 않는다`() {
        val fixture = fixture("9281000005")
        jdbc.update("UPDATE companies SET deleted_at=? WHERE id=?", CREATED_AT, fixture.companyId)

        val outcome = adapter.update(command(fixture, listOf(fixture.codeB), fixture.codeB))

        assertThat(outcome).isEqualTo(CompanyBasicInformationUpdateOutcome.CompanyNotFound)
        assertThat(historyCount(fixture.companyId)).isEqualTo(3)
    }

    private fun command(
        fixture: Fixture,
        codes: List<String>,
        primary: String,
        address: CompanyBasicInformationAddress? = CompanyBasicInformationAddress("04524", "서울특별시 중구 세종대로 110", null),
        openingDate: LocalDate? = LocalDate.of(2009, 2, 15),
    ) = UpdateCompanyBasicInformationPersistenceCommand(
        companyId = fixture.companyId,
        accountId = fixture.accountId,
        edit = CompanyBasicInformationEdit.of(codes, primary, address, openingDate, LocalDate.of(2026, 12, 4)),
        regionId = null,
        changedAt = CHANGED_AT,
    )

    /** 대표 A, 일반 B, 비활성 마스터 업종 H를 가진 회사와 아직 보유하지 않은 C 업종을 만든다. */
    private fun fixture(businessNumber: String): Fixture {
        val suffix = businessNumber.takeLast(2)
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    "basic-info-${UUID.randomUUID()}@example.com",
                ),
            )
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies
                        (type,company_name,business_number,representative_name,zip_code,base_address,detail_address,
                         opening_date,phone,verification_status,created_at,updated_at)
                    VALUES ('CONSTRUCTION','메이트건설',?,'김대표','99999','대전광역시 대덕구','2층',
                            '2001-01-01','02-1234-5678','LEGACY',?,?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                    CREATED_AT,
                    CREATED_AT,
                ),
            )
        val codeA = "T281A$suffix"
        val codeB = "T281B$suffix"
        val codeC = "T281C$suffix"
        val hiddenCode = "T281H$suffix"
        val industryA = insertIndustry(codeA, active = true)
        val industryB = insertIndustry(codeB, active = true)
        insertIndustry(codeC, active = true)
        val hiddenIndustry = insertIndustry(hiddenCode, active = false)
        val membershipA = insertMembership(companyId, industryA, primary = true, accountId)
        insertMembership(companyId, industryB, primary = false, accountId)
        val hiddenMembership = insertMembership(companyId, hiddenIndustry, primary = false, accountId)
        jdbc.update(
            """
            INSERT INTO company_industry_representative_states
                (company_id,representative_status,selected_company_industry_id,version,value_source,
                 confirmed_by_account_id,confirmed_at,created_at,updated_at)
            VALUES (?,'SELECTED',?,1,'USER_CONFIRMED',?,?,?,?)
            """.trimIndent(),
            companyId,
            membershipA,
            accountId,
            CREATED_AT,
            CREATED_AT,
            CREATED_AT,
        )
        return Fixture(accountId, companyId, codeA, codeB, codeC, hiddenCode, membershipA, hiddenMembership)
    }

    private fun insertIndustry(
        code: String,
        active: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO industries(code,name,is_active) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                code,
                "$code 공사업",
                active,
            ),
        )

    /** 실제 저장 경로처럼 업종 행과 열린 ADD 이력 구간을 함께 만든다. */
    private fun insertMembership(
        companyId: Long,
        industryId: Long,
        primary: Boolean,
        accountId: Long,
    ): Long {
        val membershipId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_industries
                        (company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,created_at,updated_at)
                    VALUES (?,?,?,'USER_CONFIRMED',?,?,1,?,?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    industryId,
                    primary,
                    accountId,
                    CREATED_AT,
                    CREATED_AT,
                    CREATED_AT,
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_industry_history
                (company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,
                 resulting_version,value_source,confirmed_by_account_id,valid_from,created_at)
            VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,?,1,'USER_CONFIRMED',?,?,?)
            """.trimIndent(),
            membershipId,
            companyId,
            industryId,
            primary,
            accountId,
            CREATED_AT,
            CREATED_AT,
        )
        return membershipId
    }

    private fun membership(id: Long): Map<String, Any?> = jdbc.queryForMap("SELECT * FROM company_industries WHERE id=?", id)

    private fun lastHistoryAction(membershipId: Long): String? =
        jdbc.queryForObject(
            "SELECT action FROM company_industry_history WHERE company_industry_id=? AND valid_to IS NULL",
            String::class.java,
            membershipId,
        )

    private fun historyCount(companyId: Long): Int = count("SELECT count(*) FROM company_industry_history WHERE company_id=?", companyId)

    private fun openHistoryCount(companyId: Long): Int =
        count(
            """
            SELECT count(*) FROM company_industry_history h
            JOIN company_industries m ON m.id=h.company_industry_id
            WHERE h.company_id=? AND h.valid_to IS NULL AND m.deleted_at IS NULL
            """.trimIndent(),
            companyId,
        )

    private fun activeMembershipCount(companyId: Long): Int =
        count("SELECT count(*) FROM company_industries WHERE company_id=? AND deleted_at IS NULL", companyId)

    private fun primaryCount(companyId: Long): Int =
        count("SELECT count(*) FROM company_industries WHERE company_id=? AND deleted_at IS NULL AND is_primary", companyId)

    private fun representativeIndustryCode(companyId: Long): String? =
        jdbc.queryForObject(
            """
            SELECT i.code FROM company_industry_representative_states s
            JOIN company_industries m ON m.id=s.selected_company_industry_id
            JOIN industries i ON i.id=m.industry_id
            WHERE s.company_id=? AND s.representative_status='SELECTED'
            """.trimIndent(),
            String::class.java,
            companyId,
        )

    private fun snapshot(companyId: Long): List<Map<String, Any?>> =
        jdbc.queryForList(
            "SELECT zip_code,base_address,detail_address,opening_date,region_id,updated_at FROM companies WHERE id=?",
            companyId,
        ) +
            jdbc.queryForList(
                "SELECT id,is_primary,version,deleted_at FROM company_industries WHERE company_id=? ORDER BY id",
                companyId,
            ) +
            jdbc.queryForList(
                "SELECT selected_company_industry_id,version FROM company_industry_representative_states WHERE company_id=?",
                companyId,
            ) +
            jdbc.queryForList("SELECT count(*) AS history FROM company_industry_history WHERE company_id=?", companyId)

    private fun count(
        sql: String,
        companyId: Long,
    ): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java, companyId))

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val codeA: String,
        val codeB: String,
        val codeC: String,
        val hiddenCode: String,
        val membershipA: Long,
        val hiddenMembership: Long,
    )

    private companion object {
        val CREATED_AT: OffsetDateTime = OffsetDateTime.parse("2026-12-01T00:00:00Z")
        val CHANGED_AT: OffsetDateTime = OffsetDateTime.parse("2026-12-04T03:00:00Z")
    }
}
