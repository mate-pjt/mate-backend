package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.participationregion.RegionNameLookupPort
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(RegionNameLookupPersistenceAdapter::class, TestcontainersConfiguration::class)
class RegionNameLookupPersistenceAdapterTest {
    @Autowired
    private lateinit var port: RegionNameLookupPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE region_names RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE regions RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("정규화된 지역명은 active 여부와 무관하게 살아있는 지역명 색인을 id 순서로 조회한다")
    fun findByNormalizedName_activeAndInactiveRegions_returnsBothLiveRowsInIdOrder() {
        val activeRegionId = insertRegion(code = "ACTIVE-REGION", fullName = "광주광역시", active = true)
        val inactiveRegionId = insertRegion(code = "OLD-REGION", fullName = "광주광역시 구명", active = false)
        insertRegionName(activeRegionId, name = "광주광역시", normalizedName = "광주광역시")
        insertRegionName(inactiveRegionId, name = "광주광역시 구명", normalizedName = "광주광역시")

        val results = port.findByNormalizedName("광주광역시")

        assertThat(results).hasSize(2)
        assertThat(results.map { it.regionId }).containsExactly(activeRegionId, inactiveRegionId)
        assertThat(results.map { it.regionActive }).containsExactly(true, false)
        assertThat(results.map { it.normalizedName }).containsOnly("광주광역시")
    }

    @Test
    @DisplayName("삭제된 지역명 색인과 삭제된 지역의 색인은 조회하지 않는다")
    fun findByNormalizedName_deletedNameOrRegion_excludesDeletedRows() {
        val liveRegionId = insertRegion(code = "LIVE-REGION", fullName = "대전광역시", active = true)
        val deletedNameRegionId = insertRegion(code = "DELETED-NAME", fullName = "삭제된 색인 지역", active = true)
        val deletedRegionId = insertRegion(code = "DELETED-REGION", fullName = "삭제된 지역", active = true)
        insertRegionName(liveRegionId, name = "대전광역시", normalizedName = "대전광역시")
        val deletedNameId = insertRegionName(deletedNameRegionId, name = "삭제된 색인", normalizedName = "대전광역시")
        insertRegionName(deletedRegionId, name = "삭제된 지역", normalizedName = "대전광역시")

        jdbcTemplate.update(
            "UPDATE region_names SET deleted_at = ? WHERE id = ?",
            OffsetDateTime.parse("2026-07-11T10:00:00+09:00"),
            deletedNameId,
        )
        jdbcTemplate.update(
            "UPDATE regions SET deleted_at = ? WHERE id = ?",
            OffsetDateTime.parse("2026-07-11T10:00:00+09:00"),
            deletedRegionId,
        )

        val results = port.findByNormalizedName("대전광역시")

        assertThat(results).extracting<Long> { it.regionId }.containsExactly(liveRegionId)
        assertThat(results.single().matchedName).isEqualTo("대전광역시")
    }

    @Test
    @DisplayName("같은 지역의 같은 정규화 이름은 이름 유형이 달라도 중복 저장할 수 없다")
    fun regionName_sameRegionAndNormalizedNameWithDifferentType_rejectsDuplicate() {
        val regionId = insertRegion(code = "UNIQUE-REGION", fullName = "전북특별자치도 익산시", active = true)
        insertRegionName(regionId, name = "전북특별자치도 익산시", normalizedName = "전북특별자치도 익산시")

        assertThatThrownBy {
            insertRegionName(
                regionId = regionId,
                name = "전북특별자치도 익산시",
                normalizedName = "전북특별자치도 익산시",
                nameType = "ALIAS",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun insertRegion(
        code: String,
        fullName: String,
        active: Boolean,
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO regions (code, name, full_name, depth, is_active)
            VALUES (?, ?, ?, 1, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            code,
            fullName,
            fullName,
            active,
        ) ?: error("지역 테스트 데이터 id를 만들 수 없습니다.")

    private fun insertRegionName(
        regionId: Long,
        name: String,
        normalizedName: String,
        nameType: String = "OFFICIAL_FULL_NAME",
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO region_names (region_id, name, normalized_name, name_type)
            VALUES (?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            regionId,
            name,
            normalizedName,
            nameType,
        ) ?: error("지역명 색인 테스트 데이터 id를 만들 수 없습니다.")
}
