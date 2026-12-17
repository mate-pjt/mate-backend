package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.SignupBusinessStatusCheck
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSource
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSourceQueryPort
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 미인증 등록의 지역 계산에 필요한 정상 확인 주소만 별도 transaction 밖에서 읽는다. */
@Repository
class UnverifiedCompanyRegionSourceQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : UnverifiedCompanyRegionSourceQueryPort {
    /** 본인 연결의 가입 보강 결과를 읽어 나라장터 기본정보가 없어도 폐업을 구분한다. */
    override fun find(
        accountId: Long,
        connectionId: UUID,
    ): UnverifiedCompanyRegionSource? =
        dsl
            .select(
                ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS,
                ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT,
                ACCOUNT_BUSINESS_CONNECTIONS.STATUS,
                COMPANY_PROFILE_ENRICHMENT_RUNS.ID,
                COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS,
                COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER,
                COMPANY_PROFILE_ENRICHMENT_RUNS.NTS_BUSINESS_STATUS,
            ).from(ACCOUNT_BUSINESS_CONNECTIONS)
            .join(COMPANY_PROFILE_ENRICHMENT_RUNS)
            .on(COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID.eq(ACCOUNT_BUSINESS_CONNECTIONS.ID))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.REQUESTED_BY_ACCOUNT_ID.eq(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER.eq(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq(CompanyProfileEnrichmentTriggerType.SIGNUP.name))
            .leftJoin(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES)
            .on(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID.eq(ACCOUNT_BUSINESS_CONNECTIONS.ID))
            .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
            .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
            .and(
                ACCOUNT_BUSINESS_CONNECTIONS.STATUS.`in`(
                    AccountBusinessConnectionStatus.ACTIVE.name,
                    AccountBusinessConnectionStatus.CLAIMED.name,
                ),
            ).and(ACCOUNT_BUSINESS_CONNECTIONS.SOURCE.eq(AccountBusinessConnectionSource.NUMBER_ONLY.name))
            .and(
                ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.LOOKUP_STATUS
                    .eq(REGISTERED_LOOKUP_STATUS)
                    .or(COMPANY_PROFILE_ENRICHMENT_RUNS.NTS_BUSINESS_STATUS.eq(NtsBusinessStatus.CLOSED.name)),
            ).fetchOne { record ->
                val status = record[COMPANY_PROFILE_ENRICHMENT_RUNS.NTS_BUSINESS_STATUS]
                // 미확인 연결은 조회 직후 수집이 끝나더라도 국세청 재조회를 건너뛰고 등록되지 않게 한다.
                val needsCheck =
                    status == null &&
                        record[ACCOUNT_BUSINESS_CONNECTIONS.STATUS] == AccountBusinessConnectionStatus.ACTIVE.name
                if (needsCheck && record[COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS] != CompanyProfileEnrichmentRunStatus.COMPLETED.name) {
                    return@fetchOne null
                }
                UnverifiedCompanyRegionSource(
                    baseAddress = record[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS],
                    observedAt = record[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT],
                    businessClosed = status == NtsBusinessStatus.CLOSED.name,
                    statusCheck =
                        if (needsCheck) {
                            SignupBusinessStatusCheck(
                                accountId,
                                connectionId,
                                requireNotNull(record[COMPANY_PROFILE_ENRICHMENT_RUNS.ID]),
                                requireNotNull(record[COMPANY_PROFILE_ENRICHMENT_RUNS.BUSINESS_NUMBER]).trim(),
                            )
                        } else {
                            null
                        },
                )
            }

    private companion object {
        const val REGISTERED_LOOKUP_STATUS = "REGISTERED"
    }
}
