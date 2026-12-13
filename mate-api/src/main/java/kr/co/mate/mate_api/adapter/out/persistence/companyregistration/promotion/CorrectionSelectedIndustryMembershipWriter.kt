package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 서류 인증이나 번호 정정 때 사용자가 고른 업종이 없으면 직접 확인한 업종으로 추가한다. */
@Component
class CorrectionSelectedIndustryMembershipWriter {
    fun addIfAbsent(
        tx: DSLContext,
        companyId: Long,
        industryId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val existing =
            tx
                .select(COMPANY_INDUSTRIES.ID)
                .from(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.INDUSTRY_ID.eq(industryId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne(COMPANY_INDUSTRIES.ID)
        if (existing != null) return

        val membershipId =
            tx
                .insertInto(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRIES.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, false)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, 1L)
                .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .returningResult(COMPANY_INDUSTRIES.ID)
                .fetchOne(COMPANY_INDUSTRIES.ID)
                ?: persistenceError("사용자가 고른 회사 업종을 추가할 수 없습니다.")

        val historyInserted =
            tx
                .insertInto(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID, membershipId)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_HISTORY.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRY_HISTORY.ACTION, "ADD")
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_ACTIVE, false)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_ACTIVE, true)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_PRIMARY, false)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_PRIMARY, false)
                .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, 1L)
                .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (historyInserted != 1) persistenceError("사용자가 고른 회사 업종 이력을 추가할 수 없습니다.")
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val USER_CONFIRMED = "USER_CONFIRMED"
    }
}
