package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.SharedPostgresTestServers
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@Testcontainers
class IndustryReferenceResolutionMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var dataSource: DriverManagerDataSource

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(0)
        dataSource = DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        jdbc = JdbcTemplate(dataSource)
    }

    @Test
    fun `fresh DB에는 sparse target anchor 10건과 공식 successor 24건만 생성한다`() {
        flyway().migrate()

        val anchors =
            jdbc.query(
                """
                SELECT code, name, classification_code, classification_name, base_law_name,
                       base_law_article, base_law_url, related_regulation, included_license_text,
                       registered_at, changed_at
                FROM industries
                WHERE code IN ('4989', '4991', '4992', '4993', '4995', '4998', '4999', '6201', '6202', '6203')
                ORDER BY code
                """.trimIndent(),
            ) { row, _ ->
                SparseAnchor(
                    code = row.getString("code"),
                    name = row.getString("name"),
                    metadata =
                        listOf(
                            row.getObject("classification_code"),
                            row.getObject("classification_name"),
                            row.getObject("base_law_name"),
                            row.getObject("base_law_article"),
                            row.getObject("base_law_url"),
                            row.getObject("related_regulation"),
                            row.getObject("included_license_text"),
                            row.getObject("registered_at"),
                            row.getObject("changed_at"),
                        ),
                )
            }

        assertThat(anchors.map { it.code to it.name })
            .containsExactlyElementsOf(EXPECTED_ANCHORS)
        assertThat(anchors).allMatch { anchor -> anchor.metadata.all { it == null } }

        val actualRelations = seedRelations()
        assertThat(EXPECTED_RELATIONS - actualRelations.toSet()).isEmpty()
        assertThat(actualRelations.toSet() - EXPECTED_RELATIONS).isEmpty()
        assertThat(actualRelations).hasSize(EXPECTED_RELATIONS.size)
        assertThat(actualRelations).hasSize(24)

        val metadataViolations =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    SELECT count(*)
                    FROM industry_reference_mappings
                    WHERE mapping_version = 'CONSTRUCTION_SPECIALTY_2022_V1'
                      AND (
                          source_code IS NOT NULL
                          OR legal_regime <> 'CONSTRUCTION'
                          OR source_system <> 'COMMON'
                          OR mapping_kind <> 'OFFICIAL_SUCCESSOR'
                          OR is_deterministic = FALSE
                          OR is_active = FALSE
                          OR deleted_at IS NOT NULL
                          OR btrim(authority_name) = ''
                          OR btrim(authority_url) = ''
                          OR effective_from <> DATE '2022-01-01'
                      )
                    """.trimIndent(),
                    Int::class.java,
                ),
            )
        assertThat(metadataViolations).isZero()
    }

    @Test
    fun `기존 target 이름과 metadata는 표기 차이가 있어도 덮어쓰지 않는다`() {
        flyway(target = "60").migrate()
        jdbc.update(
            """
            INSERT INTO industries (code, name, classification_code, base_law_name, is_active)
            VALUES ('4989', '지반조성·포장공사업', '사용자분류', '기존근거', TRUE)
            """.trimIndent(),
        )

        flyway().migrate()

        val preserved =
            jdbc.queryForMap(
                "SELECT name, classification_code, base_law_name FROM industries WHERE code='4989'",
            )
        assertThat(preserved)
            .containsEntry("name", "지반조성·포장공사업")
            .containsEntry("classification_code", "사용자분류")
            .containsEntry("base_law_name", "기존근거")
        assertThat(seedRelations()).containsAll(EXPECTED_RELATIONS)
    }

    @Test
    fun `generated normalized name은 Kotlin normalizer와 같은 결과를 만든다`() {
        flyway().migrate()
        val values =
            listOf(
                "지반조성ㆍ포장공사업",
                "지반조성· 포장공사업",
                "지반조성・포장공사업",
                "지반조성.포장공사업",
                " GAS\t-\nABC(1)\r",
            )

        values.forEachIndexed { index, value ->
            jdbc.update(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE)",
                "PARITY$index",
                value,
            )
        }

        val actual =
            jdbc.queryForList(
                "SELECT normalized_name FROM industries WHERE code LIKE 'PARITY%' ORDER BY code",
                String::class.java,
            )
        assertThat(actual).containsExactlyElementsOf(values.map(IndustryNameNormalizer::normalize))
    }

    @Test
    fun `V61 index와 constraint는 active deterministic lookup 계약을 선언한다`() {
        flyway().migrate()

        val indexes =
            jdbc.queryForList(
                """
                SELECT indexname FROM pg_indexes
                WHERE schemaname='public'
                  AND tablename IN ('industries', 'industry_reference_mappings')
                """.trimIndent(),
                String::class.java,
            )
        assertThat(indexes)
            .contains(
                "idx_industries_active_normalized_name",
                "uq_industry_reference_mappings_active_target",
                "uq_industry_reference_mappings_version_relation",
                "idx_industry_reference_mappings_active_name",
                "idx_industry_reference_mappings_active_code",
                "idx_industry_reference_mappings_target",
            )

        val constraintDefinitions =
            jdbc.queryForList(
                """
                SELECT pg_get_constraintdef(constraint_row.oid)
                FROM pg_constraint constraint_row
                JOIN pg_class table_row ON table_row.oid = constraint_row.conrelid
                WHERE table_row.relname = 'industry_reference_mappings'
                """.trimIndent(),
                String::class.java,
            )
        val definitions = constraintDefinitions.joinToString(" ")
        assertThat(definitions)
            .contains("CONSTRUCTION", "ELECTRICAL", "INFORMATION_COMMUNICATION", "FIRE_FACILITY")
            .contains("G2B_REPORT", "G2B_NOTICE", "COMMON")
            .contains("NAME_ALIAS", "OFFICIAL_SUCCESSOR")
    }

    private fun seedRelations(): List<SeedRelation> =
        jdbc.query(
            """
            SELECT mapping.normalized_source_name, industry.code AS target_code,
                   mapping.display_subcategory_name
            FROM industry_reference_mappings mapping
            JOIN industries industry ON industry.id = mapping.target_industry_id
            WHERE mapping.mapping_version = 'CONSTRUCTION_SPECIALTY_2022_V1'
            ORDER BY mapping.normalized_source_name, industry.code, mapping.display_subcategory_name
            """.trimIndent(),
        ) { row, _ ->
            SeedRelation(
                sourceName = row.getString("normalized_source_name"),
                targetCode = row.getString("target_code"),
                displaySubcategory = row.getString("display_subcategory_name"),
            )
        }

    private fun flyway(target: String? = null): Flyway {
        val configuration =
            Flyway
                .configure()
                .dataSource(dataSource)
                .locations(MIGRATION_LOCATION)
                .cleanDisabled(false)
        if (target != null) {
            configuration.target(MigrationVersion.fromVersion(target))
        }
        return configuration.load()
    }

    private data class SparseAnchor(
        val code: String,
        val name: String,
        val metadata: List<Any?>,
    )

    private data class SeedRelation(
        val sourceName: String,
        val targetCode: String,
        val displaySubcategory: String,
    )

    private companion object {
        const val MIGRATION_LOCATION = "classpath:db/migration"

        val EXPECTED_ANCHORS =
            listOf(
                "4989" to "지반조성ㆍ포장공사업",
                "4991" to "금속창호ㆍ지붕건축물조립공사업",
                "4992" to "도장ㆍ습식ㆍ방수ㆍ석공사업",
                "4993" to "조경식재ㆍ시설물공사업",
                "4995" to "구조물해체ㆍ비계공사업",
                "4998" to "철강구조물공사업",
                "4999" to "수중ㆍ준설공사업",
                "6201" to "승강기ㆍ삭도공사업",
                "6202" to "기계설비ㆍ가스공사업",
                "6203" to "가스난방공사업",
            )

        val EXPECTED_RELATIONS =
            setOf(
                SeedRelation("토공사업", "4989", "토공사"),
                SeedRelation("포장공사업", "4989", "포장공사"),
                SeedRelation("보링그라우팅공사업", "4989", "보링ㆍ그라우팅ㆍ파일공사"),
                SeedRelation("금속구조물창호온실공사업", "4991", "금속구조물ㆍ창호ㆍ온실공사"),
                SeedRelation("지붕판금건축물조립공사업", "4991", "지붕판금ㆍ건축물조립공사"),
                SeedRelation("도장공사업", "4992", "도장공사"),
                SeedRelation("습식방수공사업", "4992", "습식ㆍ방수공사"),
                SeedRelation("석공사업", "4992", "석공사"),
                SeedRelation("조경식재공사업", "4993", "조경식재공사"),
                SeedRelation("조경시설물설치공사업", "4993", "조경시설물설치공사"),
                SeedRelation("비계구조물해체공사업", "4995", "구조물해체ㆍ비계공사"),
                SeedRelation("강구조물공사업", "4998", "철강구조물공사"),
                SeedRelation("철강재설치공사업", "4998", "철강구조물공사"),
                SeedRelation("수중공사업", "4999", "수중공사"),
                SeedRelation("준설공사업", "4999", "준설공사"),
                SeedRelation("승강기설치공사업", "6201", "승강기설치공사"),
                SeedRelation("삭도설치공사업", "6201", "삭도설치공사"),
                SeedRelation("기계설비공사업", "6202", "기계설비공사"),
                SeedRelation("가스시설시공업(제1종)", "6202", "가스시설공사(제1종)"),
                SeedRelation("가스시설시공업(제2종)", "6203", "가스시설공사(제2종)"),
                SeedRelation("가스시설시공업(제3종)", "6203", "가스시설공사(제3종)"),
                SeedRelation("난방시공업(제1종)", "6203", "난방공사(제1종)"),
                SeedRelation("난방시공업(제2종)", "6203", "난방공사(제2종)"),
                SeedRelation("난방시공업(제3종)", "6203", "난방공사(제3종)"),
            )

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = kr.co.mate.mate_api.SharedPostgresTestServers.migration.container
    }
}
