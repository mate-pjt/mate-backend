package kr.co.mate.mate_api.adapter.out.persistence.companysearch

import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageQuery
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchPageReadModel
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchQueryPort
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchRowReadModel
import kr.co.mate.mate_api.application.port.out.companysearch.CompanySearchType
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 공개 회사 필드만 읽고 검색 관련도·인증 여부·ID 순서로 안정적인 page를 만든다. */
@Repository
class CompanySearchPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanySearchQueryPort {
    override fun findPage(query: CompanySearchPageQuery): CompanySearchPageReadModel {
        val normalizedName = query.value.lowercase()
        val condition = searchCondition(query, normalizedName).and(joinableCondition())
        val relevance =
            when (query.type) {
                CompanySearchType.BUSINESS_NUMBER -> null
                CompanySearchType.COMPANY_NAME ->
                    DSL
                        .case_()
                        .`when`(DSL.lower(COMPANIES.COMPANY_NAME).eq(normalizedName), 0)
                        .`when`(DSL.lower(COMPANIES.COMPANY_NAME).startsWith(normalizedName), 1)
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
                ).from(COMPANIES)
                .where(condition)
                .orderBy(listOfNotNull(relevance?.asc(), verifiedFirst.asc(), COMPANIES.ID.asc()))
                .limit(query.size)
                .offset(query.offset)
                .fetch(::toReadModel)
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
            ).from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(joinableCondition())
            .fetchOne(::toReadModel)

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

    private fun searchCondition(
        query: CompanySearchPageQuery,
        normalizedName: String,
    ): Condition =
        when (query.type) {
            CompanySearchType.BUSINESS_NUMBER -> COMPANIES.BUSINESS_NUMBER.eq(query.value)
            CompanySearchType.COMPANY_NAME -> DSL.lower(COMPANIES.COMPANY_NAME).contains(normalizedName)
        }

    private fun toReadModel(record: Record): CompanySearchRowReadModel =
        try {
            CompanySearchRowReadModel(
                companyId = requireNotNull(record[COMPANIES.ID]),
                companyName = requireNotNull(record[COMPANIES.COMPANY_NAME]),
                businessNumber = requireNotNull(record[COMPANIES.BUSINESS_NUMBER]),
                baseAddress = record[COMPANIES.BASE_ADDRESS],
                verificationStatus = CompanyVerificationStatus.valueOf(requireNotNull(record[COMPANIES.VERIFICATION_STATUS])),
            )
        } catch (exception: Exception) {
            val failure = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "저장된 회사 검색 정보가 계약과 일치하지 않습니다.")
            failure.initCause(exception)
            throw failure
        }
}
