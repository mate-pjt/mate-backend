package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** SUCCESS period provenance와 exact period가 일치하는 회사 소유 공사실적만 읽는다. */
@Repository
class CompanyPublicProcurementPerformanceQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyPublicProcurementPerformanceReadPort {
    override fun findLatestByYear(query: CompanyPublicProcurementPerformanceReadQuery): List<CompanyPublicProcurementPerformanceReadModel> =
        dsl
            .resultQuery(
                """
                WITH ranked AS (
                    SELECT observation.basis_year,
                           observation.period_type,
                           observation.period_start,
                           observation.period_end,
                           observation.construction_contract_count,
                           observation.construction_contract_amount,
                           observation.link_system_name,
                           observation.observed_at,
                           row_number() OVER (
                               PARTITION BY observation.basis_year
                               ORDER BY observation.period_end DESC, observation.observed_at DESC, observation.id DESC
                           ) AS row_rank
                    FROM company_procurement_performance_observations observation
                    WHERE observation.company_id = ?
                      AND observation.detached_at IS NULL
                      AND observation.basis_year BETWEEN ? AND ?
                      AND (
                          (observation.basis_year = ? AND observation.period_type = 'CURRENT_YTD')
                          OR
                          (observation.basis_year < ? AND observation.period_type = 'COMPLETED_YEAR')
                      )
                      AND EXISTS (
                          SELECT 1
                          FROM company_procurement_performance_period_results result
                          WHERE result.status = 'SUCCESS'
                            AND result.resolved_observation_id = observation.id
                            AND result.basis_year = observation.basis_year
                            AND result.period_type = observation.period_type
                            AND result.period_start = observation.period_start
                            AND result.period_end = observation.period_end
                            AND (
                                (result.acquisition_mode = 'FRESH' AND result.step_id = observation.step_id)
                                OR result.acquisition_mode = 'REUSED_COMPLETED_YEAR'
                            )
                      )
                )
                SELECT basis_year, period_type, period_start, period_end,
                       construction_contract_count, construction_contract_amount,
                       link_system_name, observed_at
                FROM ranked
                WHERE row_rank = 1
                ORDER BY basis_year DESC
                LIMIT ?
                """.trimIndent(),
                query.companyId,
                query.fromYear,
                query.toYear,
                query.currentYear,
                query.currentYear,
                query.limit,
            ).fetch(::toReadModel)

    private fun toReadModel(record: Record): CompanyPublicProcurementPerformanceReadModel =
        CompanyPublicProcurementPerformanceReadModel(
            basisYear = required(record.get("basis_year", Short::class.java), "공사실적 기준연도가 없습니다.").toInt(),
            periodType = enumValue(record.get("period_type", String::class.java), "공사실적 기간 종류가 올바르지 않습니다."),
            periodStart = required(record.get("period_start", LocalDate::class.java), "공사실적 시작일이 없습니다."),
            periodEnd = required(record.get("period_end", LocalDate::class.java), "공사실적 종료일이 없습니다."),
            constructionContractCount =
                required(record.get("construction_contract_count", BigDecimal::class.java), "공사실적 건수가 없습니다."),
            constructionContractAmountKrw =
                required(record.get("construction_contract_amount", BigDecimal::class.java), "공사실적 금액이 없습니다."),
            linkSystemName = required(record.get("link_system_name", String::class.java), "공사실적 연계시스템명이 없습니다."),
            observedAt = required(record.get("observed_at", OffsetDateTime::class.java), "공사실적 관측시각이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
