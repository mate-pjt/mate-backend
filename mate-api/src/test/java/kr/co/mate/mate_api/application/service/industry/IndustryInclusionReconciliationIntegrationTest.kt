package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class IndustryInclusionReconciliationIntegrationTest {
    @Autowired
    private lateinit var useCase: IndustryInclusionReconciliationUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industries RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industry_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("requirement page가 공고 중간에서 잘려도 현재 원문 전체를 재계산하고 다음 page는 no-op으로 수렴한다")
    fun reconcile_requirementPageExpandsWholeSourceAndConverges() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()

        val first = useCase.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 1))
        val itemUpdatedAtAfterFirst = currentIndustryUpdatedAt(fixture.bidNoticeId)
        val second = useCase.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = first.nextRequirementId, limit = 1))

        assertThat(first.processedRequirementCount).isEqualTo(1)
        assertThat(first.updatedSnapshotCount).isEqualTo(4)
        assertThat(first.nextRequirementId).isEqualTo(fixture.requirementIds.first())
        assertThat(first.hasMore).isTrue()
        assertThat(second.processedRequirementCount).isEqualTo(1)
        assertThat(second.updatedSnapshotCount).isZero()
        assertThat(second.nextRequirementId).isEqualTo(fixture.requirementIds.last())
        assertThat(second.hasMore).isFalse()
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isEqualTo(2)
        assertThat(activeSnapshotStatuses(fixture.requirementIds.first()))
            .containsExactly("4013" to "LEGACY_COMPATIBLE", "5211" to "ACTIVE")
        assertThat(activeIndexCodes()).containsExactly("5211", "5246")
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "4013", "5211")
        assertThat(currentIndustryUpdatedAt(fixture.bidNoticeId)).isEqualTo(itemUpdatedAtAfterFirst)
        assertThat(finalFingerprint(fixture.bidNoticeId)).hasSize(64)
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("fingerprint가 같아도 current whole set이 누락됐으면 복구하고, 관계 제거·추가를 안정 순서로 교체한다")
    fun reconcile_sameFingerprintWithCorruptRowsAndMappingChanges_repairsWholeSet() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        val fingerprint = finalFingerprint(fixture.bidNoticeId)

        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_current_industries WHERE bid_notice_id = ? AND industry_code = '5211'",
            fixture.bidNoticeId,
        )
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "4013", "5211")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isEqualTo(fingerprint)

        val addedIndustryId = insertIndustry("7777", "추가 업종")
        jdbcTemplate.update(
            "UPDATE industry_inclusion_relations SET deleted_at = CURRENT_TIMESTAMP WHERE included_industry_code = '4013'",
        )
        insertInclusionRelation(fixture.sourceIndustryId, "7777", "추가 업종", sequenceNo = 3)
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246", "5211", "7777")
        assertThat(activeIndexCodes()).containsExactly("5211", "5246", "7777")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNotEqualTo(fingerprint)
        assertThat(addedIndustryId).isPositive()
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("outer transaction이 실패하면 snapshot, current whole set, fingerprint와 legacy index가 함께 원복된다")
    fun reconcile_outerRollback_preservesEveryDerivedValue() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        val beforeCodes = currentIndustryCodes(fixture.bidNoticeId)
        val beforeFingerprint = finalFingerprint(fixture.bidNoticeId)
        val beforeIndex = activeIndexCodes()
        insertIndustry("7777", "rollback 업종")
        insertInclusionRelation(fixture.sourceIndustryId, "7777", "rollback 업종", sequenceNo = 3)

        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
                error("의도적 outer rollback")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).isEqualTo(beforeCodes)
        assertThat(finalFingerprint(fixture.bidNoticeId)).isEqualTo(beforeFingerprint)
        assertThat(activeIndexCodes()).isEqualTo(beforeIndex)
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("NO publication과 publication 없는 raw hierarchy는 재계산 후보가 아니다")
    fun reconcile_noPublicationAndRawOnly_areExcluded() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_publications
            SET outcome = 'NO_ROWS', source_payload_id = NULL, final_industry_fingerprint = NULL
            WHERE bid_notice_id = ?
            """.trimIndent(),
            fixture.bidNoticeId,
        )
        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_current_industries WHERE bid_notice_id = ?",
            fixture.bidNoticeId,
        )
        jdbcTemplate.update("UPDATE bid_notices SET is_industry_restricted = FALSE WHERE id = ?", fixture.bidNoticeId)

        val noRows = useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(noRows.processedRequirementCount).isZero()

        jdbcTemplate.update(
            "DELETE FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
            fixture.bidNoticeId,
        )
        val rawOnly = useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        assertThat(rawOnly.processedRequirementCount).isZero()
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
    }

    @Test
    @DisplayName("현재 source 전체에서 게시 가능한 업종을 만들 수 없으면 기존 current와 게시 identity를 보존한다")
    fun reconcile_emptyAssembledWholeSet_rollsBackAndPreservesPublication() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        jdbcTemplate.update(
            """
            UPDATE bid_notice_license_limit_requirements
            SET required_industry_id = NULL,
                raw_license_name = NULL,
                parsed_license_name = NULL,
                parsed_license_code = NULL,
                mapping_status = 'UNMAPPED'
            WHERE source_payload_id = ?
            """.trimIndent(),
            fixture.sourcePayloadId,
        )

        assertThatThrownBy {
            useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
        assertThat(activeIndexCodes()).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
        assertPublicationIdentityUnchanged(fixture)
    }

    @Test
    @DisplayName("current source 아래 요구조건의 source root가 어긋나면 첫 write 전에 거부한다")
    fun reconcile_corruptRequirementSourceRoot_rejectsWithoutMutation() {
        val fixture = insertPublishedLicenseRequirementWithInclusionRelations()
        val processingJobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        collection_run_id, collection_operation, payload_type, request_key, status,
                        processing_attempt_count, item_count, succeeded_item_count, failed_item_count, excluded_item_count
                    ) VALUES (?, 'LICENSE_LIMIT', 'LICENSE_LIMIT', ?, 'PROCESSED', 1, 1, 1, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    fixture.collectionRunId,
                    "corrupt-job-${UUID.randomUUID()}",
                ),
            )
        val corruptSourcePayloadId =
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
                    "corrupt-reconciliation-${UUID.randomUUID()}",
                ),
            )
        jdbcTemplate.update(
            "UPDATE bid_notice_license_limit_requirements SET source_payload_id = ? WHERE id = ?",
            corruptSourcePayloadId,
            fixture.requirementIds.last(),
        )

        assertThatThrownBy {
            useCase.reconcile(IndustryInclusionReconciliationCommand(null, 10))
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThat(currentIndustryCodes(fixture.bidNoticeId)).containsExactly("5246")
        assertThat(finalFingerprint(fixture.bidNoticeId)).isNull()
        assertThat(activeIndexCodes()).containsExactly("5246")
        assertThat(countActiveSnapshots(fixture.requirementIds.first())).isZero()
        assertPublicationIdentityUnchanged(fixture)
    }

    private fun insertPublishedLicenseRequirementWithInclusionRelations(): Fixture {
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
            insertInclusionRelation(sourceIndustryId, code, name, index + 1, industryPayloadId)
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
        val collectionRunId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_collection_runs (
                        collection_run_key, collection_mode, window_start, window_end, status
                    ) VALUES (?, 'BACKFILL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'COMPLETED')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "reconciliation-run-${UUID.randomUUID()}",
                ),
            )
        val processingJobId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO nara_source_payload_processing_jobs (
                        collection_run_id, collection_operation, payload_type, request_key, status, processing_attempt_count,
                        item_count, succeeded_item_count, failed_item_count, excluded_item_count
                    ) VALUES (?, 'LICENSE_LIMIT', 'LICENSE_LIMIT', ?, 'PROCESSED', 1, 2, 2, 0, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    collectionRunId,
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
        val requirementIds =
            (1..2).map { sequenceNo ->
                requireNotNull(
                    jdbcTemplate.queryForObject(
                        """
                        INSERT INTO bid_notice_license_limit_requirements (
                            group_id, source_payload_id, sequence_no, required_industry_id,
                            parsed_license_name, parsed_license_code, mapping_status
                        ) VALUES (?, ?, ?, ?, '식품판매업', '5246', 'MATCHED_BY_CODE')
                        RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        groupId,
                        sourcePayloadId,
                        sequenceNo,
                        sourceIndustryId,
                    ),
                )
            }
        jdbcTemplate.update(
            "UPDATE bid_notices SET is_industry_restricted = TRUE WHERE id = ?",
            bidNoticeId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_publications (
                bid_notice_id, outcome, collection_run_id, source_payload_id,
                final_industry_fingerprint, published_at
            ) VALUES (?, 'HAS_ROWS', ?, ?, NULL, CURRENT_TIMESTAMP)
            """.trimIndent(),
            bidNoticeId,
            collectionRunId,
            sourcePayloadId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_current_industries (
                bid_notice_id, industry_key, industry_id, industry_code, industry_name,
                mapped_to_master, reference_status, from_notice_api, from_industry_master, display_order
            ) VALUES (?, 'code:5246', ?, '5246', '식품판매업', TRUE, 'ACTIVE', TRUE, FALSE, 1)
            """.trimIndent(),
            bidNoticeId,
            sourceIndustryId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_industries (
                bid_notice_id, industry_id, is_main, source_type
            ) VALUES (?, ?, FALSE, 'LICENSE_LIMIT')
            """.trimIndent(),
            bidNoticeId,
            sourceIndustryId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses (
                bid_notice_id, enrichment_type, status, collection_run_id, source_payload_id, processed_at
            ) VALUES (?, 'LICENSE_LIMIT', 'HAS_ROWS', ?, ?, CURRENT_TIMESTAMP)
            """.trimIndent(),
            bidNoticeId,
            collectionRunId,
            sourcePayloadId,
        )
        val publishedAt =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT published_at FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                    OffsetDateTime::class.java,
                    bidNoticeId,
                ),
            )
        val processedAt =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    SELECT processed_at FROM bid_notice_enrichment_statuses
                    WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                    """.trimIndent(),
                    OffsetDateTime::class.java,
                    bidNoticeId,
                ),
            )
        return Fixture(
            bidNoticeId,
            collectionRunId,
            sourcePayloadId,
            sourceIndustryId,
            requirementIds,
            publishedAt,
            processedAt,
        )
    }

    private fun insertInclusionRelation(
        sourceIndustryId: Long,
        code: String,
        name: String,
        sequenceNo: Int,
        sourcePayloadId: Long? = null,
    ) {
        val effectivePayloadId =
            sourcePayloadId ?: requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    SELECT source_payload_id
                    FROM industry_inclusion_relations
                    WHERE source_industry_id = ?
                    ORDER BY id DESC
                    LIMIT 1
                    """.trimIndent(),
                    Long::class.java,
                    sourceIndustryId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO industry_inclusion_relations (
                source_industry_id, source_payload_id, sequence_no,
                included_industry_code, included_industry_name
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            sourceIndustryId,
            effectivePayloadId,
            sequenceNo,
            code,
            name,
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

    private fun currentIndustryCodes(bidNoticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT industry_code
            FROM bid_notice_license_limit_current_industries
            WHERE bid_notice_id = ?
            ORDER BY display_order
            """.trimIndent(),
            String::class.java,
            bidNoticeId,
        )

    private fun currentIndustryUpdatedAt(bidNoticeId: Long): List<OffsetDateTime> =
        jdbcTemplate.queryForList(
            """
            SELECT updated_at
            FROM bid_notice_license_limit_current_industries
            WHERE bid_notice_id = ?
            ORDER BY display_order
            """.trimIndent(),
            OffsetDateTime::class.java,
            bidNoticeId,
        )

    private fun finalFingerprint(bidNoticeId: Long): String? =
        jdbcTemplate.queryForObject(
            "SELECT final_industry_fingerprint FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
            String::class.java,
            bidNoticeId,
        )

    private fun assertPublicationIdentityUnchanged(fixture: Fixture) {
        val publication =
            jdbcTemplate.queryForMap(
                """
                SELECT outcome, collection_run_id, source_payload_id
                FROM bid_notice_license_limit_publications
                WHERE bid_notice_id = ?
                """.trimIndent(),
                fixture.bidNoticeId,
            )
        assertThat(publication["outcome"]).isEqualTo("HAS_ROWS")
        assertThat(publication["collection_run_id"]).isEqualTo(fixture.collectionRunId)
        assertThat(publication["source_payload_id"]).isEqualTo(fixture.sourcePayloadId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT published_at FROM bid_notice_license_limit_publications WHERE bid_notice_id = ?",
                OffsetDateTime::class.java,
                fixture.bidNoticeId,
            ),
        ).isEqualTo(fixture.publishedAt)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT is_industry_restricted FROM bid_notices WHERE id = ?",
                Boolean::class.java,
                fixture.bidNoticeId,
            ),
        ).isTrue()
        val attempt =
            jdbcTemplate.queryForMap(
                """
                SELECT status, collection_run_id, source_payload_id, error_message
                FROM bid_notice_enrichment_statuses
                WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                """.trimIndent(),
                fixture.bidNoticeId,
            )
        assertThat(attempt["status"]).isEqualTo("HAS_ROWS")
        assertThat(attempt["collection_run_id"]).isEqualTo(fixture.collectionRunId)
        assertThat(attempt["source_payload_id"]).isEqualTo(fixture.sourcePayloadId)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT processed_at FROM bid_notice_enrichment_statuses
                WHERE bid_notice_id = ? AND enrichment_type = 'LICENSE_LIMIT'
                """.trimIndent(),
                OffsetDateTime::class.java,
                fixture.bidNoticeId,
            ),
        ).isEqualTo(fixture.attemptProcessedAt)
        assertThat(attempt["error_message"]).isNull()
    }

    private data class Fixture(
        val bidNoticeId: Long,
        val collectionRunId: Long,
        val sourcePayloadId: Long,
        val sourceIndustryId: Long,
        val requirementIds: List<Long>,
        val publishedAt: OffsetDateTime,
        val attemptProcessedAt: OffsetDateTime,
    )
}
