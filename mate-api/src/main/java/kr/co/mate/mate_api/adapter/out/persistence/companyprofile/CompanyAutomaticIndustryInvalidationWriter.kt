package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyIndustriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyIndustryRepresentativeStatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 사업자번호를 바로잡을 때 나라장터에서 자동 반영한 업종만 현재 회사에서 해제한다. */
@Component
class CompanyAutomaticIndustryInvalidationWriter {
    /** 상위 거래 안에서 자동 업종과 자동 대표 업종을 해제하고 새 번호 자료를 다시 받을 준비를 한다. */
    fun invalidate(
        tx: DSLContext,
        companyId: Long,
        now: OffsetDateTime,
    ): CompanyAutomaticIndustryInvalidationResult {
        // 먼저 자동 업종과 대표 업종을 차례로 잠근 뒤 현재값을 이력으로 닫는다.
        // 마지막에는 새 번호 자료를 처음부터 다시 읽게 한다.
        val memberships = lockAutomaticMemberships(tx, companyId)
        memberships.forEach { removeMembership(tx, it, now) }
        val representativeChanged = lockAutomaticRepresentative(tx, companyId)?.let { clearRepresentative(tx, it, now) } ?: false
        val cursorReset = resetCursor(tx, companyId)
        return CompanyAutomaticIndustryInvalidationResult(memberships.size, representativeChanged, cursorReset)
    }

    private fun lockAutomaticMemberships(
        tx: DSLContext,
        companyId: Long,
    ): List<CompanyIndustriesRecord> =
        tx
            .selectFrom(COMPANY_INDUSTRIES)
            .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_INDUSTRIES.VALUE_SOURCE.eq(AUTO_INITIAL))
            .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
            .orderBy(COMPANY_INDUSTRIES.ID)
            .forUpdate()
            .fetch()

    private fun removeMembership(
        tx: DSLContext,
        current: CompanyIndustriesRecord,
        now: OffsetDateTime,
    ) {
        val id = required(current.id, "자동 업종 ID가 없습니다.")
        val version = required(current.version, "자동 업종 버전이 없습니다.")
        closeMembershipHistory(tx, id, now)
        val updated =
            tx
                .update(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, false)
                .set(COMPANY_INDUSTRIES.VERSION, version + 1L)
                .set(COMPANY_INDUSTRIES.DELETED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRIES.ID.eq(id))
                .and(COMPANY_INDUSTRIES.VERSION.eq(version))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .execute()
        if (updated != 1) persistenceError("자동 업종 해제 상태가 다른 요청과 충돌했습니다.")
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID, id)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_ID, required(current.companyId, "자동 업종 회사 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.INDUSTRY_ID, required(current.industryId, "자동 업종 분류 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.ACTION, "REMOVE")
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_ACTIVE, true)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_ACTIVE, false)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_PRIMARY, required(current.isPrimary, "자동 업종 대표 여부가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_PRIMARY, false)
                .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, version + 1L)
                .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_RUN_ID, required(current.sourceRunId, "자동 업종 조회 실행 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_STEP_ID, required(current.sourceStepId, "자동 업종 조회 단계 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.SOURCE_OBSERVATION_ID, required(current.sourceObservationId, "자동 업종 관측 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("자동 업종 해제 이력을 저장할 수 없습니다.")
    }

    private fun lockAutomaticRepresentative(
        tx: DSLContext,
        companyId: Long,
    ): CompanyIndustryRepresentativeStatesRecord? =
        tx
            .selectFrom(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
            .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
            .and(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VALUE_SOURCE.eq(AUTO_INITIAL))
            .forUpdate()
            .fetchOne()

    private fun clearRepresentative(
        tx: DSLContext,
        current: CompanyIndustryRepresentativeStatesRecord,
        now: OffsetDateTime,
    ): Boolean {
        if (current.representativeStatus == UNDETERMINED && current.selectedCompanyIndustryId == null) return false
        val companyId = required(current.companyId, "자동 대표 업종 회사 ID가 없습니다.")
        val version = required(current.version, "자동 대표 업종 버전이 없습니다.")
        closeRepresentativeHistory(tx, companyId, now)
        val updated =
            tx
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS, UNDETERMINED)
                .setNull(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION, version + 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.VERSION.eq(version))
                .execute()
        if (updated != 1) persistenceError("자동 대표 업종 해제 상태가 다른 요청과 충돌했습니다.")
        val inserted =
            tx
                .insertInto(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID, companyId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.ACTION, "UPDATE")
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_STATUS, current.representativeStatus)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_STATUS, UNDETERMINED)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.BEFORE_SELECTED_COMPANY_INDUSTRY_ID, current.selectedCompanyIndustryId)
                .setNull(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.AFTER_SELECTED_COMPANY_INDUSTRY_ID)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.RESULTING_VERSION, version + 1L)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(
                    COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_RUN_ID,
                    required(current.sourceRunId, "자동 대표 업종 조회 실행 ID가 없습니다."),
                ).set(
                    COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_STEP_ID,
                    required(current.sourceStepId, "자동 대표 업종 조회 단계 ID가 없습니다."),
                ).set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.SOURCE_OBSERVATION_ID, current.sourceObservationId)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("자동 대표 업종 해제 이력을 저장할 수 없습니다.")
        return true
    }

    private fun resetCursor(
        tx: DSLContext,
        companyId: Long,
    ): Boolean {
        val locked =
            tx
                .select(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID)
                .from(COMPANY_INDUSTRY_PROJECTION_STATES)
                .where(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID.eq(companyId))
                .forUpdate()
                .fetchOne() ?: return false
        val lockedCompanyId =
            required(
                locked[COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID],
                "업종 재조회 위치의 회사 ID가 없습니다.",
            )
        return tx
            .deleteFrom(COMPANY_INDUSTRY_PROJECTION_STATES)
            .where(COMPANY_INDUSTRY_PROJECTION_STATES.COMPANY_ID.eq(lockedCompanyId))
            .execute() == 1
    }

    private fun closeMembershipHistory(
        tx: DSLContext,
        membershipId: Long,
        now: OffsetDateTime,
    ) {
        val closed =
            tx
                .update(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID.eq(membershipId))
                .and(COMPANY_INDUSTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 자동 업종 이력을 하나로 확인할 수 없습니다.")
    }

    private fun closeRepresentativeHistory(
        tx: DSLContext,
        companyId: Long,
        now: OffsetDateTime,
    ) {
        val closed =
            tx
                .update(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY)
                .set(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 자동 대표 업종 이력을 하나로 확인할 수 없습니다.")
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val AUTO_INITIAL = "AUTO_INITIAL"
        const val UNDETERMINED = "UNDETERMINED"
    }
}

data class CompanyAutomaticIndustryInvalidationResult(
    val removedMemberships: Int,
    val representativeCleared: Boolean,
    val cursorReset: Boolean,
)
