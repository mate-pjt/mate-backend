package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 한 거래 안에서 미인증 회사의 사업자번호 연결만 새 번호로 옮긴다. */
@Component
class CompanyBusinessNumberCorrectionWriter {
    fun correct(
        tx: DSLContext,
        companyId: Long,
        oldBusinessNumber: BusinessNumber,
        targetBusinessNumber: BusinessNumber,
        correctedAt: OffsetDateTime,
    ): CompanyBusinessNumberCorrectionWriteOutcome {
        require(oldBusinessNumber != targetBusinessNumber) { "기존 사업자번호와 정정할 사업자번호가 같습니다." }

        // 두 번호 잠금 → 현재 소유 확인 → 기존 연결 해제 → 같은 회사 번호 이동
        val targetExisted = identityExists(tx, targetBusinessNumber)
        val identities =
            if (targetExisted) {
                lockIdentities(tx, listOf(oldBusinessNumber, targetBusinessNumber))
            } else {
                lockIdentities(tx, listOf(oldBusinessNumber))
            }
        val oldIdentity =
            identities[oldBusinessNumber.value]
                ?: return CompanyBusinessNumberCorrectionWriteOutcome.OldIdentityOwnershipChanged
        identities[targetBusinessNumber.value]?.conflictOutcome()?.let { return it }

        val company =
            tx
                .select(COMPANIES.ID, COMPANIES.BUSINESS_NUMBER, COMPANIES.VERIFICATION_STATUS)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
                ?: return CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged
        if (
            company[COMPANIES.BUSINESS_NUMBER] != oldBusinessNumber.value ||
            company[COMPANIES.VERIFICATION_STATUS] != UNVERIFIED
        ) {
            return CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged
        }
        if (oldIdentity.status != UNVERIFIED || oldIdentity.unverifiedCompanyId != companyId) {
            return CompanyBusinessNumberCorrectionWriteOutcome.OldIdentityOwnershipChanged
        }
        // 예비 확인 후 인증과 근거 삭제가 모두 끝난 경우까지 회사 잠금 아래에서 다시 확인한다.
        if (tx.hasRegistrationHistory(companyId)) {
            return CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged
        }
        if (hasMergeHistory(tx, companyId)) {
            return CompanyBusinessNumberCorrectionWriteOutcome.MergeHistoryExists
        }

        if (!targetExisted) {
            val inserted = prepareTargetIdentity(tx, targetBusinessNumber, correctedAt)
            val targetIdentity =
                lockIdentities(tx, listOf(targetBusinessNumber))[targetBusinessNumber.value]
                    ?: persistenceError("정정할 사업자 식별정보를 잠글 수 없습니다.")
            targetIdentity.conflictOutcome()?.let { outcome ->
                if (inserted) persistenceError("새로 만든 사업자 식별정보의 상태가 바뀌었습니다.")
                return outcome
            }
        }

        val detached =
            tx
                .update(BUSINESS_IDENTITIES)
                .set(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID, null as Long?)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, correctedAt)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(oldBusinessNumber.value))
                .and(BUSINESS_IDENTITIES.STATUS.eq(UNVERIFIED))
                .and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(companyId))
                .execute()
        if (detached != 1) persistenceError("기존 사업자번호 연결을 해제할 수 없습니다.")

        val moved =
            tx
                .update(COMPANIES)
                .set(COMPANIES.BUSINESS_NUMBER, targetBusinessNumber.value)
                .set(COMPANIES.UPDATED_AT, correctedAt)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.BUSINESS_NUMBER.eq(oldBusinessNumber.value))
                .and(COMPANIES.VERIFICATION_STATUS.eq(UNVERIFIED))
                .and(COMPANIES.DELETED_AT.isNull)
                .execute()
        if (moved != 1) persistenceError("회사의 사업자번호를 옮길 수 없습니다.")

        val attached =
            tx
                .update(BUSINESS_IDENTITIES)
                .set(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID, companyId)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, correctedAt)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(targetBusinessNumber.value))
                .and(BUSINESS_IDENTITIES.STATUS.eq(UNVERIFIED))
                .and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.isNull)
                .execute()
        if (attached != 1) persistenceError("정정한 사업자번호를 회사에 연결할 수 없습니다.")

        return CompanyBusinessNumberCorrectionWriteOutcome.Corrected
    }

    private fun prepareTargetIdentity(
        tx: DSLContext,
        businessNumber: BusinessNumber,
        createdAt: OffsetDateTime,
    ): Boolean =
        tx
            .insertInto(BUSINESS_IDENTITIES)
            .set(BUSINESS_IDENTITIES.BUSINESS_NUMBER, businessNumber.value)
            .set(BUSINESS_IDENTITIES.STATUS, UNVERIFIED)
            .set(BUSINESS_IDENTITIES.CREATED_AT, createdAt)
            .set(BUSINESS_IDENTITIES.UPDATED_AT, createdAt)
            .onConflict(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
            .doNothing()
            .execute() == 1

    private fun identityExists(
        tx: DSLContext,
        businessNumber: BusinessNumber,
    ): Boolean =
        tx.fetchExists(
            tx
                .selectOne()
                .from(BUSINESS_IDENTITIES)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber.value)),
        )

    private fun lockIdentities(
        tx: DSLContext,
        businessNumbers: List<BusinessNumber>,
    ): Map<String, LockedBusinessIdentity> =
        tx
            .select(
                BUSINESS_IDENTITIES.BUSINESS_NUMBER,
                BUSINESS_IDENTITIES.STATUS,
                BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID,
            ).from(BUSINESS_IDENTITIES)
            .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.`in`(businessNumbers.map(BusinessNumber::value)))
            .orderBy(BUSINESS_IDENTITIES.BUSINESS_NUMBER.asc())
            .forUpdate()
            .fetch()
            .associate { record ->
                val businessNumber = requireNotNull(record[BUSINESS_IDENTITIES.BUSINESS_NUMBER]).trim()
                businessNumber to
                    LockedBusinessIdentity(
                        status = requireNotNull(record[BUSINESS_IDENTITIES.STATUS]),
                        unverifiedCompanyId = record[BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID],
                    )
            }

    private fun LockedBusinessIdentity.conflictOutcome(): CompanyBusinessNumberCorrectionWriteOutcome? =
        when {
            status == VERIFIED -> CompanyBusinessNumberCorrectionWriteOutcome.TargetAlreadyVerified
            unverifiedCompanyId != null ->
                CompanyBusinessNumberCorrectionWriteOutcome.TargetOwnedByAnotherUnverifiedCompany
            status == UNVERIFIED -> null
            else -> persistenceError("정정할 사업자 식별정보의 상태를 확인할 수 없습니다.")
        }

    private fun hasMergeHistory(
        tx: DSLContext,
        companyId: Long,
    ): Boolean =
        tx.fetchExists(
            tx
                .selectOne()
                .from(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(companyId))
                .or(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID.eq(companyId)),
        )

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class LockedBusinessIdentity(
        val status: String,
        val unverifiedCompanyId: Long?,
    )

    private companion object {
        const val UNVERIFIED = "UNVERIFIED"
        const val VERIFIED = "VERIFIED"
    }
}

sealed interface CompanyBusinessNumberCorrectionWriteOutcome {
    data object Corrected : CompanyBusinessNumberCorrectionWriteOutcome

    data object OldIdentityOwnershipChanged : CompanyBusinessNumberCorrectionWriteOutcome

    data object TargetAlreadyVerified : CompanyBusinessNumberCorrectionWriteOutcome

    data object TargetOwnedByAnotherUnverifiedCompany : CompanyBusinessNumberCorrectionWriteOutcome

    data object CompanyStateChanged : CompanyBusinessNumberCorrectionWriteOutcome

    data object MergeHistoryExists : CompanyBusinessNumberCorrectionWriteOutcome
}
