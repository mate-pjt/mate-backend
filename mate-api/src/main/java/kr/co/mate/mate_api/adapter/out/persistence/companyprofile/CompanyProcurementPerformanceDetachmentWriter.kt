package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 번호를 정정하기 전 회사에 적용된 공사실적을 과거 관측으로 남기고 현재 조회에서 제외한다. */
@Component
class CompanyProcurementPerformanceDetachmentWriter {
    fun detachCurrent(
        tx: DSLContext,
        companyId: Long,
        detachedAt: OffsetDateTime,
    ): CompanyProcurementPerformanceDetachmentWriteResult {
        require(companyId > 0L) { "회사 ID는 양수여야 합니다." }

        // 먼저 현재 회사의 공사실적을 기록 ID 순서대로 잠근 뒤 회사 연결은 유지하고 현재 조회에서 제외된 시각만 한 번 기록한다.
        val observations =
            tx
                .select(
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID,
                    COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.CREATED_AT,
                ).from(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                .orderBy(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.asc())
                .forUpdate()
                .fetch()
        if (observations.isEmpty()) return CompanyProcurementPerformanceDetachmentWriteResult(0)

        val effectiveAt =
            maxOf(
                detachedAt,
                observations.maxOf { observation ->
                    observation[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.CREATED_AT]
                        ?: persistenceError("공사실적 생성 시각이 없습니다.")
                },
            )
        val observationIds =
            observations.map {
                it[COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID] ?: persistenceError("공사실적 ID가 없습니다.")
            }
        val updated =
            tx
                .update(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS)
                .set(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT, effectiveAt)
                .where(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.ID.`in`(observationIds))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROCUREMENT_PERFORMANCE_OBSERVATIONS.DETACHED_AT.isNull)
                .execute()
        if (updated != observations.size) persistenceError("공사실적 현재 조회 제외 상태가 충돌했습니다.")
        return CompanyProcurementPerformanceDetachmentWriteResult(updated)
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class CompanyProcurementPerformanceDetachmentWriteResult(
    val detachedObservationCount: Int,
)
