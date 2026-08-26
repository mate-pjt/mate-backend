package kr.co.mate.mate_api.adapter.out.persistence.bid.region

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.region.RegionMetadataQueryPort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class RegionMetadataQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var queryPort: RegionMetadataQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    @DisplayName("현재 지역만 상위 code와 전체 이름 순서로 반환한다")
    fun findActiveRegions_excludesInactiveAndDeleted() {
        val parentId = insertRegion("TEST_META_1", "테스트도", "테스트도", 1, true, null)
        insertRegion("TEST_META_2", "나군", "테스트도 나군", 2, true, parentId)
        insertRegion("TEST_META_3", "가군", "테스트도 가군", 2, true, parentId)
        insertRegion("TEST_META_4", "숨김군", "테스트도 숨김군", 2, false, parentId)
        val deletedId = insertRegion("TEST_META_5", "삭제군", "테스트도 삭제군", 2, true, parentId)
        jdbcTemplate.update("UPDATE regions SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedId)
        val inactiveParentId = insertRegion("TEST_META_6", "비활성도", "비활성도", 1, false, null)
        insertRegion("TEST_META_7", "활성군", "비활성도 활성군", 2, true, inactiveParentId)
        val deletedParentId = insertRegion("TEST_META_8", "삭제도", "삭제도", 1, true, null)
        jdbcTemplate.update("UPDATE regions SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedParentId)
        insertRegion("TEST_META_9", "활성군", "삭제도 활성군", 2, true, deletedParentId)

        val result = queryPort.findActiveRegions().filter { it.code.startsWith("TEST_META_") }

        assertThat(result.map { it.code }).containsExactly("TEST_META_1", "TEST_META_3", "TEST_META_2")
        assertThat(result.drop(1).map { it.parentCode }).containsOnly("TEST_META_1")
        assertThat(result.map { it.code })
            .doesNotContain("TEST_META_4", "TEST_META_5", "TEST_META_6", "TEST_META_7", "TEST_META_8", "TEST_META_9")
    }

    private fun insertRegion(
        code: String,
        name: String,
        fullName: String,
        depth: Int,
        active: Boolean,
        parentId: Long?,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO regions (code, name, full_name, depth, is_active, parent_id)
                VALUES (?, ?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                code,
                name,
                fullName,
                depth,
                active,
                parentId,
            ),
        )
}
