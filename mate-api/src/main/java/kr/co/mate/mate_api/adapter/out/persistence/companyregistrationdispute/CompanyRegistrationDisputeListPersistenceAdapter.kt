package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListItemReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageQuery
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageReadModel
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewPolicy
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_DISPUTE_DECISIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 연락, 문서, 구성원 정보를 제외하고 운영 심사 목록에 필요한 값만 조회한다. */
@Repository
internal class CompanyRegistrationDisputeListPersistenceAdapter(
    private val dsl: DSLContext,
    private val specs: CompanyRegistrationDisputeListQuerySpecFactory,
) : CompanyRegistrationDisputeListQueryPort {
    private val reviewPolicy = CompanyRegistrationDisputeReviewPolicy()
    private val verifiedCompany = COMPANIES.`as`("verified_dispute_company")
    private val sourceCompany = COMPANIES.`as`("source_dispute_company")

    /** scope에 따라 현재 처리 대기열 또는 종결 판정 목록을 조회한다. */
    override fun findPage(query: CompanyRegistrationDisputePageQuery): CompanyRegistrationDisputePageReadModel =
        when (query.scope) {
            CompanyRegistrationDisputeListScope.ACTION_REQUIRED -> findActionRequiredPage(query)
            CompanyRegistrationDisputeListScope.COMPLETED -> findCompletedPage(query)
        }

    /** 두 처리 사유에 같은 필터와 기준 시각을 적용해 오래된 사건부터 page로 읽는다. */
    private fun findActionRequiredPage(query: CompanyRegistrationDisputePageQuery): CompanyRegistrationDisputePageReadModel {
        val condition = specs.actionRequiredCondition(query)
        val total = countCases(condition)
        val items =
            actionSelect()
                .where(condition)
                .orderBy(specs.actionRequiredOrder())
                .limit(query.size)
                .offset(query.offset)
                .fetch()
                .map { record -> record.toActionRequiredReadModel(query) }
        return CompanyRegistrationDisputePageReadModel(items, query.page, query.size, total)
    }

    /** case별 최신 판정이 실제 종결 상태와 일치하는 사건만 완료 목록으로 읽는다. */
    private fun findCompletedPage(query: CompanyRegistrationDisputePageQuery): CompanyRegistrationDisputePageReadModel {
        val condition = specs.completedCondition(query)
        val total =
            dsl
                .selectCount()
                .from(COMPANY_MERGE_CASES)
                .join(COMPANY_REGISTRATION_DISPUTE_DECISIONS)
                .on(COMPANY_REGISTRATION_DISPUTE_DECISIONS.CASE_ID.eq(COMPANY_MERGE_CASES.ID))
                .where(condition)
                .fetchOne(0, Long::class.java) ?: consistencyError("완료 심사 건수를 읽을 수 없습니다.")
        val items =
            completedSelect()
                .where(condition)
                .orderBy(specs.completedOrder())
                .limit(query.size)
                .offset(query.offset)
                .fetch()
                .map { record -> record.toCompletedReadModel() }
        return CompanyRegistrationDisputePageReadModel(items, query.page, query.size, total)
    }

    private fun countCases(condition: Condition): Long =
        dsl
            .selectCount()
            .from(COMPANY_MERGE_CASES)
            .where(condition)
            .fetchOne(0, Long::class.java) ?: consistencyError("처리 필요 심사 건수를 읽을 수 없습니다.")

    /** 대기열 판정에 실제 신청과 별도 개시를 모두 제공하며 회사 상세는 공개 이름으로 제한한다. */
    private fun actionSelect() =
        dsl
            .select(
                COMPANY_MERGE_CASES.ID,
                COMPANY_MERGE_CASES.TYPE,
                COMPANY_MERGE_CASES.STATUS,
                COMPANY_MERGE_CASES.BUSINESS_NUMBER,
                COMPANY_MERGE_CASES.REVISION,
                COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT,
                COMPANY_MERGE_CASES.REVIEW_OPENED_AT,
                COMPANY_MERGE_CASES.DECISION_DUE_AT,
                COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT,
                verifiedCompany.ID,
                verifiedCompany.COMPANY_NAME,
                sourceCompany.ID,
                sourceCompany.COMPANY_NAME,
            ).from(COMPANY_MERGE_CASES)
            .join(verifiedCompany)
            .on(verifiedCompany.ID.eq(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID))
            .join(sourceCompany)
            .on(sourceCompany.ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID))

    /** 완료 판정 이력을 현재 case 사실과 결합하되 실제 신청 시각을 별도 개시로 덮어쓰지 않는다. */
    private fun completedSelect() =
        dsl
            .select(
                COMPANY_MERGE_CASES.ID,
                COMPANY_MERGE_CASES.TYPE,
                COMPANY_MERGE_CASES.STATUS,
                COMPANY_MERGE_CASES.BUSINESS_NUMBER,
                COMPANY_MERGE_CASES.REVISION,
                COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT,
                COMPANY_MERGE_CASES.REVIEW_OPENED_AT,
                COMPANY_MERGE_CASES.DECISION_DUE_AT,
                COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT,
                verifiedCompany.ID,
                verifiedCompany.COMPANY_NAME,
                sourceCompany.ID,
                sourceCompany.COMPANY_NAME,
                COMPANY_REGISTRATION_DISPUTE_DECISIONS.REVIEW_REASON,
                COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECISION,
                COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECIDED_AT,
            ).from(COMPANY_MERGE_CASES)
            .join(verifiedCompany)
            .on(verifiedCompany.ID.eq(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID))
            .join(sourceCompany)
            .on(sourceCompany.ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID))
            .join(COMPANY_REGISTRATION_DISPUTE_DECISIONS)
            .on(COMPANY_REGISTRATION_DISPUTE_DECISIONS.CASE_ID.eq(COMPANY_MERGE_CASES.ID))

    /** 조회 후보를 심사 규칙으로 다시 확인해 처리 사유와 기준 시각을 채운다. */
    private fun Record.toActionRequiredReadModel(query: CompanyRegistrationDisputePageQuery): CompanyRegistrationDisputeListItemReadModel {
        val requirement =
            reviewPolicy.actionRequired(
                enumValueOf(requireNotNull(get(COMPANY_MERGE_CASES.TYPE))),
                enumValueOf(requireNotNull(get(COMPANY_MERGE_CASES.STATUS))),
                get(COMPANY_MERGE_CASES.REVIEW_OPENED_AT) ?: get(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT),
                get(COMPANY_MERGE_CASES.DECISION_DUE_AT),
                get(COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT),
                query.asOf,
            ) ?: consistencyError("운영 대기열 행에서 심사 사유를 계산할 수 없습니다.")
        return commonReadModel(
            reviewReason = requirement.reason,
            actionRequiredAt = requirement.actionRequiredAt,
            latestDecision = null,
            decidedAt = null,
        )
    }

    /** 최신 종결 판정을 완료 목록 항목으로 변환한다. */
    private fun Record.toCompletedReadModel(): CompanyRegistrationDisputeListItemReadModel =
        commonReadModel(
            reviewReason =
                CompanyRegistrationDisputeReviewReason.valueOf(
                    requireNotNull(get(COMPANY_REGISTRATION_DISPUTE_DECISIONS.REVIEW_REASON)),
                ),
            actionRequiredAt = null,
            latestDecision =
                CompanyRegistrationDisputeDecision.valueOf(
                    requireNotNull(get(COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECISION)),
                ),
            decidedAt = requireNotNull(get(COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECIDED_AT)),
        )

    /** 처리 목록과 완료 목록에 공통인 사건과 양쪽 회사 식별 정보를 묶는다. */
    private fun Record.commonReadModel(
        reviewReason: CompanyRegistrationDisputeReviewReason,
        actionRequiredAt: OffsetDateTime?,
        latestDecision: CompanyRegistrationDisputeDecision?,
        decidedAt: OffsetDateTime?,
    ): CompanyRegistrationDisputeListItemReadModel =
        CompanyRegistrationDisputeListItemReadModel(
            caseId = requireNotNull(get(COMPANY_MERGE_CASES.ID)),
            reviewReason = reviewReason,
            caseStatus = enumValueOf(requireNotNull(get(COMPANY_MERGE_CASES.STATUS))),
            businessNumber = requireNotNull(get(COMPANY_MERGE_CASES.BUSINESS_NUMBER)).trim(),
            verifiedCompanyId = requireNotNull(get(verifiedCompany.ID)),
            verifiedCompanyName = requireNotNull(get(verifiedCompany.COMPANY_NAME)),
            sourceCompanyId = requireNotNull(get(sourceCompany.ID)),
            sourceCompanyName = requireNotNull(get(sourceCompany.COMPANY_NAME)),
            revision = requireNotNull(get(COMPANY_MERGE_CASES.REVISION)),
            actionRequiredAt = actionRequiredAt,
            latestDecision = latestDecision,
            decidedAt = decidedAt,
        )

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
