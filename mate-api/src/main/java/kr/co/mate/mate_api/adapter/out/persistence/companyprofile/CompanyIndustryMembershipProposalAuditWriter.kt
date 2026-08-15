package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipAcceptPreparation
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROVENANCES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** NARA membership ACCEPT의 history와 resolved observation provenance만 기록한다. */
@Component
class CompanyIndustryMembershipProposalAuditWriter(
    private val dsl: DSLContext,
) {
    /** ADD history와 필수 source observation provenance를 함께 append한다. */
    fun appendAdd(
        value: CompanyIndustryMembershipAcceptPreparation.Ready,
        membershipId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        insertHistory(value, membershipId, accountId, now, remove = false)
        dsl
            .insertInto(COMPANY_INDUSTRY_PROVENANCES)
            .set(COMPANY_INDUSTRY_PROVENANCES.COMPANY_INDUSTRY_ID, membershipId)
            .set(COMPANY_INDUSTRY_PROVENANCES.COMPANY_ID, value.companyId)
            .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_RUN_ID, value.sourceRunId)
            .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_STEP_ID, value.sourceStepId)
            .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_OBSERVATION_ID, required(value.sourceObservationId))
            .set(COMPANY_INDUSTRY_PROVENANCES.OBSERVED_AT, required(value.observedAt))
            .set(COMPANY_INDUSTRY_PROVENANCES.CREATED_AT, now)
            .execute()
    }

    /** REMOVE history를 쓰기 전에 기존 open history를 decision 시각에 닫는다. */
    fun closeHistory(
        membershipId: Long,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_INDUSTRY_HISTORY)
                .set(COMPANY_INDUSTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID.eq(membershipId))
                .and(COMPANY_INDUSTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (updated != 1) persistenceError()
    }

    /** observation이 없는 full-source absence를 REMOVE history로 append한다. */
    fun appendRemove(
        value: CompanyIndustryMembershipAcceptPreparation.Ready,
        membershipId: Long,
        accountId: Long,
        now: OffsetDateTime,
    ) {
        insertHistory(value, membershipId, accountId, now, remove = true)
    }

    private fun insertHistory(
        value: CompanyIndustryMembershipAcceptPreparation.Ready,
        membershipId: Long,
        accountId: Long,
        now: OffsetDateTime,
        remove: Boolean,
    ) {
        dsl
            .insertInto(COMPANY_INDUSTRY_HISTORY)
            .set(COMPANY_INDUSTRY_HISTORY.COMPANY_INDUSTRY_ID, membershipId)
            .set(COMPANY_INDUSTRY_HISTORY.COMPANY_ID, value.companyId)
            .set(COMPANY_INDUSTRY_HISTORY.INDUSTRY_ID, value.industryId)
            .set(COMPANY_INDUSTRY_HISTORY.ACTION, value.action.name)
            .set(COMPANY_INDUSTRY_HISTORY.BEFORE_ACTIVE, remove)
            .set(COMPANY_INDUSTRY_HISTORY.AFTER_ACTIVE, !remove)
            .set(COMPANY_INDUSTRY_HISTORY.BEFORE_PRIMARY, if (remove) value.beforePrimary else false)
            .set(COMPANY_INDUSTRY_HISTORY.AFTER_PRIMARY, false)
            .set(COMPANY_INDUSTRY_HISTORY.RESULTING_VERSION, value.resultingVersion)
            .set(COMPANY_INDUSTRY_HISTORY.VALUE_SOURCE, ACCEPTED_EXTERNAL)
            .set(COMPANY_INDUSTRY_HISTORY.SOURCE_RUN_ID, value.sourceRunId)
            .set(COMPANY_INDUSTRY_HISTORY.SOURCE_STEP_ID, value.sourceStepId)
            .set(COMPANY_INDUSTRY_HISTORY.SOURCE_OBSERVATION_ID, value.sourceObservationId)
            .set(COMPANY_INDUSTRY_HISTORY.CONFIRMED_BY_ACCOUNT_ID, accountId)
            .set(COMPANY_INDUSTRY_HISTORY.VALID_FROM, now)
            .set(COMPANY_INDUSTRY_HISTORY.CREATED_AT, now)
            .execute()
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "industry membership proposal audit 상태가 올바르지 않습니다.")

    private companion object {
        const val ACCEPTED_EXTERNAL = "ADMIN_ACCEPTED_EXTERNAL"
    }
}
