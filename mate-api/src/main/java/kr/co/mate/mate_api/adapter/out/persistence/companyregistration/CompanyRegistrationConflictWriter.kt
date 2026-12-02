package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseSummary
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 등록 transaction 안에서 검토 대상 회사를 잠그고 충돌 수명주기 결과를 저장한다. */
@Component
class CompanyRegistrationConflictWriter {
    /** identity가 가리키는 활성 미인증 회사를 잠가 등록 선택과 회사 변경 경쟁을 직렬화한다. */
    fun lockUnverifiedCompany(
        tx: DSLContext,
        companyId: Long,
        businessNumber: BusinessNumber,
    ): Boolean =
        tx
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.BUSINESS_NUMBER.eq(businessNumber.value))
            .and(COMPANIES.VERIFICATION_STATUS.eq("UNVERIFIED"))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    /**
     * 등록 transaction 안에서 충돌 case와 기존 구성원의 검토 기본안을 함께 저장한다.
     *
     * @param tx 회사 등록과 동일한 원자적 저장 범위를 사용하는 DB 연결
     * @param businessNumber 두 회사가 공유하는 검증된 사업자번호
     * @param type 같은 회사 구성원 검토인지, 서로 다른 회사 간 검토인지 구분
     * @param verifiedCompanyId 인증을 완료한 기준 회사 ID
     * @param sourceCompanyId 기존 구성원을 검토할 미인증 회사 ID
     * @param initiatedByAccountId 최초 인증을 수행한 계정 ID
     * @param initiatorMembershipId 최초 인증자의 기준 회사 소속 ID
     * @param decisionDueAt 교차 회사의 보호 기한이며, 같은 회사 구성원 검토에는 null
     * @param now 등록 transaction에서 공유하는 기준 시각
     * @return DB에 저장된 정밀도의 보호 기한을 포함한 case 요약. 같은 회사 구성원 검토의 기한은 null
     * @throws MateException case 저장 결과를 읽을 수 없는 경우
     */
    fun createCase(
        tx: DSLContext,
        businessNumber: BusinessNumber,
        type: CompanyMergeCaseType,
        verifiedCompanyId: Long,
        sourceCompanyId: Long,
        initiatedByAccountId: Long,
        initiatorMembershipId: Long,
        decisionDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): CompanyMergeCaseSummary {
        val record =
            tx
                .insertInto(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.BUSINESS_NUMBER, businessNumber.value)
                .set(COMPANY_MERGE_CASES.TYPE, type.name)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.REVIEW_PENDING.name)
                .set(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID, verifiedCompanyId)
                .set(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID, sourceCompanyId)
                .set(COMPANY_MERGE_CASES.INITIATED_BY_ACCOUNT_ID, initiatedByAccountId)
                .set(COMPANY_MERGE_CASES.INITIATOR_MEMBERSHIP_ID, initiatorMembershipId)
                .set(COMPANY_MERGE_CASES.REVISION, 1L)
                .set(COMPANY_MERGE_CASES.DECISION_DUE_AT, decisionDueAt)
                .set(
                    COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_ACCOUNT_ID,
                    initiatedByAccountId.takeIf { type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW },
                ).set(
                    COMPANY_MERGE_CASES.REVIEW_REQUESTED_BY_MEMBERSHIP_ID,
                    initiatorMembershipId.takeIf { type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW },
                ).set(
                    COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT,
                    now.takeIf { type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW },
                ).set(
                    COMPANY_MERGE_CASES.MANUAL_SETTINGS_DECISION,
                    if (type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW) {
                        CompanyMergeManualSettingsDecision.NOT_APPLICABLE.name
                    } else {
                        CompanyMergeManualSettingsDecision.PENDING.name
                    },
                ).set(COMPANY_MERGE_CASES.CREATED_AT, now)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .returning(
                    COMPANY_MERGE_CASES.ID,
                    COMPANY_MERGE_CASES.REVISION,
                    COMPANY_MERGE_CASES.DECISION_DUE_AT,
                ).fetchOne() ?: persistenceError("회사 충돌 검토를 시작할 수 없습니다.")
        val caseId = requireNotNull(record[COMPANY_MERGE_CASES.ID])
        createMemberDecisionDefaults(tx, caseId, verifiedCompanyId, sourceCompanyId, initiatorMembershipId, type, now)
        return CompanyMergeCaseSummary(
            caseId = caseId,
            type = type,
            status = CompanyMergeCaseStatus.REVIEW_PENDING,
            verifiedCompanyId = verifiedCompanyId,
            sourceCompanyId = sourceCompanyId,
            revision = requireNotNull(record[COMPANY_MERGE_CASES.REVISION]),
            decisionDueAt = record[COMPANY_MERGE_CASES.DECISION_DUE_AT],
        )
    }

    /** case가 시작되는 같은 transaction에서 기존 ACTIVE 구성원과 빠른 기본안을 고정한다. */
    private fun createMemberDecisionDefaults(
        tx: DSLContext,
        caseId: Long,
        verifiedCompanyId: Long,
        sourceCompanyId: Long,
        initiatorMembershipId: Long,
        type: CompanyMergeCaseType,
        now: OffsetDateTime,
    ) {
        val members =
            tx
                .select(
                    COMPANY_MEMBERSHIPS.ID,
                    COMPANY_MEMBERSHIPS.ACCOUNT_ID,
                    COMPANY_MEMBERSHIPS.POSITION_ID,
                    COMPANY_POSITIONS.TYPE,
                    COMPANY_POSITIONS.NAME,
                ).from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(sourceCompanyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(
                    if (type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW) {
                        COMPANY_MEMBERSHIPS.ID.ne(initiatorMembershipId)
                    } else {
                        DSL
                            .trueCondition()
                    },
                ).orderBy(COMPANY_MEMBERSHIPS.ID)
                .fetch()
        members.forEach { member ->
            val positionType = requireNotNull(member[COMPANY_POSITIONS.TYPE])
            val representative = positionType == CompanyPositionType.REPRESENTATIVE.name
            tx
                .insertInto(COMPANY_MERGE_MEMBER_DECISIONS)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID, caseId)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.VERIFIED_COMPANY_ID, verifiedCompanyId)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_COMPANY_ID, sourceCompanyId)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID, member[COMPANY_MEMBERSHIPS.ID])
                .set(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID, member[COMPANY_MEMBERSHIPS.ACCOUNT_ID])
                .set(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_ID, member[COMPANY_MEMBERSHIPS.POSITION_ID])
                .set(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_TYPE, positionType)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_NAME, member[COMPANY_POSITIONS.NAME])
                .set(COMPANY_MERGE_MEMBER_DECISIONS.TARGET_REPRESENTATIVE, if (representative) null else false)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.TARGET_POSITION_NAME, if (representative) null else member[COMPANY_POSITIONS.NAME])
                .set(
                    COMPANY_MERGE_MEMBER_DECISIONS.PERMISSION_PRESET,
                    if (representative) null else CompanyPermissionPreset.VIEWER.name,
                ).set(COMPANY_MERGE_MEMBER_DECISIONS.CREATED_AT, now)
                .set(COMPANY_MERGE_MEMBER_DECISIONS.UPDATED_AT, now)
                .execute()
        }
    }

    /** 멱등 재요청이 최초 등록과 같은 충돌 결과를 반환하도록 저장된 case를 읽는다. */
    fun loadCase(
        tx: DSLContext,
        caseId: Long,
    ): CompanyMergeCaseSummary {
        val record =
            tx
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(caseId))
                .fetchOne() ?: persistenceError("등록 결과의 회사 충돌 검토를 찾을 수 없습니다.")
        return CompanyMergeCaseSummary(
            caseId = requireNotNull(record.id),
            type = enumValueOf(requireNotNull(record.type)),
            status = enumValueOf(requireNotNull(record.status)),
            verifiedCompanyId = requireNotNull(record.verifiedCompanyId),
            sourceCompanyId = requireNotNull(record.sourceCompanyId),
            revision = requireNotNull(record.revision),
            decisionDueAt = record.decisionDueAt,
        )
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
