package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext

/** 등록 트랜잭션에서 활성 여부를 다시 확인한 주력 업종과 전체 보유 업종이다. */
data class ResolvedRegistrationIndustries(
    val primaryId: Long,
    val ids: Set<Long>,
)

/**
 * 주력과 수기 실적 대상을 포함한 보유 업종을 ID 순서로 함께 잠근다.
 * 공유 잠금은 업종이 비활성화되는 것을 막으면서 다른 회사의 자동 수집이 같은 업종을 읽도록 허용한다.
 *
 * @param selection 사용자가 정한 전체 업종과 주력 업종
 * @param manualCapabilityIndustryId 수기 평가가 귀속될 보유 업종
 * @return 등록 가능한 업종의 식별자. 주력이 삭제되거나 비활성이면 null이다.
 * @throws MateException 다른 보유 업종이 유효하지 않거나 수기 실적 대상이 보유 목록에 없는 경우
 */
internal fun DSLContext.lockRegistrationIndustries(
    selection: CompanyRegistrationIndustries,
    manualCapabilityIndustryId: Long?,
): ResolvedRegistrationIndustries? {
    val byCode =
        select(INDUSTRIES.ID, INDUSTRIES.CODE)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(selection.codes))
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .orderBy(INDUSTRIES.ID)
            .forShare()
            .fetch()
            .associate { requireNotNull(it[INDUSTRIES.CODE]) to requireNotNull(it[INDUSTRIES.ID]) }
    val primaryId = byCode[selection.primaryCode] ?: return null
    val ids = byCode.values.toSet()
    if (byCode.size != selection.codes.size || (manualCapabilityIndustryId != null && manualCapabilityIndustryId !in ids)) {
        throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }
    return ResolvedRegistrationIndustries(primaryId, ids)
}
