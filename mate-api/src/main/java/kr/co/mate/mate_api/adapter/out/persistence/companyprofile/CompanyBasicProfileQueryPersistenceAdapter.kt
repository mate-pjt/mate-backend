package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfilePrimaryIndustryReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository

/** 회사 저장값과 현재 주력업종을 기본 profile read model로 변환한다. */
@Repository
class CompanyBasicProfileQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyBasicProfileReadPort {
    /** legacy primary flag 대신 현재 SELECTED 대표 상태가 가리키는 active 업종만 함께 읽는다. */
    override fun findActive(companyId: Long): CompanyBasicProfileReadModel? {
        val records =
            dsl
                .select(
                    COMPANIES.ID,
                    COMPANIES.COMPANY_NAME,
                    COMPANIES.BUSINESS_NUMBER,
                    COMPANIES.REPRESENTATIVE_NAME,
                    COMPANIES.VERIFICATION_STATUS,
                    COMPANIES.ZIP_CODE,
                    COMPANIES.BASE_ADDRESS,
                    COMPANIES.DETAIL_ADDRESS,
                    COMPANIES.PHONE,
                    COMPANIES.ESTABLISHED_YEAR,
                    COMPANIES.OPENING_DATE,
                    COMPANIES.LOGO_URL,
                    COMPANIES.UPDATED_AT,
                    COMPANIES.REGISTRATION_REPRESENTATIVE_LICENSE,
                    INDUSTRIES.CODE,
                    INDUSTRIES.NAME,
                ).from(COMPANIES)
                .leftJoin(COMPANY_INDUSTRY_REPRESENTATIVE_STATES)
                .on(COMPANY_INDUSTRY_REPRESENTATIVE_STATES.COMPANY_ID.eq(COMPANIES.ID))
                .and(
                    COMPANY_INDUSTRY_REPRESENTATIVE_STATES.REPRESENTATIVE_STATUS.eq(
                        CompanyIndustryRepresentativeStatus.SELECTED.name,
                    ),
                ).leftJoin(COMPANY_INDUSTRIES)
                .on(
                    COMPANY_INDUSTRIES.ID.eq(
                        COMPANY_INDUSTRY_REPRESENTATIVE_STATES.SELECTED_COMPANY_INDUSTRY_ID,
                    ),
                ).and(COMPANY_INDUSTRIES.COMPANY_ID.eq(COMPANIES.ID))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .leftJoin(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(COMPANY_INDUSTRIES.INDUSTRY_ID))
                .and(INDUSTRIES.CODE.isNotNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .fetch()
        if (records.size > 1) persistenceError("회사 기본 정보 current 조회가 둘 이상의 행을 반환했습니다.")
        return records.firstOrNull()?.let { toReadModel(it, findPrimaryIndustries(companyId)) }
    }

    /** 회사와 업종 조회값을 application이 사용하는 안정적인 값으로 변환한다. */
    private fun toReadModel(
        record: Record,
        primaryIndustries: List<CompanyBasicProfilePrimaryIndustryReadModel>,
    ): CompanyBasicProfileReadModel =
        CompanyBasicProfileReadModel(
            companyId = required(record[COMPANIES.ID], "회사 ID가 없습니다."),
            companyName = required(record[COMPANIES.COMPANY_NAME], "회사명이 없습니다."),
            businessNumber = required(record[COMPANIES.BUSINESS_NUMBER], "사업자등록번호가 없습니다."),
            representativeName = record[COMPANIES.REPRESENTATIVE_NAME],
            verificationStatus =
                enumValue(record[COMPANIES.VERIFICATION_STATUS], "회사 인증 상태가 올바르지 않습니다."),
            zipCode = record[COMPANIES.ZIP_CODE],
            baseAddress = record[COMPANIES.BASE_ADDRESS],
            detailAddress = record[COMPANIES.DETAIL_ADDRESS],
            telephoneNumber = record[COMPANIES.PHONE],
            establishedYear = record[COMPANIES.ESTABLISHED_YEAR],
            openingDate = record[COMPANIES.OPENING_DATE],
            registrationRepresentativeLicense = record[COMPANIES.REGISTRATION_REPRESENTATIVE_LICENSE],
            profilePhotoKey = record[COMPANIES.LOGO_URL],
            primaryIndustry = primaryIndustry(record),
            primaryIndustries = primaryIndustries,
            updatedAt = required(record[COMPANIES.UPDATED_AT], "회사 수정 시각이 없습니다."),
        )

    /** 삭제되지 않은 업종을 코드와 이름 순서로 읽어 모든 항목을 같은 수준으로 반환한다. */
    private fun findPrimaryIndustries(companyId: Long): List<CompanyBasicProfilePrimaryIndustryReadModel> =
        dsl
            .selectDistinct(INDUSTRIES.CODE, INDUSTRIES.NAME)
            .from(COMPANY_INDUSTRIES)
            .join(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(COMPANY_INDUSTRIES.INDUSTRY_ID))
            .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
            .and(INDUSTRIES.CODE.isNotNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .orderBy(INDUSTRIES.CODE.asc(), INDUSTRIES.NAME.asc())
            .fetch { row ->
                CompanyBasicProfilePrimaryIndustryReadModel(
                    required(row[INDUSTRIES.CODE], "현재 주력업종 코드가 없습니다."),
                    required(row[INDUSTRIES.NAME], "현재 주력업종 이름이 없습니다."),
                )
            }

    /** 주 업종의 코드와 이름이 함께 조회됐을 때만 공개 가능한 current 업종으로 만든다. */
    private fun primaryIndustry(record: Record): CompanyBasicProfilePrimaryIndustryReadModel? {
        val code = record[INDUSTRIES.CODE]
        val name = record[INDUSTRIES.NAME]
        if (code == null && name == null) return null
        if (code == null || name == null) persistenceError("현재 주 업종의 코드와 이름이 일치하지 않습니다.")
        return CompanyBasicProfilePrimaryIndustryReadModel(code, name)
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
