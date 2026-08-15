package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class IndustryInclusionReconciliationIntegrationTest {
    @Autowired
    private lateinit var useCase: IndustryInclusionReconciliationUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industry_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("같은 bounded 범위를 반복 실행하면 최신 요구조건 snapshot과 active 색인이 변경 0건으로 수렴한다")
    fun reconcile_sameCursorTwice_convergesSnapshotsAndIndustryIndex() {
        val requirementId = insertLatestLicenseRequirementWithInclusionRelations()

        val first = useCase.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 1))
        val second = useCase.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 1))

        assertThat(first.processedRequirementCount).isEqualTo(1)
        assertThat(first.updatedSnapshotCount).isEqualTo(2)
        assertThat(first.nextRequirementId).isEqualTo(requirementId)
        assertThat(first.hasMore).isFalse()
        assertThat(second.processedRequirementCount).isEqualTo(1)
        assertThat(second.updatedSnapshotCount).isZero()
        assertThat(countActiveSnapshots(requirementId)).isEqualTo(2)
        assertThat(activeSnapshotStatuses(requirementId))
            .containsExactly("4013" to "LEGACY_COMPATIBLE", "5211" to "ACTIVE")
        assertThat(activeIndexCodes()).containsExactly("5211", "5246")
    }

    private fun insertLatestLicenseRequirementWithInclusionRelations(): Long {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        insertIndustry("5211", "식품소분업")
        val industryPayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO industry_source_payloads (
                        source, operation, request_key, request_params, payload_json, fetched_at, status
                    ) VALUES ('NARA', 'getIndstrytyBaseLawrgltInfoList', ?, '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, 'PROCESSED')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "reconciliation-industry-${UUID.randomUUID()}",
                ),
            )
        listOf("4013" to "축산물판매업", "5211" to "식품소분업").forEachIndexed { index, (code, name) ->
            jdbcTemplate.update(
                """
                INSERT INTO industry_inclusion_relations (
                    source_industry_id, source_payload_id, sequence_no,
                    included_industry_code, included_industry_name
                ) VALUES (?, ?, ?, ?, ?)
                """.trimIndent(),
                sourceIndustryId,
                industryPayloadId,
                index + 1,
                code,
                name,
            )
        }

        val bidNoticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                    VALUES ('RECONCILE-1', '00', '보강 테스트 공고', 'CONSTRUCTION', 'NORMAL')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                ),
            )
        val requestKey = "reconciliation-license-${UUID.randomUUID()}"
        val processingJobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        payload_type, request_key, status, processing_attempt_count,
                        item_count, succeeded_item_count, failed_item_count, excluded_item_count
                    ) VALUES ('LICENSE_LIMIT', ?, 'PROCESSED', 1, 1, 1, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    requestKey,
                ),
            )
        val sourcePayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_source_payloads (
                        processing_job_id, source, operation, request_key, request_params, payload_json,
                        fetched_at, item_count, raw_bid_ntce_no, raw_bid_ntce_ord, request_scope
                    ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, 1, 'RECONCILE-1', '00', 'BID_NOTICE')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    processingJobId,
                    requestKey,
                ),
            )
        val groupId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_groups (
                        bid_notice_id, source_payload_id, group_no, raw_bid_ntce_no, raw_bid_ntce_ord
                    ) VALUES (?, ?, 1, 'RECONCILE-1', '00')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNoticeId,
                    sourcePayloadId,
                ),
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_requirements (
                    group_id, source_payload_id, sequence_no, required_industry_id,
                    parsed_license_name, parsed_license_code, mapping_status
                ) VALUES (?, ?, 1, ?, '식품판매업', '5246', 'MATCHED_BY_CODE')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                groupId,
                sourcePayloadId,
                sourceIndustryId,
            ),
        )
    }

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

    private fun countActiveSnapshots(requirementId: Long): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_license_limit_inclusion_snapshots WHERE requirement_id = ? AND deleted_at IS NULL",
            Int::class.java,
            requirementId,
        ) ?: 0

    private fun activeSnapshotStatuses(requirementId: Long): List<Pair<String, String>> =
        jdbcTemplate.query(
            """
            SELECT industry_code, reference_status
            FROM bid_notice_license_limit_inclusion_snapshots
            WHERE requirement_id = ? AND deleted_at IS NULL
            ORDER BY industry_code
            """.trimIndent(),
            { row, _ -> row.getString("industry_code") to row.getString("reference_status") },
            requirementId,
        )

    private fun activeIndexCodes(): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT i.code
            FROM bid_notice_industries bni
            JOIN industries i ON i.id = bni.industry_id
            WHERE bni.source_type = 'LICENSE_LIMIT' AND bni.deleted_at IS NULL
            ORDER BY i.code
            """.trimIndent(),
            String::class.java,
        )
}
