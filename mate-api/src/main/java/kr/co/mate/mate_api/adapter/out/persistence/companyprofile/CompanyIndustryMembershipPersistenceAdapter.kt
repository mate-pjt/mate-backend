package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipPersistencePort
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryMembershipCurrent
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryMembershipProvenanceMatch
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROVENANCES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** company_industries current read와 same-value observation provenance만 저장하는 adapter다. */
@Repository
class CompanyIndustryMembershipPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyIndustryMembershipPersistencePort {
    override fun findActiveForUpdate(companyId: Long): List<CompanyIndustryMembershipCurrent> {
        val rows =
            dsl
                .select(
                    COMPANY_INDUSTRIES.ID,
                    COMPANY_INDUSTRIES.INDUSTRY_ID,
                    COMPANY_INDUSTRIES.IS_PRIMARY,
                    COMPANY_INDUSTRIES.VALUE_SOURCE,
                    COMPANY_INDUSTRIES.VERSION,
                ).from(COMPANY_INDUSTRIES)
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .orderBy(COMPANY_INDUSTRIES.ID)
                .limit(MAX_MEMBERSHIPS + 1)
                .forUpdate()
                .fetch(::toCurrent)
        if (rows.size > MAX_MEMBERSHIPS) persistenceError("회사 active 업종 허용 건수를 초과했습니다.")
        return rows
    }

    override fun addProvenances(
        companyId: Long,
        matches: List<CompanyIndustryMembershipProvenanceMatch>,
        now: OffsetDateTime,
    ) {
        matches.forEach { match ->
            val observation = match.observation
            val inserted =
                dsl
                    .insertInto(COMPANY_INDUSTRY_PROVENANCES)
                    .set(COMPANY_INDUSTRY_PROVENANCES.COMPANY_INDUSTRY_ID, match.membership.id)
                    .set(COMPANY_INDUSTRY_PROVENANCES.COMPANY_ID, companyId)
                    .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_RUN_ID, observation.runId)
                    .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_STEP_ID, observation.stepId)
                    .set(COMPANY_INDUSTRY_PROVENANCES.SOURCE_OBSERVATION_ID, observation.id)
                    .set(COMPANY_INDUSTRY_PROVENANCES.OBSERVED_AT, observation.observedAt)
                    .set(COMPANY_INDUSTRY_PROVENANCES.CREATED_AT, now)
                    .onConflict(COMPANY_INDUSTRY_PROVENANCES.SOURCE_OBSERVATION_ID)
                    .doNothing()
                    .execute()
            if (inserted !in 0..1) persistenceError("회사 업종 provenance를 저장할 수 없습니다.")
        }
    }

    private fun toCurrent(record: Record): CompanyIndustryMembershipCurrent =
        CompanyIndustryMembershipCurrent(
            id = required(record[COMPANY_INDUSTRIES.ID], "회사 업종 ID가 없습니다."),
            industryId = required(record[COMPANY_INDUSTRIES.INDUSTRY_ID], "회사 업종 master ID가 없습니다."),
            isPrimary = required(record[COMPANY_INDUSTRIES.IS_PRIMARY], "회사 업종 primary 여부가 없습니다."),
            valueSource = enumValue(record[COMPANY_INDUSTRIES.VALUE_SOURCE], "회사 업종 출처가 올바르지 않습니다."),
            version = required(record[COMPANY_INDUSTRIES.VERSION], "회사 업종 version이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_MEMBERSHIPS = 2000
    }
}
