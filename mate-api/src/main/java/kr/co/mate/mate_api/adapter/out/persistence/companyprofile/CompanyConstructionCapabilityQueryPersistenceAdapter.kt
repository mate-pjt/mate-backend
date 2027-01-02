package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyUnlistedRepresentative
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import java.lang.Short as JavaShort

/** capability current/history와 report unresolved count를 개인정보 없는 read model로 변환한다. */
@Repository
class CompanyConstructionCapabilityQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyConstructionCapabilityReadPort {
    override fun findEntries(query: CompanyConstructionCapabilityReadQuery): List<CompanyConstructionCapabilityReadModel> =
        if (query.cutoff == null) findCurrent(query) else findAsOf(query)

    override fun countUnmappedObservations(query: CompanyConstructionCapabilityReadQuery): Int {
        val count =
            fetchReportObservations(
                query,
                select = "count(observation.id) AS unmapped_count",
                condition = "observation.mapping_status IN ('AMBIGUOUS', 'UNMAPPED')",
            ).firstOrNull()
        return required(count?.get("unmapped_count", Long::class.java), "capability 미매핑 관측 수가 없습니다.").toInt()
    }

    override fun findUnlistedRepresentatives(query: CompanyConstructionCapabilityReadQuery): List<CompanyUnlistedRepresentative> =
        fetchReportObservations(
            query,
            select = "observation.amount_krw",
            condition =
                "observation.representative_license = TRUE " +
                    "AND (observation.amount_krw IS NULL OR observation.target_industry_id IS NULL)",
        ).map { CompanyUnlistedRepresentative(it.get("amount_krw", BigDecimal::class.java)) }

    /** 선택 시점에 보이던 최신 PROCESSED G2B 보고서에서 이 회사의 관측만 읽는다. */
    private fun fetchReportObservations(
        query: CompanyConstructionCapabilityReadQuery,
        select: String,
        condition: String,
    ): List<Record> {
        val temporalPredicate =
            if (query.asOf == null) {
                ""
            } else {
                "AND snapshot_date <= ?::date AND processed_at <= ?::timestamptz"
            }
        val bindings = mutableListOf<Any>()
        if (query.asOf != null) {
            bindings += query.asOf
            bindings += required(query.cutoff, "capability 조회 cutoff가 없습니다.")
        }
        bindings += query.companyId
        return dsl
            .resultQuery(
                """
                WITH target_snapshot AS (
                    SELECT id
                    FROM procurement_company_report_snapshots
                    WHERE source = 'G2B_REPORT'
                      AND status = 'PROCESSED'
                      $temporalPredicate
                    ORDER BY snapshot_date DESC, processed_at DESC, id DESC
                    LIMIT 1
                ), company_identity AS (
                    SELECT business_number
                    FROM companies
                    WHERE id = ? AND deleted_at IS NULL
                )
                SELECT $select
                FROM target_snapshot snapshot
                JOIN procurement_company_report_companies report_company
                  ON report_company.snapshot_id = snapshot.id
                 AND report_company.business_number = (SELECT business_number FROM company_identity)
                JOIN procurement_company_capability_observations observation
                  ON observation.report_company_id = report_company.id
                WHERE $condition
                """.trimIndent(),
                *bindings.toTypedArray(),
            ).fetch()
    }

    private fun findCurrent(query: CompanyConstructionCapabilityReadQuery): List<CompanyConstructionCapabilityReadModel> =
        dsl
            .resultQuery(
                """
                SELECT entry.id AS assessment_id,
                       entry.version,
                       entry.display_industry_id AS industry_id,
                       industry.code AS industry_code,
                       industry.name AS industry_name,
                       entry.assessment_subject_name,
                       entry.amount_krw,
                       entry.assessment_year,
                       entry.representative_license,
                       entry.source_snapshot_date AS snapshot_date,
                       entry.value_source AS provenance_type
                FROM company_construction_capability_entries entry
                JOIN industries industry ON industry.id = entry.display_industry_id
                WHERE entry.company_id = ?
                  AND entry.is_active = TRUE
                ORDER BY industry.code, industry.id, entry.assessment_subject_name, entry.id
                LIMIT ?
                """.trimIndent(),
                query.companyId,
                query.limit,
            ).fetch(::toReadModel)

    /**
     * 면허만 수락한 이력에는 그 면허의 보고서가 연결되지만 평가액은 보고서와 다르다.
     * 이 경우 당시까지 같은 금액을 실제로 확정한 마지막 이력에서 평가액의 출처와 관측일을 읽는다.
     * 면허 수락이 연속되어도 아직 보류 중인 금액에는 새 보고서의 연도가 붙지 않는다.
     */
    private fun findAsOf(query: CompanyConstructionCapabilityReadQuery): List<CompanyConstructionCapabilityReadModel> {
        val cutoff = required(query.cutoff, "capability 조회 cutoff가 없습니다.")
        return dsl
            .resultQuery(
                """
                WITH ranked AS (
                    SELECT entry.id AS assessment_id,
                           history.resulting_version AS version,
                           entry.display_industry_id AS industry_id,
                           industry.code AS industry_code,
                           industry.name AS industry_name,
                           entry.assessment_subject_name,
                           history.after_amount_krw AS amount_krw,
                           history.after_assessment_year AS assessment_year,
                           history.after_representative_license AS representative_license,
                           snapshot.snapshot_date,
                           amount_source.value_source AS provenance_type,
                           row_number() OVER (
                               PARTITION BY history.capability_entry_id
                               ORDER BY history.valid_from DESC, history.resulting_version DESC
                           ) AS row_rank
                    FROM company_construction_capability_entry_history history
                    JOIN company_construction_capability_entries entry
                      ON entry.id = history.capability_entry_id
                    JOIN industries industry ON industry.id = history.display_industry_id
                    JOIN LATERAL (
                        SELECT prior.value_source, prior.source_snapshot_id
                        FROM company_construction_capability_entry_history prior
                        LEFT JOIN procurement_company_capability_observations observation
                          ON observation.id = prior.source_observation_id
                        WHERE prior.capability_entry_id = history.capability_entry_id
                          AND prior.resulting_version <= history.resulting_version
                          AND prior.after_amount_krw = history.after_amount_krw
                          AND NOT (
                              prior.value_source = 'ADMIN_ACCEPTED_EXTERNAL'
                              AND prior.action = 'UPDATE'
                              AND prior.before_amount_krw = prior.after_amount_krw
                              AND observation.amount_krw IS DISTINCT FROM prior.after_amount_krw
                          )
                        ORDER BY prior.resulting_version DESC
                        LIMIT 1
                    ) amount_source ON TRUE
                    LEFT JOIN procurement_company_report_snapshots snapshot
                      ON snapshot.id = amount_source.source_snapshot_id
                    WHERE history.company_id = ?
                      AND history.valid_from <= ?::timestamptz
                      AND (history.valid_to IS NULL OR history.valid_to > ?::timestamptz)
                )
                SELECT assessment_id, version, industry_id, industry_code, industry_name,
                       assessment_subject_name, amount_krw, assessment_year,
                       representative_license, snapshot_date, provenance_type
                FROM ranked
                WHERE row_rank = 1
                  AND amount_krw IS NOT NULL
                ORDER BY industry_code, industry_id, assessment_subject_name, assessment_id
                LIMIT ?
                """.trimIndent(),
                query.companyId,
                cutoff,
                cutoff,
                query.limit,
            ).fetch(::toReadModel)
    }

    private fun toReadModel(record: Record): CompanyConstructionCapabilityReadModel =
        CompanyConstructionCapabilityReadModel(
            assessmentId = required(record.get("assessment_id", UUID::class.java), "capability ID가 없습니다."),
            version = positiveVersion(record.get("version", Long::class.java), "capability version이 올바르지 않습니다."),
            industryId = required(record.get("industry_id", Long::class.java), "capability 업종 ID가 없습니다."),
            industryCode = required(record.get("industry_code", String::class.java), "capability 업종 코드가 없습니다."),
            industryName = required(record.get("industry_name", String::class.java), "capability 업종명이 없습니다."),
            assessmentSubjectName = required(record.get("assessment_subject_name", String::class.java), "capability 표시명이 없습니다."),
            amountKrw = required(record.get("amount_krw", BigDecimal::class.java), "capability 금액이 없습니다."),
            assessmentYear = record.get("assessment_year", JavaShort::class.java)?.toInt(),
            // 원시 boolean으로 읽으면 미확인(null)이 대표면허 아님(false)으로 바뀐다.
            representativeLicense = record.get("representative_license", Boolean::class.javaObjectType),
            snapshotDate = record.get("snapshot_date", LocalDate::class.java),
            provenanceType = enumValue(record.get("provenance_type", String::class.java), "capability 출처가 올바르지 않습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun positiveVersion(
        value: Long?,
        message: String,
    ): Long = required(value, message).takeIf { it > 0L } ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
