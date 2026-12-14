package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CompanyIndustryPrimaryConfirmationWriter
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdateOutcome
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyBasicInformationPersistenceCommand
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyIndustriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/**
 * 회사 행을 잠근 뒤 주소·지역·개업일과 업종 목록·대표 업종을 함께 바꾼다.
 *
 * 호출자의 transaction 안에서 실행하므로 중간에 실패하면 모든 변경이 되돌아간다.
 * 업종 행은 지우지 않고 soft delete와 변경 이력으로 남긴다.
 */
@Repository
class CompanyBasicInformationUpdatePersistenceAdapter(
    private val dsl: DSLContext,
    private val primaryConfirmationWriter: CompanyIndustryPrimaryConfirmationWriter,
) : CompanyBasicInformationUpdatePort {
    override fun update(command: UpdateCompanyBasicInformationPersistenceCommand): CompanyBasicInformationUpdateOutcome {
        // 같은 회사의 저장을 줄 세우기 위해 회사 행을 먼저 잠근다. 마지막에 끝난 저장이 남는다.
        val verificationStatus =
            lockActiveCompany(command.companyId) ?: return CompanyBasicInformationUpdateOutcome.CompanyNotFound

        // 인증 회사는 개업일이 필수다. 미인증 회사는 인증 해제 전 입력한 날짜만 유지할 수 있다.
        val openingDate = command.edit.openingDate
        if (verificationStatus == VERIFIED && openingDate == null) return CompanyBasicInformationUpdateOutcome.OpeningDateRequired
        if (verificationStatus == UNVERIFIED && openingDate != null) return CompanyBasicInformationUpdateOutcome.OpeningDateNotAllowed

        // 쓰기 전에 모든 코드를 선택 가능한 업종 ID로 바꾼다. 하나라도 없으면 아무것도 바꾸지 않는다.
        val industryIdsByCode = findSelectableIndustryIds(command.edit.industryCodes)
        if (industryIdsByCode.size != command.edit.industryCodes.size) {
            return CompanyBasicInformationUpdateOutcome.UnknownIndustryCode
        }

        updateCompanyRow(command, verificationStatus)

        // 대표 업종을 먼저 확정해 다른 행의 대표 표시를 내린 뒤 나머지 목록을 맞춘다.
        // 그래야 아래에서 해제하는 행이 대표인 채로 지워지지 않는다.
        val primaryIndustryId = industryIdsByCode.getValue(command.edit.primaryIndustryCode)
        primaryConfirmationWriter.confirm(dsl, command.companyId, primaryIndustryId, command.accountId, command.changedAt)
        syncMemberships(command, industryIdsByCode.values.toSet())
        return CompanyBasicInformationUpdateOutcome.Updated
    }

    /** 삭제되지 않은 회사 행을 잠그고 인증 상태를 돌려준다. 회사가 없으면 null이다. */
    private fun lockActiveCompany(companyId: Long): String? =
        dsl
            .select(COMPANIES.VERIFICATION_STATUS)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne()
            ?.let { required(it[COMPANIES.VERIFICATION_STATUS], "회사 인증 상태가 없습니다.") }

    /** 업종 조회 API와 같은 기준(코드가 있고 활성이며 삭제되지 않음)으로 고를 수 있는 업종만 코드별 ID로 돌려준다. */
    private fun findSelectableIndustryIds(codes: List<String>): Map<String, Long> =
        dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .fetch()
            .associate { required(it[INDUSTRIES.CODE], "업종 코드가 없습니다.") to required(it[INDUSTRIES.ID], "업종 ID가 없습니다.") }

    private fun updateCompanyRow(
        command: UpdateCompanyBasicInformationPersistenceCommand,
        verificationStatus: String,
    ) {
        val address = command.edit.address
        val updated =
            dsl
                .update(COMPANIES)
                .set(COMPANIES.ZIP_CODE, address?.zipCode)
                .set(COMPANIES.BASE_ADDRESS, address?.baseAddress)
                .set(COMPANIES.DETAIL_ADDRESS, address?.detailAddress)
                .set(COMPANIES.REGION_ID, command.regionId)
                .apply {
                    if (verificationStatus != UNVERIFIED) set(COMPANIES.OPENING_DATE, command.edit.openingDate)
                }.set(COMPANIES.UPDATED_AT, command.changedAt)
                .where(COMPANIES.ID.eq(command.companyId))
                .execute()
        if (updated != 1) persistenceError("잠근 회사의 기본 정보를 저장할 수 없습니다.")
    }

    /**
     * 현재 보유 업종을 요청 목록에 맞춘다.
     *
     * 요청에 있는데 없는 업종은 대표가 아닌 사용자 확인 업종으로 추가한다.
     * 화면에 보이는 업종(코드가 있고 활성) 중 요청에 없는 것은 해제한다.
     * 업종 마스터에서 비활성이 되어 화면에 보이지 않는 행은 사용자가 고를 수 없었으므로 그대로 둔다.
     */
    private fun syncMemberships(
        command: UpdateCompanyBasicInformationPersistenceCommand,
        requestedIndustryIds: Set<Long>,
    ) {
        val active =
            dsl
                .selectFrom(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(command.companyId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .orderBy(COMPANY_INDUSTRIES.ID)
                .forUpdate()
                .fetch()
        val heldIndustryIds = active.map { required(it.industryId, "회사 업종 분류 ID가 없습니다.") }.toSet()
        (requestedIndustryIds - heldIndustryIds).sorted().forEach { addMembership(command, it) }
        val visibleHeldIds = selectableAmong(heldIndustryIds - requestedIndustryIds)
        active
            .filter { it.industryId in visibleHeldIds }
            .forEach { removeMembership(it, command.accountId, command.changedAt) }
    }

    /** 업종 ID 중 지금 화면에서 고를 수 있는 것만 돌려준다. */
    private fun selectableAmong(industryIds: Set<Long>): Set<Long> =
        if (industryIds.isEmpty()) {
            emptySet()
        } else {
            dsl
                .select(INDUSTRIES.ID)
                .from(INDUSTRIES)
                .where(INDUSTRIES.ID.`in`(industryIds))
                .and(INDUSTRIES.CODE.isNotNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .fetch(INDUSTRIES.ID)
                .filterNotNull()
                .toSet()
        }

    private fun addMembership(
        command: UpdateCompanyBasicInformationPersistenceCommand,
        industryId: Long,
    ) {
        val record =
            dsl
                .insertInto(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.COMPANY_ID, command.companyId)
                .set(COMPANY_INDUSTRIES.INDUSTRY_ID, industryId)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, false)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, command.accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, command.changedAt)
                .set(COMPANY_INDUSTRIES.VERSION, 1L)
                .set(COMPANY_INDUSTRIES.CREATED_AT, command.changedAt)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, command.changedAt)
                .returning()
                .fetchOne() ?: persistenceError("회사 업종을 추가할 수 없습니다.")
        appendHistory(record, action = "ADD", beforeActive = false, beforePrimary = false, command.accountId, command.changedAt)
    }

    /**
     * 사용자가 목록에서 뺀 업종을 soft delete한다.
     * 자동 수집으로 들어온 업종이어도 해제한 사람은 사용자이므로 출처를 사용자 확인으로 바꾸고 확인 계정을 남긴다.
     * 행은 이미 잠겨 있지만, 버전이 달라졌으면 예상과 다른 상태이므로 실패시켜 전체 저장을 되돌린다.
     */
    private fun removeMembership(
        current: CompanyIndustriesRecord,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val id = required(current.id, "해제할 회사 업종 ID가 없습니다.")
        val version = required(current.version, "해제할 회사 업종 버전이 없습니다.")
        val beforePrimary = required(current.isPrimary, "해제할 회사 업종 대표 여부가 없습니다.")
        closeHistory(id, now)
        val removed =
            dsl
                .update(COMPANY_INDUSTRIES)
                .set(COMPANY_INDUSTRIES.IS_PRIMARY, false)
                .set(COMPANY_INDUSTRIES.VALUE_SOURCE, USER_CONFIRMED)
                .setNull(COMPANY_INDUSTRIES.SOURCE_RUN_ID)
                .setNull(COMPANY_INDUSTRIES.SOURCE_STEP_ID)
                .setNull(COMPANY_INDUSTRIES.SOURCE_OBSERVATION_ID)
                .set(COMPANY_INDUSTRIES.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRIES.CONFIRMED_AT, now)
                .set(COMPANY_INDUSTRIES.VERSION, version + 1L)
                .set(COMPANY_INDUSTRIES.DELETED_AT, now)
                .set(COMPANY_INDUSTRIES.UPDATED_AT, now)
                .where(COMPANY_INDUSTRIES.ID.eq(id))
                .and(COMPANY_INDUSTRIES.VERSION.eq(version))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .returning()
                .fetchOne() ?: persistenceError("회사 업종 해제가 다른 요청과 충돌했습니다.")
        appendHistory(removed, action = "REMOVE", beforeActive = true, beforePrimary = beforePrimary, accountId, now)
    }

    private fun closeHistory(
        membershipId: Long,
        now: OffsetDateTime,
    ) {
        val closed =
            dsl
                .update(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID.eq(membershipId))
                .and(COMPANY_INDUSTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 회사 업종 이력을 하나로 확인할 수 없습니다.")
    }

    /** 변경 뒤 행 상태를 새 이력 구간으로 연다. ADD는 이전에 없던 행, REMOVE는 활성에서 비활성으로 바뀐 행이다. */
    private fun appendHistory(
        after: CompanyIndustriesRecord,
        action: String,
        beforeActive: Boolean,
        beforePrimary: Boolean,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        val inserted =
            dsl
                .insertInto(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID, required(after.id, "회사 업종 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.COMPANY_ID, required(after.companyId, "회사 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.INDUSTRY_ID, required(after.industryId, "업종 ID가 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.ACTION, action)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_ACTIVE, beforeActive)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_ACTIVE, after.deletedAt == null)
                .set(COMPANY_INDUSTRY_HISTORY.BEFORE_PRIMARY, beforePrimary)
                .set(COMPANY_INDUSTRY_HISTORY.AFTER_PRIMARY, after.isPrimary == true)
                .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, required(after.version, "회사 업종 버전이 없습니다."))
                .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, USER_CONFIRMED)
                .set(COMPANY_INDUSTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("회사 업종 변경 이력을 저장할 수 없습니다.")
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val USER_CONFIRMED = "USER_CONFIRMED"
        const val VERIFIED = "VERIFIED"
        const val UNVERIFIED = "UNVERIFIED"
    }
}
