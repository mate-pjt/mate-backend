package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSource
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSourceQueryPort
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 미인증 등록의 지역 계산에 필요한 정상 확인 주소만 별도 transaction 밖에서 읽는다. */
@Repository
class UnverifiedCompanyRegionSourceQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : UnverifiedCompanyRegionSourceQueryPort {
    /** 사용자 소유 번호 연결이 등록 전이거나 완료된 상태이고 REGISTERED 기본정보가 있을 때만 원본을 반환한다. */
    override fun find(
        accountId: Long,
        connectionId: UUID,
    ): UnverifiedCompanyRegionSource? =
        dsl
            .select(
                ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS,
                ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT,
            ).from(ACCOUNT_BUSINESS_CONNECTIONS)
            .join(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES)
            .on(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID.eq(ACCOUNT_BUSINESS_CONNECTIONS.ID))
            .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
            .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
            .and(
                ACCOUNT_BUSINESS_CONNECTIONS.STATUS.`in`(
                    AccountBusinessConnectionStatus.ACTIVE.name,
                    AccountBusinessConnectionStatus.CLAIMED.name,
                ),
            ).and(ACCOUNT_BUSINESS_CONNECTIONS.SOURCE.eq(AccountBusinessConnectionSource.NUMBER_ONLY.name))
            .and(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.LOOKUP_STATUS.eq(REGISTERED_LOOKUP_STATUS))
            .fetchOne { record ->
                UnverifiedCompanyRegionSource(
                    baseAddress = record[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS],
                    observedAt = requireNotNull(record[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT]),
                )
            }

    private companion object {
        const val REGISTERED_LOOKUP_STATUS = "REGISTERED"
    }
}
