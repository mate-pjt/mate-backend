package kr.co.mate.mate_api.application.port.out.bid.personalfilter

import kr.co.mate.mate_api.application.port.out.bid.personalfilter.command.ReplacePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.result.PersonalBidNoticeFilterReplaceResult
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange

/** 계정별 공고 필터를 읽고, 다른 변경을 덮어쓰지 않도록 버전을 비교해 저장한다. */
interface PersonalBidNoticeFilterPersistencePort {
    /** 계정에 명시적으로 저장된 필터와 현재 버전을 조회한다. */
    fun find(accountId: Long): PersonalBidNoticeFilterSnapshot?

    /** 기대 버전이 현재 값과 맞을 때 필터를 교체하고, 아니면 충돌을 반환한다. */
    fun replace(command: ReplacePersonalBidNoticeFilterCommand): PersonalBidNoticeFilterReplaceResult
}

/** 사용자가 제출한 지역·업종 코드가 현재 선택 가능한 값인지 조회한다. */
interface PersonalBidNoticeFilterReferenceQueryPort {
    /** 요청한 코드 중 현재 사용 가능한 지역 코드만 반환한다. */
    fun findActiveRegionCodes(codes: Set<String>): Set<String>

    /** 요청한 코드 중 현재 사용 가능한 업종 코드만 반환한다. */
    fun findActiveIndustryCodes(codes: Set<String>): Set<String>
}

/** 현재 회사 정보에서 개인 필터를 만들 때 사용할 지역·업종·희망 금액을 조회한다. */
fun interface CurrentCompanyBidNoticeFilterSourceQueryPort {
    /** 삭제되지 않은 회사의 현재 필터 재료를 반환한다. */
    fun findActive(companyId: Long): CurrentCompanyBidNoticeFilterSource?
}

/** 저장된 개인 필터와 이후 변경 충돌을 판별할 버전을 함께 보관한다. */
data class PersonalBidNoticeFilterSnapshot(
    val version: Long,
    val filter: PersonalBidNoticeFilter,
)

/** 회사의 현재 정보 중 개인 공고 필터로 복사할 값만 모은다. */
data class CurrentCompanyBidNoticeFilterSource(
    val companyId: Long,
    val regionCode: String?,
    val industryCodes: Set<String>,
    val preferredAmountRange: PreferredBidNoticeAmountRange?,
)
