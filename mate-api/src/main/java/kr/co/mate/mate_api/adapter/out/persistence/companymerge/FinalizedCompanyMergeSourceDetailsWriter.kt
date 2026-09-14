package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 원본 회사 tombstone의 식별 정보와 종료 시각을 유지하고 사용자 상세값만 비운다. */
@Component
internal class FinalizedCompanyMergeSourceDetailsWriter(
    private val dsl: DSLContext,
) {
    /**
     * @param sourceCompanyId 같은 transaction에서 보호 검사를 통과하고 잠근 원본 회사
     * @param now 실제 선행 시각을 반영하고 현재 작업 lease 안에 있는 변경 시각
     * @throws IllegalStateException 원본 사용 종료가 취소되었거나 회사가 없으면 전체 transaction을 되돌린다
     */
    fun clear(
        sourceCompanyId: Long,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANIES)
                .setNull(COMPANIES.REPRESENTATIVE_NAME)
                .setNull(COMPANIES.LOGO_URL)
                .setNull(COMPANIES.ZIP_CODE)
                .setNull(COMPANIES.BASE_ADDRESS)
                .setNull(COMPANIES.DETAIL_ADDRESS)
                .setNull(COMPANIES.EMPLOYEE_SCALE)
                .setNull(COMPANIES.ESTABLISHED_YEAR)
                .setNull(COMPANIES.WEBSITE)
                .setNull(COMPANIES.PHONE)
                .setNull(COMPANIES.REGION_ID)
                .setNull(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE)
                .set(COMPANIES.UPDATED_AT, now)
                .where(COMPANIES.ID.eq(sourceCompanyId))
                .and(COMPANIES.DELETED_AT.isNotNull)
                .execute()
        check(updated == 1) { "성공 정리 원본 회사의 상세값을 비울 수 없습니다." }
    }
}
