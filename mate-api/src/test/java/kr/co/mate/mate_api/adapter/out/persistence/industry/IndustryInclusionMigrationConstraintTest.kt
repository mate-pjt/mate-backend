package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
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
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
// TRUNCATE CASCADE가 업종 seed까지 지우므로 다음 클래스가 이 DB를 재사용하지 않게 한다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class IndustryInclusionMigrationConstraintTest {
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
    @DisplayName("V57은 양수가 아닌 순번과 같은 기준 업종의 active 허용 코드 중복을 거부한다")
    fun v57_relationConstraints_rejectInvalidSequenceAndActiveDuplicate() {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val sourcePayloadId = insertIndustrySourcePayload()

        assertThatThrownBy { insertRelation(sourceIndustryId, sourcePayloadId, 0, "4013", "축산물판매업") }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        val firstId = insertRelation(sourceIndustryId, sourcePayloadId, 1, "4013", "축산물판매업")
        assertThatThrownBy { insertRelation(sourceIndustryId, sourcePayloadId, 2, "4013", "축산물판매업") }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        jdbcTemplate.update("UPDATE industry_inclusion_relations SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", firstId)
        val replacementId = insertRelation(sourceIndustryId, sourcePayloadId, 2, "4013", "축산물판매업")

        assertThat(replacementId).isNotEqualTo(firstId)
    }

    @Test
    @DisplayName("V58은 ACTIVE와 LEGACY_COMPATIBLE의 industry_id mapping 불변식을 강제한다")
    fun v58_referenceMappingConstraint_rejectsInconsistentIndustryId() {
        val fixture = fixture()

        assertThatThrownBy {
            insertSnapshot(fixture, industrySourcePayloadId = fixture.industryPayloadId, industryId = null, status = "ACTIVE")
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThatThrownBy {
            insertSnapshot(
                fixture,
                industrySourcePayloadId = fixture.industryPayloadId,
                industryId = fixture.includedIndustryId,
                status = "LEGACY_COMPATIBLE",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V58은 relation이 가리키지 않는 다른 업종 원문 id를 snapshot provenance로 저장하지 못하게 한다")
    fun v58_relationSourceForeignKey_rejectsMismatchedPayloadProvenance() {
        val fixture = fixture()
        val otherPayloadId = insertIndustrySourcePayload()

        assertThatThrownBy {
            insertSnapshot(
                fixture,
                industrySourcePayloadId = otherPayloadId,
                industryId = fixture.includedIndustryId,
                status = "ACTIVE",
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V58 snapshot은 과거 relation provenance 변경을 거부하고 새 relation version 이후에도 원래 조합을 보존한다")
    fun v58_relationSourceForeignKey_preservesHistoricalSnapshotAcrossRelationVersions() {
        val fixture = fixture()
        insertSnapshot(
            fixture,
            industrySourcePayloadId = fixture.industryPayloadId,
            industryId = fixture.includedIndustryId,
            status = "ACTIVE",
        )
        val nextPayloadId = insertIndustrySourcePayload()

        assertThatThrownBy {
            jdbcTemplate.update(
                "UPDATE industry_inclusion_relations SET source_payload_id = ? WHERE id = ?",
                nextPayloadId,
                fixture.relationId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        jdbcTemplate.update(
            "UPDATE industry_inclusion_relations SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
            fixture.relationId,
        )
        val nextRelationId =
            insertRelation(
                fixture.sourceIndustryId,
                nextPayloadId,
                1,
                "5211",
                "식품소분업",
            )

        val snapshot =
            jdbcTemplate.queryForMap(
                """
                SELECT industry_inclusion_relation_id, industry_source_payload_id
                FROM bid_notice_license_limit_inclusion_snapshots
                WHERE requirement_id = ?
                """.trimIndent(),
                fixture.requirementId,
            )
        assertThat(nextRelationId).isNotEqualTo(fixture.relationId)
        assertThat((snapshot.getValue("industry_inclusion_relation_id") as Number).toLong()).isEqualTo(fixture.relationId)
        assertThat((snapshot.getValue("industry_source_payload_id") as Number).toLong()).isEqualTo(fixture.industryPayloadId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT source_payload_id FROM industry_inclusion_relations WHERE id = ?",
                Long::class.java,
                fixture.relationId,
            ),
        ).isEqualTo(fixture.industryPayloadId)
    }

    private fun fixture(): SnapshotFixture {
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val includedIndustryId = insertIndustry("5211", "식품소분업")
        val industryPayloadId = insertIndustrySourcePayload()
        val relationId = insertRelation(sourceIndustryId, industryPayloadId, 1, "5211", "식품소분업")
        val requirementId = insertRequirement(sourceIndustryId)
        return SnapshotFixture(requirementId, relationId, sourceIndustryId, industryPayloadId, includedIndustryId)
    }

    private fun insertSnapshot(
        fixture: SnapshotFixture,
        industrySourcePayloadId: Long,
        industryId: Long?,
        status: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_inclusion_snapshots (
                requirement_id, industry_inclusion_relation_id, industry_source_payload_id,
                industry_id, industry_code, industry_name, reference_status
            ) VALUES (?, ?, ?, ?, '5211', '식품소분업', ?)
            """.trimIndent(),
            fixture.requirementId,
            fixture.relationId,
            industrySourcePayloadId,
            industryId,
            status,
        )
    }

    private fun insertRelation(
        sourceIndustryId: Long,
        sourcePayloadId: Long,
        sequenceNo: Int,
        includedCode: String,
        includedName: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO industry_inclusion_relations (
                    source_industry_id, source_payload_id, sequence_no,
                    included_industry_code, included_industry_name
                ) VALUES (?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                sourceIndustryId,
                sourcePayloadId,
                sequenceNo,
                includedCode,
                includedName,
            ),
        )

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

    private fun insertIndustrySourcePayload(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                    WITH j AS (
                    INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,processing_attempt_count,processed_at)
                    VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,'PROCESSED',1,CURRENT_TIMESTAMP) RETURNING id
                ), r AS (
                    INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,current_processing_job_id)
                    SELECT 'NARA','getIndstrytyBaseLawrgltInfoList',?,'{}'::jsonb,'{}'::jsonb,CURRENT_TIMESTAMP,j.id FROM j RETURNING id,current_processing_job_id
                ), l AS (
                    INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,created_at,
                        saved_master_item_count,deferred_relation_item_count,inserted_master_count,updated_master_count,skipped_deleted_master_count,skipped_stale_master_count)
                    SELECT current_processing_job_id,id,'INITIAL','industry-master-v2',CURRENT_TIMESTAMP,0,0,0,0,0,0 FROM r RETURNING source_payload_id
                ) SELECT source_payload_id FROM l
                """.trimIndent(),
                Long::class.java,
                "migration-industry-${UUID.randomUUID()}",
            ),
        )

    private fun insertRequirement(sourceIndustryId: Long): Long {
        val bidNoticeId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                    VALUES (?, '00', 'migration constraint 공고', 'CONSTRUCTION', 'NORMAL')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "MIG-${UUID.randomUUID().toString().take(12)}",
                ),
            )
        val requestKey = "migration-license-${UUID.randomUUID()}"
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
        val payloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_source_payloads (
                        processing_job_id, source, operation, request_key, request_params, payload_json,
                        fetched_at, item_count, raw_bid_ntce_no, raw_bid_ntce_ord, request_scope
                    ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb,
                              CURRENT_TIMESTAMP, 1, 'MIGRATION', '00', 'BID_NOTICE')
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
                    ) VALUES (?, ?, 1, 'MIGRATION', '00')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNoticeId,
                    payloadId,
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
                payloadId,
                sourceIndustryId,
            ),
        )
    }

    private data class SnapshotFixture(
        val requirementId: Long,
        val relationId: Long,
        val sourceIndustryId: Long,
        val industryPayloadId: Long,
        val includedIndustryId: Long,
    )
}
