package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageQuery
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_DISPUTE_DECISIONS
import org.jooq.Condition
import org.jooq.Field
import org.jooq.SortField
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 운영 대기열과 완료 이력의 SQL 조건·기준 시각·안정 정렬만 구성한다. */
@Component
internal class CompanyRegistrationDisputeListQuerySpecFactory {
    /**
     * 실제 개시된 검토의 지연과 접수된 이의제기만 선택하여 제안 응답 대기를 제외한다.
     * @param query 조회 기준 시각과 선택적인 운영 심사 사유
     * @return 목록 content/count가 함께 사용할 현재 심사 대상 조건
     */
    fun actionRequiredCondition(query: CompanyRegistrationDisputePageQuery): Condition {
        val appeal =
            COMPANY_MERGE_CASES.TYPE
                .eq(CompanyMergeCaseType.CROSS_COMPANY.name)
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.APPEAL_SUBMITTED.name))
        val overdue =
            COMPANY_MERGE_CASES.TYPE
                .eq(CompanyMergeCaseType.CROSS_COMPANY.name)
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .and(COMPANY_MERGE_CASES.REVIEW_OPENED_AT.isNotNull.or(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT.isNotNull))
                .and(
                    COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN
                        .ne(
                            "SOURCE_REQUEST",
                        ).or(
                            COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN.isNull,
                        ).or(COMPANY_MERGE_CASES.REQUEST_ROUND_STATE.ne("WITHDRAWN"))
                        .or(COMPANY_MERGE_CASES.REQUEST_ROUND_STATE.isNull),
                ).and(COMPANY_MERGE_CASES.DECISION_DUE_AT.le(query.asOf))
        return when (query.reviewReason) {
            CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED -> appeal
            CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE -> overdue
            null -> appeal.or(overdue)
        }
    }

    /** 이의제기는 접수 시각, 응답 지연은 마감 시각을 대기 시작 시각으로 사용한다. */
    fun actionRequiredAt(): Field<OffsetDateTime?> =
        DSL
            .`when`(
                COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.APPEAL_SUBMITTED.name),
                COMPANY_MERGE_CASES.APPEAL_SUBMITTED_AT,
            ).otherwise(COMPANY_MERGE_CASES.DECISION_DUE_AT)

    /** 오래 기다린 사건 우선, 같은 시각이면 case ID 오름차순으로 안정화한다. */
    fun actionRequiredOrder(): List<SortField<*>> = listOf(actionRequiredAt().asc(), COMPANY_MERGE_CASES.ID.asc())

    /** 최신 판정이 KEEP 또는 CANCEL이고 case 상태도 그 종결 결과와 일치할 때만 완료로 분류한다. */
    fun completedCondition(query: CompanyRegistrationDisputePageQuery): Condition {
        val decisions = COMPANY_REGISTRATION_DISPUTE_DECISIONS
        val newer = COMPANY_REGISTRATION_DISPUTE_DECISIONS.`as`("newer_dispute_decision")
        val latest =
            DSL.notExists(
                DSL
                    .selectOne()
                    .from(newer)
                    .where(newer.CASE_ID.eq(decisions.CASE_ID))
                    .and(
                        newer.DECIDED_AT
                            .gt(decisions.DECIDED_AT)
                            .or(
                                newer.DECIDED_AT
                                    .eq(decisions.DECIDED_AT)
                                    .and(newer.ID.gt(decisions.ID)),
                            ),
                    ),
            )
        val matchingTerminalState =
            decisions.DECISION
                .eq(CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY.name)
                .and(
                    COMPANY_MERGE_CASES.STATUS.`in`(
                        CompanyMergeCaseStatus.CLEANUP_PENDING.name,
                        CompanyMergeCaseStatus.CLEANUP_COMPLETED.name,
                    ),
                ).or(
                    decisions.DECISION
                        .eq(CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE.name)
                        .and(COMPANY_MERGE_CASES.STATUS.eq(VERIFICATION_CANCELLED_STATUS)),
                )
        val reason = query.reviewReason?.let { decisions.REVIEW_REASON.eq(it.name) } ?: DSL.noCondition()
        return decisions.CASE_ID
            .eq(COMPANY_MERGE_CASES.ID)
            .and(latest)
            .and(matchingTerminalState)
            .and(reason)
    }

    /** 최근 판정 우선, 같은 시각이면 case ID 오름차순으로 안정화한다. */
    fun completedOrder(): List<SortField<*>> =
        listOf(
            COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECIDED_AT.desc(),
            COMPANY_MERGE_CASES.ID.asc(),
        )

    private companion object {
        const val VERIFICATION_CANCELLED_STATUS = "VERIFICATION_CANCELLED"
    }
}
