package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.query.IndustrySearchPortQuery
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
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
        cleanupOwnedRows()
        restoreModifiedCategoryStates()
    }

    @AfterEach
    fun tearDown() {
        cleanupOwnedRows()
        restoreModifiedCategoryStates()
    }

    @Test
    @DisplayName("신규 업종 code는 insert되고 대분류 mapping이 저장된다")
    fun saveAll_newIndustry_insertsIndustryAndMappings() {
        val result =
            saveAll(
                listOf(
                    command(
                        code = PRIMARY_INDUSTRY_CODE,
                        name = "토목공사업",
                        categoryCodes = listOf("GENERAL_CONSTRUCTION", "SPECIALTY_CONSTRUCTION"),
                    ),
                ),
            )

        val row = findIndustryRow(PRIMARY_INDUSTRY_CODE)
        val categoryCodes = findActiveCategoryCodes(PRIMARY_INDUSTRY_CODE)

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
        saveAll(listOf(command(code = PRIMARY_INDUSTRY_CODE, name = "기존 업종")))

        val result =
            saveAll(
                listOf(
                    command(
                        code = PRIMARY_INDUSTRY_CODE,
                        name = "수정 업종",
                        isActive = false,
                        categoryCodes = listOf("IT_SOFTWARE"),
                    ),
                ),
            )

        val row = findIndustryRow(PRIMARY_INDUSTRY_CODE)
        val categoryCodes = findActiveCategoryCodes(PRIMARY_INDUSTRY_CODE)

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
        saveAll(listOf(command(code = PRIMARY_INDUSTRY_CODE, name = "삭제 전 업종")))
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", PRIMARY_INDUSTRY_CODE)

        val result = saveAll(listOf(command(code = PRIMARY_INDUSTRY_CODE, name = "재수집 업종")))

        val row = findIndustryRow(PRIMARY_INDUSTRY_CODE)

        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedDeletedCount).isEqualTo(1)
        assertThat(countIndustries()).isEqualTo(1)
        assertThat(row["name"]).isEqualTo("삭제 전 업종")
        assertThat(row["deleted_at"]).isNotNull()
        assertThat(industryMasterPort.findByCode(PRIMARY_INDUSTRY_CODE)).isNull()
    }

    @Test
    @DisplayName("is_active=false는 삭제가 아니라 나라장터 공식 비활성 상태로 저장된다")
    fun saveAll_inactiveOfficialIndustry_keepsActiveRowWithInactiveFlag() {
        saveAll(listOf(command(code = PRIMARY_INDUSTRY_CODE, isActive = false)))

        val row = findIndustryRow(PRIMARY_INDUSTRY_CODE)
        val found = industryMasterPort.findByCode(PRIMARY_INDUSTRY_CODE)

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
                    command(code = PRIMARY_INDUSTRY_CODE, name = "첫 번째 업종", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                    command(code = PRIMARY_INDUSTRY_CODE, name = "마지막 업종", categoryCodes = listOf("IT_SOFTWARE")),
                ),
            )

        assertThat(result.requestedCount).isEqualTo(2)
        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isZero()
        assertThat(countIndustries()).isEqualTo(1)
        assertThat(findIndustryRow(PRIMARY_INDUSTRY_CODE)["name"]).isEqualTo("마지막 업종")
        assertThat(findActiveCategoryCodes(PRIMARY_INDUSTRY_CODE)).containsExactly("IT_SOFTWARE")
    }

    @Test
    @DisplayName("업종 대분류 mapping은 command의 categoryCodes 기준으로 동기화된다")
    fun saveAll_existingIndustry_synchronizesCategoryMappings() {
        saveAll(
            listOf(
                command(
                    code = PRIMARY_INDUSTRY_CODE,
                    categoryCodes = listOf("GENERAL_CONSTRUCTION", "SPECIALTY_CONSTRUCTION"),
                ),
            ),
        )

        saveAll(
            listOf(
                command(
                    code = PRIMARY_INDUSTRY_CODE,
                    categoryCodes = listOf("SPECIALTY_CONSTRUCTION", "IT_SOFTWARE"),
                ),
            ),
        )

        assertThat(findActiveCategoryCodes(PRIMARY_INDUSTRY_CODE)).containsExactly("SPECIALTY_CONSTRUCTION", "IT_SOFTWARE")
        assertThat(isMappingDeleted(PRIMARY_INDUSTRY_CODE, "GENERAL_CONSTRUCTION")).isTrue()
    }

    @Test
    @DisplayName("존재하지 않는 대분류 code가 있으면 도메인 예외로 거절한다")
    fun saveAll_unknownCategoryCode_throwsDomainException() {
        assertThatThrownBy {
            saveAll(
                listOf(
                    command(code = SECONDARY_INDUSTRY_CODE, categoryCodes = listOf("UNKNOWN_CATEGORY")),
                ),
            )
        }.isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE)
    }

    @Test
    @DisplayName("code 기반 조회는 active row와 active mapping만 반환한다")
    fun findByCode_activeIndustry_returnsReadModelWithActiveCategoryCodes() {
        saveAll(listOf(command(code = PRIMARY_INDUSTRY_CODE, categoryCodes = listOf("GENERAL_CONSTRUCTION"))))
        jdbcTemplate.update(
            """
            INSERT INTO industry_category_mappings (industry_id, category_id, deleted_at)
            SELECT i.id, c.id, CURRENT_TIMESTAMP
            FROM industries i, industry_categories c
            WHERE i.code = ? AND c.code = ?
            """.trimIndent(),
            PRIMARY_INDUSTRY_CODE,
            "IT_SOFTWARE",
        )

        val found = industryMasterPort.findByCode(PRIMARY_INDUSTRY_CODE)

        assertThat(found?.code).isEqualTo(PRIMARY_INDUSTRY_CODE)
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
                command(code = PRIMARY_INDUSTRY_CODE, name = "활성 종합건설", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(
                    code = SECONDARY_INDUSTRY_CODE,
                    name = "비활성 종합건설",
                    isActive = false,
                    categoryCodes = listOf("GENERAL_CONSTRUCTION"),
                ),
                command(code = THIRD_INDUSTRY_CODE, name = "삭제 종합건설", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = FOURTH_INDUSTRY_CODE, name = "숨김 검토 업종", categoryCodes = listOf("ETC")),
                command(code = FIFTH_INDUSTRY_CODE, name = "제조 업종", categoryCodes = listOf("MANUFACTURING_SUPPLY")),
            ),
        )
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", THIRD_INDUSTRY_CODE)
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
                command(code = SECONDARY_INDUSTRY_CODE, name = "Alpha Electric", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                command(code = PRIMARY_INDUSTRY_CODE, name = "Alpha Electric", categoryCodes = listOf("SPECIALTY_CONSTRUCTION")),
                command(
                    code = THIRD_INDUSTRY_CODE,
                    name = "Beta Software",
                    categoryCodes = listOf("GENERAL_CONSTRUCTION", "IT_SOFTWARE"),
                ),
                command(
                    code = FOURTH_INDUSTRY_CODE,
                    name = "Hidden Electric",
                    isActive = false,
                    categoryCodes = listOf("GENERAL_CONSTRUCTION"),
                ),
                command(code = FIFTH_INDUSTRY_CODE, name = "Deleted Electric", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
            ),
        )
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE code = ?", FIFTH_INDUSTRY_CODE)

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

        val allCodes = all.items.map { it.code }
        assertThat(allCodes)
            .containsSubsequence(PRIMARY_INDUSTRY_CODE, SECONDARY_INDUSTRY_CODE, THIRD_INDUSTRY_CODE)
            .doesNotHaveDuplicates()
            .doesNotContain(FOURTH_INDUSTRY_CODE, FIFTH_INDUSTRY_CODE)
        assertThat(all.totalCount).isEqualTo(countActiveIndustries())
        assertThat(general.items.map { it.code }).containsExactly(SECONDARY_INDUSTRY_CODE, THIRD_INDUSTRY_CODE)
        assertThat(electric.items.map { it.code }).containsExactly(PRIMARY_INDUSTRY_CODE, SECONDARY_INDUSTRY_CODE)
        assertThat(generalElectric.items.map { it.code }).containsExactly(SECONDARY_INDUSTRY_CODE)
        assertThat(unknown.items).isEmpty()
        assertThat(unknown.totalCount).isZero()

        val betaSoftware = all.items.single { it.code == THIRD_INDUSTRY_CODE }
        assertThat(betaSoftware.categoryCodes).containsExactly("GENERAL_CONSTRUCTION", "IT_SOFTWARE")
    }

    @Test
    @DisplayName("업종 검색 keyword의 LIKE wildcard 문자는 일반 문자로 검색된다")
    fun searchIndustries_likeWildcardKeyword_treatsWildcardsAsLiteralText() {
        saveAll(
            listOf(
                command(code = PRIMARY_INDUSTRY_CODE, name = "Percent % License"),
                command(code = SECONDARY_INDUSTRY_CODE, name = "Under_score License"),
                command(code = THIRD_INDUSTRY_CODE, name = "Plain License"),
            ),
        )

        val percent = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = null, keyword = "%"))
        val underscore = industryMasterPort.searchIndustries(IndustrySearchPortQuery(categoryCode = null, keyword = "_"))

        assertThat(percent.items.map { it.code }).containsExactly(PRIMARY_INDUSTRY_CODE)
        assertThat(percent.totalCount).isEqualTo(1)
        assertThat(underscore.items.map { it.code }).containsExactly(SECONDARY_INDUSTRY_CODE)
        assertThat(underscore.totalCount).isEqualTo(1)
    }

    private fun command(
        code: String = PRIMARY_INDUSTRY_CODE,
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

    private fun cleanupOwnedRows() {
        jdbcTemplate.update(
            """
            DELETE FROM industry_category_mappings
            WHERE industry_id IN (SELECT id FROM industries WHERE code IN (?, ?, ?, ?, ?))
            """.trimIndent(),
            PRIMARY_INDUSTRY_CODE,
            SECONDARY_INDUSTRY_CODE,
            THIRD_INDUSTRY_CODE,
            FOURTH_INDUSTRY_CODE,
            FIFTH_INDUSTRY_CODE,
        )
        jdbcTemplate.update(
            "DELETE FROM industries WHERE code IN (?, ?, ?, ?, ?)",
            PRIMARY_INDUSTRY_CODE,
            SECONDARY_INDUSTRY_CODE,
            THIRD_INDUSTRY_CODE,
            FOURTH_INDUSTRY_CODE,
            FIFTH_INDUSTRY_CODE,
        )
    }

    private fun restoreModifiedCategoryStates() {
        jdbcTemplate.update(
            """
            UPDATE industry_categories
            SET is_active = TRUE, deleted_at = NULL
            WHERE code IN ('GENERAL_CONSTRUCTION', 'TRANSPORT_LOGISTICS', 'PROFESSIONAL_SERVICE')
            """.trimIndent(),
        )
    }

    private fun countIndustries(): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industries WHERE code IN (?, ?, ?, ?, ?)",
            Int::class.java,
            PRIMARY_INDUSTRY_CODE,
            SECONDARY_INDUSTRY_CODE,
            THIRD_INDUSTRY_CODE,
            FOURTH_INDUSTRY_CODE,
            FIFTH_INDUSTRY_CODE,
        ) ?: 0

    private fun countActiveIndustries(): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industries WHERE is_active = TRUE AND deleted_at IS NULL",
            Int::class.java,
        ) ?: 0

    private fun Any?.toInstant(): Instant =
        when (this) {
            is OffsetDateTime -> toInstant()
            is Timestamp -> toInstant()
            else -> error("지원하지 않는 시간 값입니다. value=$this")
        }

    companion object {
        private const val PRIMARY_INDUSTRY_CODE = "9301"
        private const val SECONDARY_INDUSTRY_CODE = "9302"
        private const val THIRD_INDUSTRY_CODE = "9303"
        private const val FOURTH_INDUSTRY_CODE = "9304"
        private const val FIFTH_INDUSTRY_CODE = "9305"
        private val SAVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-07-02T09:00:00+09:00")
    }
}

@TestConfiguration(proxyBeanMethods = false)
class IndustryMasterPersistenceFixedClockConfiguration {
    @Bean
    @Primary
    fun industryMasterPersistenceFixedClock(): Clock = Clock.fixed(Instant.parse("2026-07-02T00:00:00Z"), ZoneId.of("Asia/Seoul"))
}
