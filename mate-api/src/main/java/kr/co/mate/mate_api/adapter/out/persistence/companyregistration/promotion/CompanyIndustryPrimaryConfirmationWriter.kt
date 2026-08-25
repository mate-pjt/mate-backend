package kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyIndustryRepresentativePersistenceAdapter
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyIndustriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 기존 업종과 수집 근거를 지우지 않고 사용자가 확인한 주력업종만 변경한다. */
@Component
class CompanyIndustryPrimaryConfirmationWriter(
    private val representativeAdapter: CompanyIndustryRepresentativePersistenceAdapter,
) {
    fun confirm(
        tx: DSLContext,
        companyId: Long,
        industryId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val active =
            tx
                .selectFrom(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .orderBy(COMPANY_INDUSTRIES.ID)
                .forUpdate()
                .fetch()
        val existingSelected = active.singleOrNull { it.industryId == industryId }
        active
            .filter { it.id != existingSelected?.id && it.isPrimary == true }
            .forEach { current -> updatePrimary(tx, current, primary = false, accountId, now) }
        val selected =
            if (existingSelected == null) {
                insertSelected(tx, companyId, industryId, accountId, now)
            } else {
                if (existingSelected.isPrimary != true || existingSelected.valueSource != USER_CONFIRMED) {
                    updatePrimary(tx, existingSelected, primary = true, accountId, now)
                }
                existingSelected
            }
        representativeAdapter.confirmUserSelection(
            tx = tx,
            companyId = companyId,
            selectedMembershipId = required(selected.id, "선택한 회사 업종 ID가 없습니다."),
            accountId = accountId,
            now = now,
        )
    }

    private fun insertSelected(
        tx: DSLContext,
        companyId: Long,
        industryId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ): CompanyIndustriesRecord {
        val record =
            tx
                .insertInto(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRIES.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, true)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, 1L)
                .set(COMPANY_INDUSTRIES.CREATED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .returning()
                .fetchOne()
                ?: persistenceError("사용자가 확인한 주력업종을 저장할 수 없습니다.")
        appendHistory(tx, record, beforePrimary = false, action = "ADD", accountId, now)
        return record
    }

    private fun updatePrimary(
        tx: DSLContext,
        current: CompanyIndustriesRecord,
        primary: Boolean,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val membershipId = required(current.id, "변경할 회사 업종 ID가 없습니다.")
        val beforePrimary = current.isPrimary == true
        val currentVersion = required(current.version, "변경할 회사 업종 version이 없습니다.")
        val closed =
            tx
                .update(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID.eq(membershipId))
                .and(COMPANY_INDUSTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 회사 업종 이력을 닫을 수 없습니다.")
        val updated =
            tx
                .update(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, primary)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, USER_CONFIRMED)
                .setNull(COMPANY_INDUSTRIES.SOURCE_RUN_ID)
                .setNull(COMPANY_INDUSTRIES.SOURCE_STEP_ID)
                .setNull(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID)
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, currentVersion + 1L)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRIES.ID.eq(membershipId))
                .and(COMPANY_INDUSTRIES.VERSION.eq(currentVersion))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .execute()
        if (updated != 1) persistenceError("회사 주력업종 변경이 다른 요청과 충돌했습니다.")
        current.isPrimary = primary
        current.valueSource = USER_CONFIRMED
        current.sourceRunId = null
        current.sourceStepId = null
        current.sourceObservationId = null
        current.confirmedByAccountId = accountId
        current.confirmedAt = now
        current.version = currentVersion + 1L
        current.updatedAt = now
        appendHistory(tx, current, beforePrimary, "UPDATE", accountId, now)
    }

    private fun appendHistory(
        tx: DSLContext,
        current: CompanyIndustriesRecord,
        beforePrimary: Boolean,
        action: String,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID, required(current.id, "회사 업종 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_ID, required(current.companyId, "회사 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.INDUSTRY_ID, required(current.industryId, "업종 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.ACTION, action)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_ACTIVE, action != "ADD")
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_ACTIVE, true)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_PRIMARY, beforePrimary)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_PRIMARY, current.isPrimary == true)
                .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, required(current.version, "회사 업종 version이 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("회사 주력업종 이력을 저장할 수 없습니다.")
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val USER_CONFIRMED = "USER_CONFIRMED"
    }
}
