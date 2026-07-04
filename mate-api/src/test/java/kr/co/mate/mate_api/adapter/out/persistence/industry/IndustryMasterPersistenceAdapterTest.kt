package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.query.IndustrySearchPortQuery
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, IndustryMasterPersistenceFixedClockConfiguration::class)
class IndustryMasterPersistenceAdapterTest {
    @Autowired
    private lateinit var industryMasterPort: IndustryMasterPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE industry_category_mappings RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("UPDATE industry_categories SET is_active = TRUE, deleted_at = NULL")
    }

    @Test
    @DisplayName("신규 업종 code는 insert되고 대분류 mapping이 저장된다")
    fun saveAll_newIndustry_insertsIndustryAndMappings() {
        val result =
            saveAll(
                listOf(
                    command(
                        code = "0001",
                        name = "토목공사업",
                        categoryCodes = listOf("GENERAL_CONSTRUCTION", "SPECIALTY_CONSTRUCTION"),
                    ),
                ),
            )

        val row = findIndustryRow("0001")
        val categoryCodes = findActiveCategoryCodes("0001")

        assertThat(result.requestedCount).isEqualTo(1)
        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedDeletedCount).isZero()
        assertThat(row["name"]).isEqualTo("토목공사업")
        assertThat(row["classification_code"]).isEqualTo("01")
        assertThat(row["base_law_name"]).isEqualTo("건설산업기본법")
        assertThat(row["registered_at"].toInstant()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"))
        assertThat(row["changed_at"].toInstant()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"))
        assertThat(categoryCodes).containsExactly("GENERAL_CONSTRUCTION", "SPECIALTY_CONSTRUCTION")
    }

    @Test
    @DisplayName("active row의 같은 code 재수신은 기존 업종을 update한다")
    fun saveAll_sameActiveCode_updatesIndustry() {
        saveAll(listOf(command(code = "0001", name = "기존 업종")))

        val result =
            saveAll(
                listOf(
                    command(
                        code = "0001",
                        name = "수정 업종",
                        isActive = false,
                        categoryCodes = listOf("IT_SOFTWARE"),
                    ),
                ),
            )

        val row = findIndustryRow("0001")
        val categoryCodes = findActiveCategoryCodes("0001")

        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(countIndustries()).isEqualTo(1)
        assertThat(row["name"]).isEqualTo("수정 업종")
        assertThat(row["is_active"]).isEqualTo(false)
        assertThat(categoryCodes).containsExactly("IT_SOFTWARE")
    }

    @Test
    @DisplayName("soft-delete된 같은 code는 자동 복구하지 않고 skip한다")
    fun saveAll_softDeletedCode_skipsWithoutRestore() {
        saveAll(listOf(command(code = "0001", name = "삭제 전 업종")))
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", "0001")

        val result = saveAll(listOf(command(code = "0001", name = "재수집 업종")))

        val row = findIndustryRow("0001")

        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedDeletedCount).isEqualTo(1)
        assertThat(countIndustries()).isEqualTo(1)
        assertThat(row["name"]).isEqualTo("삭제 전 업종")
        assertThat(row["deleted_at"]).isNotNull()
        assertThat(industryMasterPort.findByCode("0001")).isNull()
    }

    @Test
    @DisplayName("is_active=false는 삭제가 아니라 나라장터 공식 비활성 상태로 저장된다")
    fun saveAll_inactiveOfficialIndustry_keepsActiveRowWithInactiveFlag() {
        saveAll(listOf(command(code = "0001", isActive = false)))

        val row = findIndustryRow("0001")
        val found = industryMasterPort.findByCode("0001")

        assertThat(row["is_active"]).isEqualTo(false)
        assertThat(row["deleted_at"]).isNull()
        assertThat(found?.isActive).isFalse()
    }

    @Test
    @DisplayName("한 batch의 동일 code는 마지막 command 값으로 한 번 저장된다")
    fun saveAll_duplicateCodeInBatch_persistsLastCommandOnce() {
        val result =
            saveAll(
                listOf(
                    command(code = "0001", name = "첫 번째 업종", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                    command(code = "0001", name = "마지막 업종", categoryCodes = listOf("IT_SOFTWARE")),
                ),
            )

        assertThat(result.requestedCount).isEqualTo(2)
        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isZero()
        assertThat(countIndustries()).isEqualTo(1)
        assertThat(findIndustryRow("0001")["name"]).isEqualTo("마지막 업종")
        assertThat(findActiveCategoryCodes("0001")).containsExactly("IT_SOFTWARE")
    }

    @Test
    @DisplayName("업종 대분류 mapping은 command의 categoryCodes 기준으로 동기화된다")
    fun saveAll_existingIndustry_synchronizesCategoryMappings() {
        saveAll(
            listOf(
                command(
                    code = "0001",
                    categoryCodes = listOf("GENERAL_CONSTRUCTION", "SPECIALTY_CONSTRUCTION"),
                ),
            ),
        )

        saveAll(
            listOf(
                command(
                    code = "0001",
                    categoryCodes = listOf("SPECIALTY_CONSTRUCTION", "IT_SOFTWARE"),
                ),
            ),
        )

        assertThat(findActiveCategoryCodes("0001")).containsExactly("SPECIALTY_CONSTRUCTION", "IT_SOFTWARE")
        assertThat(isMappingDeleted("0001", "GENERAL_CONSTRUCTION")).isTrue()
    }

    @Test
    @DisplayName("존재하지 않는 대분류 code가 있으면 도메인 예외로 거절한다")
    fun saveAll_unknownCategoryCode_throwsDomainException() {
        assertThatThrownBy {
            saveAll(
                listOf(
                    command(code = "0002", categoryCodes = listOf("UNKNOWN_CATEGORY")),
                ),
            )
        }.isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE)
    }

    @Test
    @DisplayName("code 기반 조회는 active row와 active mapping만 반환한다")
    fun findByCode_activeIndustry_returnsReadModelWithActiveCategoryCodes() {
        saveAll(listOf(command(code = "0001", categoryCodes = listOf("GENERAL_CONSTRUCTION"))))
        jdbcTemplate.update(
            """
            INSERT INTO industry_category_mappings (industry_id, category_id, deleted_at)
            SELECT i.id, c.id, CURRENT_TIMESTAMP
            FROM industries i, industry_categories c
            WHERE i.code = ? AND c.code = ?
            """.trimIndent(),
            "0001",
            "IT_SOFTWARE",
        )

        val found = industryMasterPort.findByCode("0001")

        assertThat(found?.code).isEqualTo("0001")
        assertThat(found?.name).isEqualTo("테스트 업종")
        assertThat(found?.categoryCodes).containsExactly("GENERAL_CONSTRUCTION")
    }

    @Test
    @DisplayName("대분류 목록은 soft-delete된 대분류를 제외하고 sort_order 순서로 조회된다")
    fun findCategories_returnsActiveCategoriesOrderedBySortOrder() {
        jdbcTemplate.update("UPDATE industry_categories SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", "GENERAL_CONSTRUCTION")

        val categories = industryMasterPort.findCategories()

        assertThat(categories)
            .extracting<String> { it.code }
            .doesNotContain("GENERAL_CONSTRUCTION")
        assertThat(categories.first().code).isEqualTo("SPECIALTY_CONSTRUCTION")
        assertThat(categories).isSortedAccordingTo(compareBy { it.sortOrder })
    }

    @Test
    @DisplayName("필터 대분류 목록은 노출 대상 대분류와 active 업종 수만 반환한다")
    fun findFilterCategories_returnsVisibleSearchOnlyCategoriesWithActiveIndustryCount() {
        saveAll(
            listOf(
                command(code = "0001", name = "활성 종합건설", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = "0002", name = "비활성 종합건설", isActive = false, categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = "0003", name = "삭제 종합건설", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = "0004", name = "숨김 검토 업종", categoryCodes = listOf("ETC")),
                command(code = "0005", name = "제조 업종", categoryCodes = listOf("MANUFACTURING_SUPPLY")),
            ),
        )
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", "0003")
        jdbcTemplate.update("UPDATE industry_categories SET is_active = FALSE WHERE code = ?", "TRANSPORT_LOGISTICS")
        jdbcTemplate.update("UPDATE industry_categories SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", "PROFESSIONAL_SERVICE")

        val categories = industryMasterPort.findFilterCategories()

        val codes = categories.map { it.code }
        assertThat(codes)
            .contains("GENERAL_CONSTRUCTION", "MANUFACTURING_SUPPLY")
            .doesNotContain("ETC", "TRANSPORT_LOGISTICS", "PROFESSIONAL_SERVICE")
        assertThat(categories).isSortedAccordingTo(compareBy({ it.sortOrder }, { it.code }))

        val categoriesByCode = categories.associateBy { it.code }
        assertThat(categoriesByCode.getValue("GENERAL_CONSTRUCTION").displayMode).isEqualTo("VISIBLE")
        assertThat(categoriesByCode.getValue("GENERAL_CONSTRUCTION").industryCount).isEqualTo(1)
        assertThat(categoriesByCode.getValue("MANUFACTURING_SUPPLY").displayMode).isEqualTo("SEARCH_ONLY")
        assertThat(categoriesByCode.getValue("MANUFACTURING_SUPPLY").industryCount).isEqualTo(1)
    }

    @Test
    @DisplayName("업종 검색은 active 업종에 category와 keyword 조건을 조합해 적용한다")
    fun searchIndustries_filtersActiveIndustriesByCategoryAndKeyword() {
        saveAll(
            listOf(
                command(code = "0002", name = "Alpha Electric", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = "0001", name = "Alpha Electric", categoryCodes = listOf("SPECIALTY_CONSTRUCTION")),
                command(code = "0003", name = "Beta Software", categoryCodes = listOf("GENERAL_CONSTRUCTION", "IT_SOFTWARE")),
                command(code = "0004", name = "Hidden Electric", isActive = false, categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = "0005", name = "Deleted Electric", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
            ),
        )
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", "0005")

        val all = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = null, keyword = null))
        val general = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = "GENERAL_CONSTRUCTION", keyword = null))
        val electric = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = null, keyword = "ELECTRIC"))
        val generalElectric =
            industryMasterPort.searchIndustries(
                IndustrySearchPortQuery(
                    categoryCode = "GENERAL_CONSTRUCTION",
                    keyword = "electric",
                ),
            )
        val unknown = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = "UNKNOWN_CATEGORY", keyword = null))

        assertThat(all.items.map { it.code }).containsExactly("0001", "0002", "0003")
        assertThat(all.totalCount).isEqualTo(3)
        assertThat(general.items.map { it.code }).containsExactly("0002", "0003")
        assertThat(electric.items.map { it.code }).containsExactly("0001", "0002")
        assertThat(generalElectric.items.map { it.code }).containsExactly("0002")
        assertThat(unknown.items).isEmpty()
        assertThat(unknown.totalCount).isZero()

        val betaSoftware = all.items.single { it.code == "0003" }
        assertThat(betaSoftware.categoryCodes).containsExactly("GENERAL_CONSTRUCTION", "IT_SOFTWARE")
    }

    @Test
    @DisplayName("업종 검색 keyword의 LIKE wildcard 문자는 일반 문자로 검색된다")
    fun searchIndustries_likeWildcardKeyword_treatsWildcardsAsLiteralText() {
        saveAll(
            listOf(
                command(code = "0001", name = "Percent % License"),
                command(code = "0002", name = "Under_score License"),
                command(code = "0003", name = "Plain License"),
            ),
        )

        val percent = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = null, keyword = "%"))
        val underscore = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = null, keyword = "_"))

        assertThat(percent.items.map { it.code }).containsExactly("0001")
        assertThat(percent.totalCount).isEqualTo(1)
        assertThat(underscore.items.map { it.code }).containsExactly("0002")
        assertThat(underscore.totalCount).isEqualTo(1)
    }

    private fun command(
        code: String = "0001",
        name: String = "테스트 업종",
        classificationCode: String? = "01",
        classificationName: String? = "공사업",
        baseLawName: String? = "건설산업기본법",
        baseLawArticle: String? = "제9조",
        baseLawUrl: String? = "https://example.com/law",
        relatedRegulation: String? = "관련 규정",
        includedLicenseText: String? = "포함 면허",
        isActive: Boolean = true,
        registeredAt: OffsetDateTime? = OffsetDateTime.parse("2026-01-01T09:00:00+09:00"),
        changedAt: OffsetDateTime? = OffsetDateTime.parse("2026-02-01T09:00:00+09:00"),
        categoryCodes: List<String> = listOf("GENERAL_CONSTRUCTION"),
    ): IndustryMasterSaveCommand =
        IndustryMasterSaveCommand(
            code = code,
            name = name,
            classificationCode = classificationCode,
            classificationName = classificationName,
            baseLawName = baseLawName,
            baseLawArticle = baseLawArticle,
            baseLawUrl = baseLawUrl,
            relatedRegulation = relatedRegulation,
            includedLicenseText = includedLicenseText,
            isActive = isActive,
            registeredAt = registeredAt,
            changedAt = changedAt,
            categoryCodes = categoryCodes,
        )

    private fun saveAll(commands: List<IndustryMasterSaveCommand>) = industryMasterPort.saveAll(commands, SAVED_AT)

    private fun findIndustryRow(code: String): Map<String, Any?> = jdbcTemplate.queryForMap("SELECT * FROM industries WHERE code = ?", code)

    private fun findActiveCategoryCodes(code: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT c.code
            FROM industry_category_mappings m
            JOIN industries i ON i.id = m.industry_id
            JOIN industry_categories c ON c.id = m.category_id
            WHERE i.code = ?
              AND m.deleted_at IS NULL
            ORDER BY c.sort_order, c.id
            """.trimIndent(),
            String::class.java,
            code,
        )

    private fun isMappingDeleted(
        industryCode: String,
        categoryCode: String,
    ): Boolean =
        jdbcTemplate.queryForObject(
            """
            SELECT m.deleted_at IS NOT NULL
            FROM industry_category_mappings m
            JOIN industries i ON i.id = m.industry_id
            JOIN industry_categories c ON c.id = m.category_id
            WHERE i.code = ? AND c.code = ?
            """.trimIndent(),
            Boolean::class.java,
            industryCode,
            categoryCode,
        ) ?: false

    private fun countIndustries(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM industries", Int::class.java) ?: 0

    private fun countMappings(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM industry_category_mappings", Int::class.java) ?: 0

    private fun Any?.toInstant(): Instant =
        when (this) {
            is OffsetDateTime -> toInstant()
            is Timestamp -> toInstant()
            else -> error("지원하지 않는 시간 값입니다. value=$this")
        }

    companion object {
        private val SAVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-07-02T09:00:00+09:00")
    }
}

@TestConfiguration(proxyBeanMethods = false)
class IndustryMasterPersistenceFixedClockConfiguration {
    @Bean
    @Primary
    fun industryMasterPersistenceFixedClock(): Clock = Clock.fixed(Instant.parse("2026-07-02T00:00:00Z"), ZoneId.of("Asia/Seoul"))
}
