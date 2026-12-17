package kr.co.mate.mate_api.adapter.out.persistence.companysearch

import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageReadModel
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchRowReadModel
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.domain.companyprofile.maskCompanyRepresentativeName
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 대표자 이름을 가린 회사 요약을 검색 관련도·인증 여부·ID 순서로 반환한다. */
@Repository
class CompanySearchPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanySearchQueryPort {
    // DB 로캘과 관계없이 줄 바꿈 없는 공백(U+00A0)까지 Kotlin과 같은 기준으로 제거한다.
    private val whitespace = (Char.MIN_VALUE..Char.MAX_VALUE).filter(Char::isWhitespace).joinToString("")
    private val searchableCompanyName = normalizeName(COMPANIES.COMPANY_NAME)

    override fun findPage(query: CompanySearchPageQuery): CompanySearchPageReadModel {
        val normalizedName = normalizeName(DSL.value(query.value))
        val condition = searchCondition(query, normalizedName).and(joinableCondition())
        val relevance =
            when (query.type) {
                CompanySearchType.BUSINESS_NUMBER -> null
                CompanySearchType.COMPANY_NAME ->
                    DSL
                        .case_()
                        .`when`(searchableCompanyName.eq(normalizedName), 0)
                        .`when`(searchableCompanyName.startsWith(normalizedName), 1)
                        .otherwise(2)
            }
        val verifiedFirst =
            DSL
                .case_()
                .`when`(COMPANIES.VERIFICATION_STATUS.eq(CompanyVerificationStatus.VERIFIED.name), 0)
                .otherwise(1)
        val content =
            dsl
                .select(
                    COMPANIES.ID,
                    COMPANIES.COMPANY_NAME,
                    COMPANIES.BUSINESS_NUMBER,
                    COMPANIES.BASE_ADDRESS,
                    COMPANIES.VERIFICATION_STATUS,
                    COMPANIES.REPRESENTATIVE_NAME,
                ).from(COMPANIES)
                .where(condition)
                .orderBy(listOfNotNull(relevance?.asc(), verifiedFirst.asc(), COMPANIES.ID.asc()))
                .limit(query.size)
                .offset(query.offset)
                .fetch { toReadModel(it, primaryIndustryName = null) }
        val total =
            dsl
                .selectCount()
                .from(COMPANIES)
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        return CompanySearchPageReadModel(content, total)
    }

    override fun findActiveById(companyId: Long): CompanySearchRowReadModel? =
        dsl
            .select(
                COMPANIES.ID,
                COMPANIES.COMPANY_NAME,
                COMPANIES.BUSINESS_NUMBER,
                COMPANIES.BASE_ADDRESS,
                COMPANIES.VERIFICATION_STATUS,
                COMPANIES.REPRESENTATIVE_NAME,
                membershipPrimaryIndustryName,
            ).from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(joinableCondition())
            .fetchOne { toReadModel(it, it[membershipPrimaryIndustryName]) }

    /** 검색 content/count와 직접 가입 확인에 같은 활성 인증 회사 제외 조건을 적용한다. */
    private fun joinableCondition(): Condition {
        val verified = COMPANIES.`as`("joinable_verified_company")
        val activeVerifiedExists =
            DSL.exists(
                dsl
                    .selectOne()
                    .from(verified)
                    .where(verified.BUSINESS_NUMBER.eq(COMPANIES.BUSINESS_NUMBER))
                    .and(verified.VERIFICATION_STATUS.`in`(CompanyVerificationStatus.VERIFIED.name, CompanyVerificationStatus.LEGACY.name))
                    .and(verified.DELETED_AT.isNull),
            )
        return COMPANIES.DELETED_AT.isNull.and(
            COMPANIES.VERIFICATION_STATUS.ne(CompanyVerificationStatus.UNVERIFIED.name).or(activeVerifiedExists.not()),
        )
    }

    /** 등록명과 검색어에서 같은 공백을 지우고 DB에서 소문자로 바꿔 검색과 정렬에 함께 쓴다. */
    private fun normalizeName(name: Field<String?>): Field<String> = DSL.lower(DSL.translate(name, whitespace, ""))

    private fun searchCondition(
        query: CompanySearchPageQuery,
        normalizedName: Field<String>,
    ): Condition =
        when (query.type) {
            CompanySearchType.BUSINESS_NUMBER -> COMPANIES.BUSINESS_NUMBER.eq(query.value)
            CompanySearchType.COMPANY_NAME -> searchableCompanyName.contains(normalizedName)
        }

    /** 목록에서는 업종을 조회하지 않고, 신청할 회사 한 곳을 확인할 때만 현재 대표 업종을 포함한다. */
    private fun toReadModel(
        record: Record,
        primaryIndustryName: String?,
    ): CompanySearchRowReadModel =
        try {
            CompanySearchRowReadModel(
                companyId = requireNotNull(record[COMPANIES.ID]),
                companyName = requireNotNull(record[COMPANIES.COMPANY_NAME]),
                businessNumber = requireNotNull(record[COMPANIES.BUSINESS_NUMBER]),
                baseAddress = record[COMPANIES.BASE_ADDRESS],
                verificationStatus = CompanyVerificationStatus.valueOf(requireNotNull(record[COMPANIES.VERIFICATION_STATUS])),
                maskedRepresentativeName = maskCompanyRepresentativeName(record[COMPANIES.REPRESENTATIVE_NAME]),
                primaryIndustryName = primaryIndustryName,
            )
        } catch (exception: Exception) {
            val failure = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "저장된 회사 검색 정보가 계약과 일치하지 않습니다.")
            failure.initCause(exception)
            throw failure
        }
}
