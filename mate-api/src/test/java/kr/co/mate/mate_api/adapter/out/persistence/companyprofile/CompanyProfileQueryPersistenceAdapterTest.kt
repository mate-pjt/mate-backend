package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var capabilityAdapter: CompanyConstructionCapabilityQueryPersistenceAdapter

    @Autowired
    private lateinit var certificationAdapter: CompanyPublicCertificationQueryPersistenceAdapter

    @Autowired
    private lateinit var performanceAdapter: CompanyPublicProcurementPerformanceQueryPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `asOf capability는 entry별 latest와 반개구간을 적용하고 stable subject와 당시 snapshot을 반환한다`() {
        val companyId = insertCompany("8111111111")
        val industryId = industryId()
        val source = insertReportSource("8111111111", LocalDate.of(2026, 8, 10), PROCESSED_OLD)
        val entryId = insertCapabilityHistory(companyId, industryId, source)

        val atBoundary =
            capabilityAdapter.findEntries(
                CompanyConstructionCapabilityReadQuery(
                    companyId,
                    LocalDate.of(2026, 8, 14),
                    HISTORY_BOUNDARY,
                    501,
                ),
            )
        // PostgreSQL TIMESTAMPTZ의 microsecond 정밀도에서 이 값은 다음 날 00:00 exclusive cutoff와 동치다.
        val beforeRemove =
            capabilityAdapter.findEntries(
                CompanyConstructionCapabilityReadQuery(
                    companyId,
                    LocalDate.of(2026, 8, 15),
                    REMOVE_BOUNDARY.minusNanos(1_000),
                    501,
                ),
            )
        val afterRemove =
            capabilityAdapter.findEntries(
                CompanyConstructionCapabilityReadQuery(companyId, LocalDate.of(2026, 8, 16), REMOVE_BOUNDARY, 501),
            )

        val boundaryValue = atBoundary.single()
        assertThat(boundaryValue.assessmentId).isEqualTo(entryId)
        assertThat(boundaryValue.version).isEqualTo(2L)
        assertThat(boundaryValue.assessmentSubjectName).isEqualTo("stable-subject")
        assertThat(boundaryValue.amountKrw).isEqualByComparingTo("200")
        assertThat(boundaryValue.snapshotDate).isEqualTo(LocalDate.of(2026, 8, 10))
        assertThat(beforeRemove.single().amountKrw).isEqualByComparingTo("200")
        assertThat(afterRemove).isEmpty()
    }

    @Test
    fun `unmapped count는 시점에 보이던 latest PROCESSED G2B snapshot과 exact company만 사용한다`() {
        val companyId = insertCompany("8222222222")
        insertReportSource("8222222222", LocalDate.of(2026, 8, 10), PROCESSED_OLD, "UNMAPPED")
        insertSnapshot(LocalDate.of(2026, 8, 11), PROCESSED_MIDDLE, "PARTIALLY_PROCESSED")
        insertSnapshot(LocalDate.of(2026, 8, 12), PROCESSED_NEW, "PROCESSED")

        val historical =
            capabilityAdapter.countUnmappedObservations(
                CompanyConstructionCapabilityReadQuery(
                    companyId,
                    LocalDate.of(2026, 8, 10),
                    PROCESSED_OLD.plusHours(1),
                    501,
                ),
            )
        val current =
            capabilityAdapter.countUnmappedObservations(
                CompanyConstructionCapabilityReadQuery(companyId, null, null, 501),
            )

        assertThat(historical).isEqualTo(1)
        assertThat(current).isZero()
    }

    @Test
    fun `업종이나 금액이 없어 실적이 되지 못한 대표면허 행만 반환한다`() {
        val companyId = insertCompany("8333333333")
        // 다른 테스트가 커밋해 둔 보고서가 보이지 않도록 먼 과거 시점에서 조회한다.
        val query = CompanyConstructionCapabilityReadQuery(companyId, LocalDate.of(2001, 1, 2), PROCESSED_PAST.plusDays(2), 501)
        insertReportSource("8333333333", LocalDate.of(2001, 1, 1), PROCESSED_PAST)

        assertThat(capabilityAdapter.findUnlistedRepresentatives(query)).isEmpty()

        val source = insertReportSource("8333333333", LocalDate.of(2001, 1, 2), PROCESSED_PAST.plusDays(1), "UNMAPPED")

        assertThat(capabilityAdapter.findUnlistedRepresentatives(query).single().amountKrw).isEqualByComparingTo("100")

        jdbc.update(
            """
            UPDATE procurement_company_capability_observations
            SET mapping_status = 'CURRENT_NAME', target_industry_id = ?, raw_amount_text = '', amount_krw = NULL
            WHERE id = ?
            """.trimIndent(),
            industryId(),
            source.capabilityObservationId,
        )

        assertThat(capabilityAdapter.findUnlistedRepresentatives(query).single().amountKrw).isNull()
    }

    @Test
    fun `certification adapter는 저장된 active UNKNOWN의 provenance를 유지한다`() {
        val companyId = insertCompany("8333333333")
        val source = insertReportSource("8333333333", LocalDate.of(2026, 8, 10), PROCESSED_OLD)
        jdbc.update(
            """
            INSERT INTO company_public_certification_values
                (id, company_id, certification_type, certification_status, value_source,
                 source_snapshot_id, source_observation_id, source_snapshot_date,
                 version, is_active, confirmed_at, created_at, updated_at)
            VALUES (?, ?, 'DISABLED_OWNED', 'UNKNOWN', 'AUTO_INITIAL', ?, ?, DATE '2026-08-10',
                    1, TRUE, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            companyId,
            source.snapshotId,
            source.certificationObservationId,
            PROCESSED_OLD,
            PROCESSED_OLD,
            PROCESSED_OLD,
        )

        val values = certificationAdapter.findActive(companyId, 4)

        val value = values.single()
        assertThat(value.type).isEqualTo(ProcurementCompanyCertificationType.DISABLED_OWNED)
        assertThat(value.status).isEqualTo(CompanyProfileCertificationStatus.UNKNOWN)
        assertThat(value.version).isEqualTo(1L)
        assertThat(value.source).isEqualTo(CompanyProfileValueSource.AUTO_INITIAL)
        assertThat(value.snapshotDate).isEqualTo(LocalDate.of(2026, 8, 10))
    }

    @Test
    fun `performance는 exact SUCCESS가 resolve한 company observation 중 연도별 최신만 반환한다`() {
        val companyId = insertCompany("8444444444")
        val otherCompanyId = insertCompany("8555555555")
        insertPerformance(
            companyId,
            2025,
            PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
            LocalDate.of(2025, 12, 31),
            "10",
            "100",
        )
        insertPerformance(
            companyId,
            2025,
            PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
            LocalDate.of(2025, 12, 31),
            "90",
            "900",
            success = false,
        )
        insertPerformance(
            companyId,
            2026,
            PublicProcurementPerformancePeriodType.CURRENT_YTD,
            LocalDate.of(2026, 6, 30),
            "20",
            "200",
        )
        insertPerformance(
            companyId,
            2026,
            PublicProcurementPerformancePeriodType.CURRENT_YTD,
            LocalDate.of(2026, 8, 31),
            "30",
            "300",
        )
        insertPerformance(
            otherCompanyId,
            2026,
            PublicProcurementPerformancePeriodType.CURRENT_YTD,
            LocalDate.of(2026, 9, 30),
            "99",
            "999",
        )
        insertPerformance(
            companyId,
            2024,
            PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
            LocalDate.of(2024, 12, 31),
            "40",
            "400",
            success = false,
        )

        val values =
            performanceAdapter.findLatestByYear(
                CompanyPublicProcurementPerformanceReadQuery(companyId, 2026, 2024, 2026, 11),
            )

        assertThat(values.map { it.basisYear }).containsExactly(2026, 2025)
        assertThat(values.first().periodEnd).isEqualTo(LocalDate.of(2026, 8, 31))
        assertThat(values.first().constructionContractAmountKrw).isEqualByComparingTo("300")
        assertThat(values.last().constructionContractAmountKrw).isEqualByComparingTo("100")
        assertThat(values).noneMatch { it.basisYear == 2024 }
    }

    @Test
    fun `V68는 승인된 두 partial and temporal index 정의만 추가한다`() {
        val definitions =
            jdbc
                .query(
                    "SELECT indexname, indexdef FROM pg_indexes WHERE schemaname='public' AND indexname IN (?, ?)",
                    { result, _ -> result.getString("indexname") to result.getString("indexdef") },
                    "idx_capability_history_company_entry_valid_from",
                    "idx_procurement_report_snapshots_source_authoritative",
                ).toMap()
        val normalized = definitions.mapValues { it.value.replace(Regex("\\s+"), " ") }

        assertThat(normalized.keys)
            .contains("idx_capability_history_company_entry_valid_from", "idx_procurement_report_snapshots_source_authoritative")
        assertThat(normalized.getValue("idx_capability_history_company_entry_valid_from"))
            .contains("company_id, capability_entry_id, valid_from DESC, resulting_version DESC")
        assertThat(normalized.getValue("idx_procurement_report_snapshots_source_authoritative"))
            .contains("source, snapshot_date DESC, processed_at DESC, id DESC")
            .contains("WHERE ((status)::text = 'PROCESSED'::text)")
    }

    private fun insertCapabilityHistory(
        companyId: Long,
        industryId: Long,
        source: ReportSource,
    ): UUID {
        val entryId = UUID.randomUUID()
        val confirmerAccountId = insertAccount()
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entries
                (id, company_id, display_industry_id, normalized_source_name, assessment_subject_name,
                 amount_krw, representative_license, source_snapshot_date, value_source,
                 source_snapshot_id, source_observation_id, version, is_active,
                 confirmed_by_account_id, confirmed_at,
                 deactivated_at, created_at, updated_at)
            VALUES (?, ?, ?, 'legacy-source', 'stable-subject', 200, TRUE, DATE '2026-08-10',
                    'ADMIN_ACCEPTED_EXTERNAL', ?, NULL, 3, FALSE, ?, ?, ?, ?, ?)
            """.trimIndent(),
            entryId,
            companyId,
            industryId,
            source.snapshotId,
            confirmerAccountId,
            HISTORY_START,
            REMOVE_BOUNDARY,
            HISTORY_START,
            REMOVE_BOUNDARY,
        )
        insertCapabilityHistoryRow(
            entryId,
            companyId,
            industryId,
            source,
            confirmerAccountId,
            "ADD",
            null,
            "100",
            1,
            HISTORY_START,
            HISTORY_BOUNDARY,
        )
        insertCapabilityHistoryRow(
            entryId,
            companyId,
            industryId,
            source,
            confirmerAccountId,
            "UPDATE",
            "100",
            "200",
            2,
            HISTORY_BOUNDARY,
            REMOVE_BOUNDARY,
        )
        insertCapabilityHistoryRow(
            entryId,
            companyId,
            industryId,
            source,
            confirmerAccountId,
            "REMOVE",
            "200",
            null,
            3,
            REMOVE_BOUNDARY,
            null,
        )
        return entryId
    }

    @Suppress("LongParameterList")
    private fun insertCapabilityHistoryRow(
        entryId: UUID,
        companyId: Long,
        industryId: Long,
        source: ReportSource,
        confirmerAccountId: Long,
        action: String,
        beforeAmount: String?,
        afterAmount: String?,
        version: Long,
        validFrom: OffsetDateTime,
        validTo: OffsetDateTime?,
    ) {
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entry_history
                (capability_entry_id, company_id, display_industry_id, normalized_source_name, action,
                 before_amount_krw, after_amount_krw, before_representative_license,
                 after_representative_license, resulting_version, value_source,
                 source_snapshot_id, source_observation_id, confirmed_by_account_id,
                 valid_from, valid_to, created_at)
            VALUES (?, ?, ?, 'legacy-source', ?, ?::numeric, ?::numeric, TRUE,
                    CASE WHEN ?='REMOVE' THEN NULL ELSE TRUE END, ?,
                    CASE WHEN ?='ADD' THEN 'AUTO_INITIAL' ELSE 'ADMIN_ACCEPTED_EXTERNAL' END,
                    ?, CASE WHEN ?='REMOVE' THEN NULL ELSE ? END,
                    CASE WHEN ?='ADD' THEN NULL ELSE ? END, ?, ?, ?)
            """.trimIndent(),
            entryId,
            companyId,
            industryId,
            action,
            beforeAmount,
            afterAmount,
            action,
            version,
            action,
            source.snapshotId,
            action,
            source.capabilityObservationId,
            action,
            confirmerAccountId,
            validFrom,
            validTo,
            validFrom,
        )
    }

    private fun insertReportSource(
        businessNumber: String,
        snapshotDate: LocalDate,
        processedAt: OffsetDateTime,
        mappingStatus: String = "CURRENT_NAME",
    ): ReportSource {
        val snapshotId = insertSnapshot(snapshotDate, processedAt, "PROCESSED")
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    processedAt,
                ),
            )
        val industryId = industryId()
        val capabilityObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO procurement_company_capability_observations
                        (report_company_id, source_row_number, row_fingerprint, raw_industry_name,
                         normalized_source_name, raw_amount_text, amount_krw, raw_representative_license,
                         representative_license, mapping_status, target_industry_id, created_at)
                    VALUES (?,1,?,'synthetic','synthetic','100',100,'Y',TRUE,?,
                            CASE WHEN ? IN ('UNMAPPED','AMBIGUOUS') THEN NULL ELSE ? END,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    reportCompanyId,
                    "a".repeat(64),
                    mappingStatus,
                    mappingStatus,
                    industryId,
                    processedAt,
                ),
            )
        val certificationObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO procurement_company_certification_observations
                        (report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at)
                    VALUES (?,1,'DISABLED_OWNED','', 'UNKNOWN',?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    reportCompanyId,
                    processedAt,
                ),
            )
        return ReportSource(snapshotId, capabilityObservationId, certificationObservationId)
    }

    private fun insertSnapshot(
        snapshotDate: LocalDate,
        processedAt: OffsetDateTime,
        status: String,
    ): UUID {
        val id = UUID.randomUUID()
        val processingAt = processedAt.minusMinutes(1)
        val totalRows = if (status == "PARTIALLY_PROCESSED") 2 else 1
        val failureRows = if (status == "PARTIALLY_PROCESSED") 1 else 0
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id,source,report_name,snapshot_date,original_filename,content_sha256,status,
                 total_row_count,success_row_count,failure_row_count,duplicate_row_count,company_count,
                 uploaded_at,processing_started_at,processed_at,created_at,updated_at)
            VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?, ?,?,1,?,0,1,?,?,?,?,?)
            """.trimIndent(),
            id,
            "query-${UUID.randomUUID()}",
            snapshotDate,
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
            status,
            totalRows,
            failureRows,
            processingAt.minusMinutes(1),
            processingAt,
            processedAt,
            processingAt.minusMinutes(1),
            processedAt,
        )
        return id
    }

    private fun insertPerformance(
        companyId: Long,
        basisYear: Int,
        type: PublicProcurementPerformancePeriodType,
        periodEnd: LocalDate,
        count: String,
        amount: String,
        success: Boolean = true,
    ) {
        val accountId = insertAccount()
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        val observationId = UUID.randomUUID()
        val observedAt = OffsetDateTime.of(periodEnd.atTime(1, 0), ZoneOffset.UTC)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,
                 started_at,completed_at,created_at,updated_at)
            VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            observedAt,
            observedAt,
            observedAt,
            observedAt,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at)
            VALUES (?,?,'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE','SUCCESS',1,?,?,?,?)
            """.trimIndent(),
            stepId,
            runId,
            observedAt,
            observedAt,
            observedAt,
            observedAt,
        )
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,
                 link_system_name,construction_contract_count,construction_contract_amount,observed_at,created_at)
            VALUES (?,?,?,?,?,?,make_date(?,1,1),?,'전체',?::numeric,?::numeric,?,?)
            """.trimIndent(),
            observationId,
            companyId,
            runId,
            stepId,
            basisYear,
            type.name,
            basisYear,
            periodEnd,
            count,
            amount,
            observedAt,
            observedAt,
        )
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_period_results
                (id,run_id,step_id,period_ordinal,basis_year,period_type,period_start,period_end,status,
                 last_attempt_no,acquisition_mode,resolved_observation_id,resolved_at,version,created_at,updated_at)
            VALUES (?,?,?, ?,?,?,make_date(?,1,1),?, ?,1, ?, ?,?,1,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            stepId,
            if (type == PublicProcurementPerformancePeriodType.CURRENT_YTD) 0 else 1,
            basisYear,
            type.name,
            basisYear,
            periodEnd,
            if (success) "SUCCESS" else "NO_DATA",
            if (success) "FRESH" else "FRESH",
            if (success) observationId else null,
            observedAt,
            observedAt,
            observedAt,
        )
    }

    private fun insertCompany(businessNumber: String): Long {
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type,company_name,business_number,representative_name,verification_status)
                    VALUES ('CONSTRUCTION','query-company',?,'representative','LEGACY') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            businessNumber,
            companyId,
        )
        return companyId
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "query-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun industryId(): Long = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))

    private data class ReportSource(
        val snapshotId: UUID,
        val capabilityObservationId: Long,
        val certificationObservationId: Long,
    )

    private companion object {
        val PROCESSED_OLD: OffsetDateTime = OffsetDateTime.parse("2026-08-10T10:00:00+09:00")
        val PROCESSED_MIDDLE: OffsetDateTime = OffsetDateTime.parse("2026-08-11T10:00:00+09:00")
        val PROCESSED_NEW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T10:00:00+09:00")
        val PROCESSED_PAST: OffsetDateTime = OffsetDateTime.parse("2001-01-01T10:00:00+09:00")
        val HISTORY_START: OffsetDateTime = OffsetDateTime.parse("2026-08-13T00:00:00+09:00")
        val HISTORY_BOUNDARY: OffsetDateTime = OffsetDateTime.parse("2026-08-14T00:00:00+09:00")
        val REMOVE_BOUNDARY: OffsetDateTime = OffsetDateTime.parse("2026-08-16T00:00:00+09:00")
    }
}
