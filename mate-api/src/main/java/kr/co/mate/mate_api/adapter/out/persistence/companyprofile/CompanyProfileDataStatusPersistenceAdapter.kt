package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileDataStatusReadPort
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 최근 수집(가입·재조회) 단계 상태와 결정 대기 제안 종류를 읽는 jOOQ query adapter다. */
@Repository
class CompanyProfileDataStatusPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileDataStatusReadPort {
    /**
     * 가입 수집 run은 회사가 아니라 가입 연결에 묶여 있으므로 등록 요청 기록으로 회사와 잇는다.
     * - 미인증 등록: 등록 요청에 남은 연결 ID.
     * - 인증 등록: 등록한 계정이 같은 사업자번호로 등록에 쓴(CLAIMED) 연결.
     * 사업자번호가 정정된 회사에서 예전 번호로 수집한 run(가입·재조회 모두)은 지금 자료와 무관하므로 run의 번호가 회사 번호와 같을 때만 쓴다.
     * 같은 시각에 만들어진 run이 있어도 결과가 흔들리지 않도록 id를 두 번째 정렬 기준으로 쓴다.
     */
    override fun findLatestCollectionStepStatuses(
        companyId: Long,
    ): Map<CompanyProfileEnrichmentStepType, CompanyProfileEnrichmentStepStatus> =
        dsl
            .resultQuery(
                """
                SELECT step.step_type, step.status
                FROM company_profile_enrichment_steps step
                WHERE step.run_id = (
                    SELECT run.id
                    FROM company_profile_enrichment_runs run
                    JOIN companies company ON company.id = ?
                    WHERE run.status <> 'CANCELLED'
                      AND run.business_number = company.business_number
                      AND (
                          (run.trigger_type = 'ADMIN_REFRESH' AND run.company_id = company.id)
                          OR (
                              run.trigger_type = 'SIGNUP'
                              AND run.account_business_connection_id IN (
                                  SELECT unverified.connection_id
                                  FROM unverified_company_registration_requests unverified
                                  WHERE unverified.company_id = company.id
                                  UNION ALL
                                  SELECT connection.id
                                  FROM company_registration_requests verified
                                  JOIN account_business_connections connection
                                    ON connection.account_id = verified.account_id
                                   AND connection.business_number = verified.business_number
                                   AND connection.status = 'CLAIMED'
                                  WHERE verified.company_id = company.id
                              )
                          )
                      )
                    ORDER BY run.created_at DESC, run.id DESC
                    LIMIT 1
                )
                """.trimIndent(),
                companyId,
            ).fetch()
            .associate { record ->
                enumValue<CompanyProfileEnrichmentStepType>(record.get("step_type", String::class.java), "보강 step 종류가 올바르지 않습니다.") to
                    enumValue<CompanyProfileEnrichmentStepStatus>(record.get("status", String::class.java), "보강 step 상태가 올바르지 않습니다.")
            }

    override fun findPendingProposalFieldTypes(companyId: Long): Set<CompanyProfileProposalFieldType> =
        dsl
            .resultQuery(
                """
                SELECT DISTINCT item.field_type
                FROM company_profile_change_proposal_items item
                JOIN company_profile_change_proposals proposal
                  ON proposal.id = item.proposal_id
                 AND proposal.company_id = item.company_id
                WHERE item.company_id = ?
                  AND item.status = 'PENDING'
                  AND proposal.status IN ('PENDING', 'PARTIALLY_DECIDED')
                """.trimIndent(),
                companyId,
            ).fetch()
            .map { enumValue<CompanyProfileProposalFieldType>(it.get("field_type", String::class.java), "제안 항목 종류가 올바르지 않습니다.") }
            .toSet()

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(requireNotNull(value)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
