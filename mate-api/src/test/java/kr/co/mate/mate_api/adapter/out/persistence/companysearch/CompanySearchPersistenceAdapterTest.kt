package kr.co.mate.mate_api.adapter.out.persistence.companysearch

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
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
class CompanySearchPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanySearchQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE company_membership_requests, company_positions, companies RESTART IDENTITY CASCADE")
    }

    @Test
    fun `name search orders exact prefix contains then VERIFIED and stable id`() {
        val contains = insertCompany("에이메이트상사", "1000000001", CompanyVerificationStatus.LEGACY)
        val prefixUnverified = insertCompany("메이트 물산", "1000000002", CompanyVerificationStatus.UNVERIFIED)
        val prefixVerified = insertCompany("메이트 건설", "1000000003", CompanyVerificationStatus.VERIFIED)
        val exactLegacy = insertCompany("메이트", "1000000004", CompanyVerificationStatus.LEGACY)
        val exactVerified = insertCompany("메이트", "1000000005", CompanyVerificationStatus.VERIFIED)
        val deleted = insertCompany("메이트 삭제", "1000000006", CompanyVerificationStatus.VERIFIED, deleted = true)

        val result = port.findPage(CompanySearchPageQuery("메이트", CompanySearchType.COMPANY_NAME, 0, 10))

        assertThat(result.content.map { it.companyId })
            .containsExactly(exactVerified, exactLegacy, prefixVerified, prefixUnverified, contains)
            .doesNotContain(deleted)
        assertThat(result.totalElements).isEqualTo(5)
        assertThat(result.content.map { it.verificationStatus })
            .contains(CompanyVerificationStatus.LEGACY, CompanyVerificationStatus.UNVERIFIED, CompanyVerificationStatus.VERIFIED)
    }

    @Test
    @DisplayName("등록명과 검색어의 공백을 무시하고 일치도에 따라 정렬하되 원래 회사명을 유지한다")
    fun findPage_differentSpacing_preservesRelevanceAndCount() {
        val contains = insertCompany("대한 메이트 건설", "1000000007", CompanyVerificationStatus.VERIFIED)
        val prefix = insertCompany("메이트건설산업", "1000000008", CompanyVerificationStatus.VERIFIED)
        val registeredName = "메이트\u00a0건설"
        val exact = insertCompany(registeredName, "1000000009", CompanyVerificationStatus.LEGACY)

        for (value in listOf(registeredName, "메이트건설", "메이트 건설", "메 이트  건 설")) {
            val query = CompanySearchPageQuery(value, CompanySearchType.COMPANY_NAME, 0, 2)
            val first = port.findPage(query)
            val second = port.findPage(query.copy(page = 1))

            assertThat(first.content.map { it.companyId }).containsExactly(exact, prefix)
            assertThat(first.content.first().companyName).isEqualTo(registeredName)
            assertThat(second.content.map { it.companyId }).containsExactly(contains)
            assertThat(first.totalElements).isEqualTo(3L)
            assertThat(second.totalElements).isEqualTo(3L)
        }
    }

    @Test
    @DisplayName("회사명에서 대소문자는 무시하고 퍼센트와 밑줄, 역슬래시는 문자 그대로 비교한다")
    fun findPage_likeCharacters_matchesLiteralNamesInOrder() {
        val contains = insertCompany("M123_\\ M%_\\", "1000000010", CompanyVerificationStatus.VERIFIED)
        val prefix = insertCompany("M%_\\건설", "1000000011", CompanyVerificationStatus.LEGACY)
        insertCompany("M%X\\ M%_X", "1000000012", CompanyVerificationStatus.VERIFIED)

        val result = port.findPage(CompanySearchPageQuery("m%_\\", CompanySearchType.COMPANY_NAME, 0, 10))

        assertThat(result.content.map { it.companyId }).containsExactly(prefix, contains)
        assertThat(result.totalElements).isEqualTo(2L)
    }

    @Test
    fun `business number is exact and page count uses the same relation`() {
        val expected = insertCompany("정확 회사", "2000000001", CompanyVerificationStatus.UNVERIFIED)
        insertCompany("다른 회사", "2000000002", CompanyVerificationStatus.VERIFIED)

        val result = port.findPage(CompanySearchPageQuery("2000000001", CompanySearchType.BUSINESS_NUMBER, 0, 1))

        assertThat(result.content.single().companyId).isEqualTo(expected)
        assertThat(result.totalElements).isEqualTo(1)
        assertThat(port.findPage(CompanySearchPageQuery("2000000001", CompanySearchType.BUSINESS_NUMBER, 1, 1)).content)
            .isEmpty()
        assertThat(port.findPage(CompanySearchPageQuery("2000000001", CompanySearchType.BUSINESS_NUMBER, Int.MAX_VALUE, 100)).content)
            .isEmpty()
    }

    @Test
    fun `active company lookup returns public fields and excludes deleted company`() {
        val active = insertCompany("활성 회사", "2000000003", CompanyVerificationStatus.VERIFIED)
        val deleted = insertCompany("삭제 회사", "2000000004", CompanyVerificationStatus.LEGACY, deleted = true)

        val result = requireNotNull(port.findActiveById(active))

        assertThat(result.companyName).isEqualTo("활성 회사")
        assertThat(result.businessNumber).isEqualTo("2000000003")
        assertThat(result.baseAddress).isEqualTo("서울특별시")
        assertThat(result.verificationStatus).isEqualTo(CompanyVerificationStatus.VERIFIED)
        assertThat(port.findActiveById(deleted)).isNull()
    }

    @Test
    fun `동일 번호의 인증 회사가 있으면 이름과 번호의 content count 직접 조회에서 source를 제외한다`() {
        val source = insertCompany("검색 source", "2000000091", CompanyVerificationStatus.UNVERIFIED)
        val target = insertCompany("검색 target", "2000000091", CompanyVerificationStatus.VERIFIED)
        for ((value, type) in listOf("검색" to CompanySearchType.COMPANY_NAME, "2000000091" to CompanySearchType.BUSINESS_NUMBER)) {
            val page = port.findPage(CompanySearchPageQuery(value, type, 0, 1))
            assertThat(page.content.map { it.companyId }).containsExactly(target)
            assertThat(page.totalElements).isEqualTo(1L)
            assertThat(port.findPage(CompanySearchPageQuery(value, type, 1, 1)).content).isEmpty()
        }
        assertThat(port.findActiveById(source)).isNull()
        assertThat(port.findActiveById(target)?.companyId).isEqualTo(target)
    }

    @Test
    fun `LEGACY도 source를 숨기지만 삭제된 인증 회사는 source 가입을 가리지 않는다`() {
        val source = insertCompany("검색 source", "2000000092", CompanyVerificationStatus.UNVERIFIED)
        val target = insertCompany("검색 target", "2000000092", CompanyVerificationStatus.LEGACY)
        assertThat(port.findActiveById(source)).isNull()
        jdbc.update("UPDATE companies SET deleted_at=? WHERE id=?", NOW, target)
        assertThat(port.findActiveById(source)?.companyId).isEqualTo(source)
        val page = port.findPage(CompanySearchPageQuery("2000000092", CompanySearchType.BUSINESS_NUMBER, 0, 10))
        assertThat(page.content.map { it.companyId }).containsExactly(source)
        assertThat(page.totalElements).isEqualTo(1L)
    }

    private fun insertCompany(
        name: String,
        businessNumber: String,
        status: CompanyVerificationStatus,
        deleted: Boolean = false,
    ): Long {
        val verifiedAt = NOW.takeIf { status == CompanyVerificationStatus.VERIFIED }
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, base_address,
                     verification_status, opening_date, verified_at, verification_evidence_purged_at, deleted_at,
                     created_at, updated_at)
                VALUES ('CONSTRUCTION', ?, ?, '대표자', '서울특별시', ?,
                        CASE WHEN ? = 'VERIFIED' THEN DATE '2020-01-01' ELSE NULL END,
                        ?, ?, CASE WHEN ? THEN ? ELSE NULL END, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
                status.name,
                status.name,
                verifiedAt,
                verifiedAt,
                deleted,
                NOW,
                NOW.minusDays(1),
                NOW,
            ),
        )
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
