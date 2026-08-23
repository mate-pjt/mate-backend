package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.OffsetDateTime
import java.util.UUID

/** V76이 성공 근거가 있는 현재 제한 결과만 게시하고 실패·불완전 상태를 성공으로 추론하지 않는지 검증한다. */
@Testcontainers
class BidNoticeRestrictionCurrentPublicationMigrationTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        SharedPostgresTestServers.migration.resetMigrationDatabase(75)
    }

    @Test
    fun `V76은 이력 없이 공고별 현재 게시 상태와 현재 항목 네 테이블만 만든다`() {
        migrateToV76()

        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (
                    'bid_notice_participation_region_publications',
                    'bid_notice_participation_region_current_items',
                    'bid_notice_license_limit_publications',
                    'bid_notice_license_limit_current_industries'
                  )
                ORDER BY table_name
                """.trimIndent(),
                String::class.java,
            ),
        ).containsExactly(
            "bid_notice_license_limit_current_industries",
            "bid_notice_license_limit_publications",
            "bid_notice_participation_region_current_items",
            "bid_notice_participation_region_publications",
        )

        val noticeId = insertNotice("SCHEMA", localRestricted = false, industryRestricted = false)
        val runId = insertRun("SCHEMA")
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_participation_region_publications(
                    bid_notice_id, outcome, collection_run_id, published_at
                ) VALUES (?, 'FETCH_FAILED', ?, CURRENT_TIMESTAMP)
                """.trimIndent(),
                noticeId,
                runId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_license_limit_publications(
                    bid_notice_id, outcome, collection_run_id, source_payload_id, published_at
                ) VALUES (?, 'HAS_ROWS', ?, NULL, CURRENT_TIMESTAMP)
                """.trimIndent(),
                noticeId,
                runId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `V76 지역 backfill은 성공 run의 행과 확정 빈 결과만 게시한다`() {
        val hasNoticeId = insertNotice("REGION-HAS", localRestricted = false, industryRestricted = false)
        val noNoticeId = insertNotice("REGION-NO", localRestricted = true, industryRestricted = false)
        val failedNoticeId = insertNotice("REGION-FAILED", localRestricted = true, industryRestricted = false)
        val incompleteNoticeId = insertNotice("REGION-INCOMPLETE", localRestricted = true, industryRestricted = false)
        val mismatchedNoticeId = insertNotice("REGION-MISMATCH", localRestricted = true, industryRestricted = false)
        val runId = insertRun("REGION")
        val otherRunId = insertRun("REGION-OTHER")
        insertStatus(hasNoticeId, "PARTICIPATION_REGION", "HAS_ROWS", runId)
        insertStatus(noNoticeId, "PARTICIPATION_REGION", "NO_ROWS", runId)
        insertStatus(failedNoticeId, "PARTICIPATION_REGION", "FETCH_FAILED", runId)
        insertStatus(incompleteNoticeId, "PARTICIPATION_REGION", "HAS_ROWS", runId)
        insertStatus(mismatchedNoticeId, "PARTICIPATION_REGION", "HAS_ROWS", runId)
        val payloadId = insertRegionPayload(runId, "REGION-HAS", "PROCESSED")
        insertRegionItem(hasNoticeId, payloadId, "충청남도", 1)
        val mismatchedPayloadId = insertRegionPayload(runId, "REGION-MISMATCH", "PROCESSED", pageNo = 2)
        jdbcTemplate.update(
            "UPDATE bid_notice_participation_region_source_payloads SET collection_run_id = ? WHERE id = ?",
            otherRunId,
            mismatchedPayloadId,
        )
        insertRegionItem(mismatchedNoticeId, mismatchedPayloadId, "대전광역시", 1)

        migrateToV76()

        assertThat(publicationOutcomes("bid_notice_participation_region_publications"))
            .containsExactlyInAnyOrderEntriesOf(mapOf(hasNoticeId to "HAS_ROWS", noNoticeId to "NO_ROWS"))
        val currentRegion =
            jdbcTemplate
                .queryForList(
                    """
                    SELECT bid_notice_id, raw_region_name, display_order
                    FROM bid_notice_participation_region_current_items
                    """.trimIndent(),
                ).single()
        assertThat(currentRegion["bid_notice_id"]).isEqualTo(hasNoticeId)
        assertThat(currentRegion["raw_region_name"]).isEqualTo("충청남도")
        assertThat(currentRegion["display_order"]).isEqualTo(1)
        assertThat(restrictionBoolean(hasNoticeId, "is_local_restricted")).isTrue()
        assertThat(restrictionBoolean(noNoticeId, "is_local_restricted")).isFalse()
        assertThat(restrictionBoolean(failedNoticeId, "is_local_restricted")).isFalse()
        assertThat(restrictionBoolean(incompleteNoticeId, "is_local_restricted")).isFalse()
        assertThat(restrictionBoolean(mismatchedNoticeId, "is_local_restricted")).isFalse()
        assertThat(enrichmentStatus(incompleteNoticeId, "PARTICIPATION_REGION")).isEqualTo("UNKNOWN")
        assertThat(enrichmentStatus(mismatchedNoticeId, "PARTICIPATION_REGION")).isEqualTo("UNKNOWN")
    }

    @Test
    fun `V76 지역 backfill은 newer run이 일부 identity를 덮은 축소 집합을 게시하지 않는다`() {
        val noticeId = insertNotice("REGION-OVERLAP", localRestricted = true, industryRestricted = false)
        val oldRunId = insertRun("REGION-OVERLAP-OLD")
        val newRunId = insertRun("REGION-OVERLAP-NEW")
        insertStatus(noticeId, "PARTICIPATION_REGION", "HAS_ROWS", oldRunId)
        val oldPayloadId = insertRegionPayload(oldRunId, "REGION-OVERLAP", "PROCESSED")
        insertRegionItem(noticeId, oldPayloadId, "서울특별시", 1)
        insertRegionItem(noticeId, oldPayloadId, "부산광역시", 2)
        val newPayloadId = insertRegionPayload(newRunId, "REGION-OVERLAP", "PROCESSED")
        jdbcTemplate.update(
            """
            UPDATE bid_notice_participation_regions
            SET source_payload_id = ?
            WHERE bid_notice_id = ?
              AND raw_region_name = '서울특별시'
              AND deleted_at IS NULL
            """.trimIndent(),
            newPayloadId,
            noticeId,
        )

        migrateToV76()

        assertThat(publicationOutcomes("bid_notice_participation_region_publications")).doesNotContainKey(noticeId)
        assertThat(restrictionBoolean(noticeId, "is_local_restricted")).isFalse()
        assertThat(enrichmentStatus(noticeId, "PARTICIPATION_REGION")).isEqualTo("UNKNOWN")
    }

    @Test
    fun `V76 면허 backfill은 terminal hierarchy 하나와 그 최종 업종만 게시한다`() {
        val hasNoticeId = insertNotice("LICENSE-HAS", localRestricted = false, industryRestricted = false)
        val noNoticeId = insertNotice("LICENSE-NO", localRestricted = false, industryRestricted = true)
        val failedNoticeId = insertNotice("LICENSE-FAILED", localRestricted = false, industryRestricted = true)
        val incompleteNoticeId = insertNotice("LICENSE-INCOMPLETE", localRestricted = false, industryRestricted = true)
        val runId = insertRun("LICENSE")
        insertStatus(hasNoticeId, "LICENSE_LIMIT", "HAS_ROWS", runId)
        insertStatus(noNoticeId, "LICENSE_LIMIT", "NO_ROWS", runId)
        insertStatus(failedNoticeId, "LICENSE_LIMIT", "FETCH_FAILED", runId)
        insertStatus(incompleteNoticeId, "LICENSE_LIMIT", "HAS_ROWS", runId)

        val oldPayloadId = insertLicensePayload(runId, "LICENSE-HAS", "PROCESSED", pageNo = 1, fetchedMinute = 1)
        insertLicenseHierarchy(hasNoticeId, oldPayloadId, "OLD-001", "이전 업종")
        val currentPayloadId = insertLicensePayload(runId, "LICENSE-HAS", "PARTIALLY_PROCESSED", pageNo = 2, fetchedMinute = 2)
        val currentRequirementId = insertLicenseHierarchy(hasNoticeId, currentPayloadId, "5246", "식품판매업")
        insertLicenseMergeParityFixture(currentRequirementId)
        val failedPayloadId = insertLicensePayload(runId, "LICENSE-INCOMPLETE", "FAILED", pageNo = 3, fetchedMinute = 3)
        insertLicenseHierarchy(incompleteNoticeId, failedPayloadId, "FAILED-003", "실패 업종")

        migrateToV76()

        assertThat(publicationOutcomes("bid_notice_license_limit_publications"))
            .containsExactlyInAnyOrderEntriesOf(mapOf(hasNoticeId to "HAS_ROWS", noNoticeId to "NO_ROWS"))
        val publication =
            jdbcTemplate.queryForMap(
                """
                SELECT source_payload_id, final_industry_fingerprint
                FROM bid_notice_license_limit_publications
                WHERE bid_notice_id = ?
                """.trimIndent(),
                hasNoticeId,
            )
        assertThat(publication["source_payload_id"]).isEqualTo(currentPayloadId)
        assertThat(publication["final_industry_fingerprint"]).isNull()
        val currentIndustries =
            jdbcTemplate
                .queryForList(
                    """
                    SELECT industry_id, industry_code, industry_name, mapped_to_master, reference_status,
                           from_notice_api, from_industry_master, display_order
                    FROM bid_notice_license_limit_current_industries
                    WHERE bid_notice_id = ?
                    ORDER BY display_order
                    """.trimIndent(),
                    hasNoticeId,
                )
        assertThat(currentIndustries.map { it["industry_code"] }).containsExactly("5246", "1399", "5211", "6333", "6444")
        assertThat(currentIndustries.map { it["display_order"] }).containsExactly(1, 2, 3, 4, 5)
        val activeDuplicate = currentIndustries.single { it["industry_code"] == "1399" }
        assertThat(activeDuplicate["industry_name"]).isEqualTo("식품제조·가공업 마스터")
        assertThat(activeDuplicate["mapped_to_master"]).isEqualTo(true)
        assertThat(activeDuplicate["reference_status"]).isEqualTo("ACTIVE")
        assertThat(activeDuplicate["from_notice_api"]).isEqualTo(true)
        assertThat(activeDuplicate["from_industry_master"]).isEqualTo(true)
        val legacy = currentIndustries.single { it["industry_code"] == "5211" }
        assertThat(legacy["industry_name"]).isEqualTo("식품소분업")
        assertThat(legacy["mapped_to_master"]).isEqualTo(false)
        assertThat(legacy["reference_status"]).isEqualTo("LEGACY_COMPATIBLE")
        assertThat(legacy["from_notice_api"]).isEqualTo(false)
        assertThat(legacy["from_industry_master"]).isEqualTo(true)
        val inactiveMaster = currentIndustries.single { it["industry_code"] == "6333" }
        assertThat(inactiveMaster["industry_id"]).isNull()
        assertThat(inactiveMaster["industry_name"]).isEqualTo("비활성 마스터 관계명")
        assertThat(inactiveMaster["mapped_to_master"]).isEqualTo(false)
        assertThat(inactiveMaster["reference_status"]).isEqualTo("LEGACY_COMPATIBLE")
        val deletedMaster = currentIndustries.single { it["industry_code"] == "6444" }
        assertThat(deletedMaster["industry_id"]).isNull()
        assertThat(deletedMaster["industry_name"]).isEqualTo("삭제 마스터 관계명")
        assertThat(deletedMaster["mapped_to_master"]).isEqualTo(false)
        assertThat(deletedMaster["reference_status"]).isEqualTo("LEGACY_COMPATIBLE")
        assertThat(currentIndustries.map { it["industry_code"] }).doesNotContain("7777")
        assertThat(restrictionBoolean(hasNoticeId, "is_industry_restricted")).isTrue()
        assertThat(restrictionBoolean(noNoticeId, "is_industry_restricted")).isFalse()
        assertThat(restrictionBoolean(failedNoticeId, "is_industry_restricted")).isFalse()
        assertThat(restrictionBoolean(incompleteNoticeId, "is_industry_restricted")).isFalse()
        assertThat(enrichmentStatus(incompleteNoticeId, "LICENSE_LIMIT")).isEqualTo("UNKNOWN")
    }

    @Test
    fun `V76 면허 backfill은 정상 requirement와 cross-root requirement가 섞인 group을 게시하지 않는다`() {
        val noticeId = insertNotice("LICENSE-MIXED-ROOT", localRestricted = false, industryRestricted = true)
        val runId = insertRun("LICENSE-MIXED-ROOT")
        insertStatus(noticeId, "LICENSE_LIMIT", "HAS_ROWS", runId)
        val groupPayloadId = insertLicensePayload(runId, "LICENSE-MIXED-ROOT", "PROCESSED", pageNo = 1, fetchedMinute = 1)
        val validRequirementId = insertLicenseHierarchy(noticeId, groupPayloadId, "1111", "정상 업종")
        val crossRootPayloadId = insertLicensePayload(runId, "LICENSE-MIXED-ROOT", "PROCESSED", pageNo = 2, fetchedMinute = 2)
        val groupId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT group_id FROM bid_notice_license_limit_requirements WHERE id = ?",
                    Long::class.java,
                    validRequirementId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_requirements(
                group_id, source_payload_id, sequence_no, parsed_license_name,
                parsed_license_code, mapping_status
            ) VALUES (?, ?, 2, '교차 원천 업종', '2222', 'UNMAPPED')
            """.trimIndent(),
            groupId,
            crossRootPayloadId,
        )

        migrateToV76()

        assertThat(publicationOutcomes("bid_notice_license_limit_publications")).doesNotContainKey(noticeId)
        assertThat(restrictionBoolean(noticeId, "is_industry_restricted")).isFalse()
        assertThat(enrichmentStatus(noticeId, "LICENSE_LIMIT")).isEqualTo("UNKNOWN")
    }

    private fun migrateToV76() {
        Flyway
            .configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("76"))
            .load()
            .migrate()
    }

    private fun insertNotice(
        key: String,
        localRestricted: Boolean,
        industryRestricted: Boolean,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices(
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status,
                    is_local_restricted, is_industry_restricted
                ) VALUES (?, '00', 'V76 migration test', 'SERVICE', 'NORMAL', ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                key,
                localRestricted,
                industryRestricted,
            ),
        )

    private fun insertRun(key: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs(
                    collection_run_key, collection_mode, window_start, window_end, status, started_at
                ) VALUES (?, 'INCREMENTAL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING', CURRENT_TIMESTAMP)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "V76-$key-${UUID.randomUUID()}",
            ),
        )

    private fun insertStatus(
        noticeId: Long,
        type: String,
        status: String,
        runId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses(
                bid_notice_id, enrichment_type, status, collection_run_id, processed_at
            ) VALUES (?, ?, ?, ?, '2026-08-23T09:00:00+09:00')
            """.trimIndent(),
            noticeId,
            type,
            status,
            runId,
        )
    }

    private fun insertRegionPayload(
        runId: Long,
        noticeKey: String,
        jobStatus: String,
        pageNo: Int = 1,
    ): Long {
        val requestKey = "V76-region-$noticeKey-${UUID.randomUUID()}"
        val jobId = insertJob(runId, "PARTICIPATION_REGION", jobStatus, requestKey, pageNo)
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_participation_region_source_payloads(
                    processing_job_id, source, operation, request_key, request_params, payload_json,
                    fetched_at, item_count, collection_run_id, collection_operation, request_scope,
                    raw_bid_ntce_no, raw_bid_ntce_ord
                ) VALUES (?, 'NARA', 'region', ?, jsonb_build_object('pageNo', ?), '{}'::jsonb,
                          CURRENT_TIMESTAMP, 1, ?, 'PARTICIPATION_REGION', 'WINDOW', ?, '00')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                requestKey,
                pageNo,
                runId,
                noticeKey,
            ),
        )
    }

    private fun insertRegionItem(
        noticeId: Long,
        payloadId: Long,
        rawName: String,
        sequenceNo: Int,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_participation_regions(
                bid_notice_id, region_id, raw_region_name, normalized_region_name,
                mapping_status, limit_sequence_no, source_payload_id
            ) VALUES (?, NULL, ?, ?, 'UNMATCHED', ?, ?)
            """.trimIndent(),
            noticeId,
            rawName,
            rawName,
            sequenceNo,
            payloadId,
        )
    }

    private fun insertLicensePayload(
        runId: Long,
        noticeKey: String,
        jobStatus: String,
        pageNo: Int,
        fetchedMinute: Int,
    ): Long {
        val requestKey = "V76-license-$noticeKey-$pageNo-${UUID.randomUUID()}"
        val jobId = insertJob(runId, "LICENSE_LIMIT", jobStatus, requestKey, pageNo)
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_source_payloads(
                    processing_job_id, source, operation, request_key, request_params, payload_json,
                    fetched_at, item_count, collection_run_id, collection_operation, request_scope,
                    raw_bid_ntce_no, raw_bid_ntce_ord
                ) VALUES (?, 'NARA', 'license', ?, '{}'::jsonb, '{}'::jsonb,
                          ?, 1, ?, 'LICENSE_LIMIT', 'BID_NOTICE', ?, '00')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                requestKey,
                OffsetDateTime.parse("2026-08-23T09:${fetchedMinute.toString().padStart(2, '0')}:00+09:00"),
                runId,
                noticeKey,
            ),
        )
    }

    private fun insertJob(
        runId: Long,
        payloadType: String,
        status: String,
        requestKey: String,
        pageNo: Int,
    ): Long {
        val succeededCount = if (status == "FAILED") 0 else 1
        val failedCount = if (status == "PARTIALLY_PROCESSED") 1 else 0
        val itemCount = succeededCount + failedCount
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(
                    payload_type, request_key, collection_run_id, collection_operation, page_no,
                    status, item_count, succeeded_item_count, failed_item_count, processed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                payloadType,
                requestKey,
                runId,
                payloadType,
                pageNo,
                status,
                itemCount,
                succeededCount,
                failedCount,
            ),
        )
    }

    private fun insertLicenseHierarchy(
        noticeId: Long,
        payloadId: Long,
        code: String,
        name: String,
    ): Long {
        val notice = jdbcTemplate.queryForMap("SELECT bid_ntce_no, bid_ntce_ord FROM bid_notices WHERE id = ?", noticeId)
        val groupId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_license_limit_groups(
                        bid_notice_id, source_payload_id, group_no, raw_bid_ntce_no, raw_bid_ntce_ord
                    ) VALUES (?, ?, 1, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    noticeId,
                    payloadId,
                    notice["bid_ntce_no"],
                    notice["bid_ntce_ord"],
                ),
            )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_license_limit_requirements(
                    group_id, source_payload_id, sequence_no, parsed_license_name,
                    parsed_license_code, mapping_status
                ) VALUES (?, ?, 1, ?, ?, 'UNMAPPED')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                groupId,
                payloadId,
                name,
                code,
            ),
        )
    }

    private fun insertLicenseMergeParityFixture(requirementId: Long) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_license_limit_allowed_industries(
                requirement_id, parsed_industry_code, parsed_industry_name, mapping_status
            ) VALUES (?, '1399', '식품제조·가공업 직접 원천', 'UNMAPPED')
            """.trimIndent(),
            requirementId,
        )
        val sourceIndustryId = insertIndustry("5246", "식품판매업")
        val activeIncludedIndustryId = insertIndustry("1399", "식품제조·가공업 마스터")
        val deletedRelationIndustryId = insertIndustry("7777", "삭제 관계 마스터")
        val inactiveIncludedIndustryId = insertIndustry("6333", "비활성 마스터 현재명")
        val deletedIncludedIndustryId = insertIndustry("6444", "삭제 마스터 현재명")
        jdbcTemplate.update("UPDATE industries SET is_active = FALSE WHERE id = ?", inactiveIncludedIndustryId)
        jdbcTemplate.update("UPDATE industries SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deletedIncludedIndustryId)
        val industryPayloadId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO industry_source_payloads(
                        source, operation, request_key, request_params, payload_json, fetched_at, status
                    ) VALUES ('NARA', 'test', ?, '{}'::jsonb, '{}'::jsonb, CURRENT_TIMESTAMP, 'PROCESSED')
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "V76-industry-${UUID.randomUUID()}",
                ),
            )
        listOf(
            LicenseSnapshotFixture(
                code = "1399",
                relationName = "식품제조·가공업 관계명",
                snapshotName = "식품제조·가공업 snapshot",
                industryId = activeIncludedIndustryId,
            ),
            LicenseSnapshotFixture("5211", "식품소분업", "식품소분업", null),
            LicenseSnapshotFixture("7777", "삭제 관계 업종", "삭제 관계 snapshot", deletedRelationIndustryId, deleteRelation = true),
            LicenseSnapshotFixture("6333", "비활성 마스터 관계명", "과거 비활성 snapshot명", inactiveIncludedIndustryId),
            LicenseSnapshotFixture("6444", "삭제 마스터 관계명", "과거 삭제 snapshot명", deletedIncludedIndustryId),
        ).forEachIndexed { index, fixture ->
            val relationId =
                requireNotNull(
                    jdbcTemplate.queryForObject(
                        """
                        INSERT INTO industry_inclusion_relations(
                            source_industry_id, source_payload_id, sequence_no,
                            included_industry_code, included_industry_name
                        ) VALUES (?, ?, ?, ?, ?)
                        RETURNING id
                        """.trimIndent(),
                        Long::class.java,
                        sourceIndustryId,
                        industryPayloadId,
                        index + 1,
                        fixture.code,
                        fixture.relationName,
                    ),
                )
            if (fixture.deleteRelation) {
                jdbcTemplate.update("UPDATE industry_inclusion_relations SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", relationId)
            }
            jdbcTemplate.update(
                """
                INSERT INTO bid_notice_license_limit_inclusion_snapshots(
                    requirement_id, industry_inclusion_relation_id, industry_source_payload_id,
                    industry_id, industry_code, industry_name, reference_status
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                requirementId,
                relationId,
                industryPayloadId,
                fixture.industryId,
                fixture.code,
                fixture.snapshotName,
                if (fixture.industryId == null) "LEGACY_COMPATIBLE" else "ACTIVE",
            )
        }
    }

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries(code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

    private fun publicationOutcomes(tableName: String): Map<Long, String> {
        require(tableName in PUBLICATION_TABLES)
        return jdbcTemplate
            .query("SELECT bid_notice_id, outcome FROM $tableName") { resultSet, _ ->
                resultSet.getLong("bid_notice_id") to resultSet.getString("outcome")
            }.toMap()
    }

    private fun restrictionBoolean(
        noticeId: Long,
        column: String,
    ): Boolean {
        require(column in RESTRICTION_COLUMNS)
        return requireNotNull(
            jdbcTemplate.queryForObject("SELECT $column FROM bid_notices WHERE id = ?", Boolean::class.java, noticeId),
        )
    }

    private fun enrichmentStatus(
        noticeId: Long,
        type: String,
    ): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM bid_notice_enrichment_statuses WHERE bid_notice_id = ? AND enrichment_type = ?",
            String::class.java,
            noticeId,
            type,
        )

    private data class LicenseSnapshotFixture(
        val code: String,
        val relationName: String,
        val snapshotName: String,
        val industryId: Long?,
        val deleteRelation: Boolean = false,
    )

    private companion object {
        val PUBLICATION_TABLES =
            setOf(
                "bid_notice_participation_region_publications",
                "bid_notice_license_limit_publications",
            )
        val RESTRICTION_COLUMNS = setOf("is_local_restricted", "is_industry_restricted")

        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = SharedPostgresTestServers.migration.container
    }
}
