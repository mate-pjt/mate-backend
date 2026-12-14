package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.SaveSignupCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileWritePort
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** 유효한 가입 보강 transaction 안에서 connection 회사 기본정보 한 행을 저장한다. */
@Repository
class SignupCompanyBasicProfilePersistenceAdapter(
    private val dsl: DSLContext,
) : SignupCompanyBasicProfileWritePort,
    SignupBusinessStatusWritePort {
    /** 가입 단계의 유효한 실행임을 확인하고 잠근 작업에만 사업자 상태를 기록한다. */
    override fun saveBusinessStatus(
        runId: UUID,
        status: NtsBusinessStatus,
    ) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .set(COMPANY_PROFILE_ENRICHMENT_RUNS.NTS_BUSINESS_STATUS, status.name)
                .where(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(runId))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq(CompanyProfileEnrichmentTriggerType.SIGNUP.name))
                .execute()
        check(updated == 1) { "가입 보강 작업의 사업자 상태를 저장할 수 없습니다." }
    }

    /** 같은 connection의 이전 시도 결과가 있으면 현재 나라장터 확인값으로 전부 교체한다. */
    override fun save(command: SaveSignupCompanyBasicProfileCommand) {
        dsl
            .insertInto(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID, command.connectionId)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.LOOKUP_STATUS, command.lookupStatus.name)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.COMPANY_NAME, command.companyName)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.REPRESENTATIVE_NAME, command.representativeName)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS, command.baseAddress)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.DETAIL_ADDRESS, command.detailAddress)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.TELEPHONE_NUMBER, command.telephoneNumber)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT, command.observedAt)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CREATED_AT, command.savedAt)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.UPDATED_AT, command.savedAt)
            .onConflict(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID)
            .doUpdate()
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.LOOKUP_STATUS, command.lookupStatus.name)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.COMPANY_NAME, command.companyName)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.REPRESENTATIVE_NAME, command.representativeName)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS, command.baseAddress)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.DETAIL_ADDRESS, command.detailAddress)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.TELEPHONE_NUMBER, command.telephoneNumber)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT, command.observedAt)
            .set(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.UPDATED_AT, command.savedAt)
            .execute()
    }
}
