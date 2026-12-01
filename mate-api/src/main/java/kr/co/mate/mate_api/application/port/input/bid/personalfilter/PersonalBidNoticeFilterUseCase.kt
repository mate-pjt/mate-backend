package kr.co.mate.mate_api.application.port.input.bid.personalfilter

import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter

/** 로그인한 사용자의 공고 필터를 조회·저장·초기화하거나 회사 정보에서 가져온다. */
interface PersonalBidNoticeFilterUseCase {
    /** 저장값이 있으면 이를 반환하고, 없으면 회사 기본값 또는 빈 기본값을 반환한다. */
    fun get(accountId: Long): PersonalBidNoticeFilterResult

    /** 사용자가 고른 조건을 현재 버전과 비교해 개인 필터로 저장한다. */
    fun save(command: SavePersonalBidNoticeFilterCommand): PersonalBidNoticeFilterResult

    /** 모든 조건을 비운 값을 저장해 이후에도 빈 필터가 우선되게 한다. */
    fun reset(command: ResetPersonalBidNoticeFilterCommand): PersonalBidNoticeFilterResult

    /**
     * 현재 소속 회사의 지역·업종·희망 금액을 개인 필터로 복사한다.
     *
     * 복사할 조건이 전부 비면 저장된 개인 필터와 버전을 그대로 돌려주고, 저장 이력이 없는 계정에는 빈 행을 만들지 않는다.
     * 사용자가 확인한 회사 ID가 함께 오면 실행 시점의 소속 회사와 같을 때만 복사하며, 다르면 필터를 바꾸지 않고 충돌로 거절한다.
     */
    fun importCompany(command: ImportCompanyPersonalBidNoticeFilterCommand): PersonalBidNoticeFilterResult
}

/** 사용자가 선택한 조건과 화면이 알고 있는 현재 버전을 함께 전달한다. */
data class SavePersonalBidNoticeFilterCommand(
    val accountId: Long,
    val expectedVersion: Long?,
    val filter: PersonalBidNoticeFilter,
)

/** 개인 필터를 비울 때 화면이 알고 있는 현재 버전을 전달한다. */
data class ResetPersonalBidNoticeFilterCommand(
    val accountId: Long,
    val expectedVersion: Long?,
)

/** 회사 정보로 개인 필터를 덮어쓸 때 화면이 알고 있는 현재 버전과 사용자가 확인한 회사를 전달한다. */
data class ImportCompanyPersonalBidNoticeFilterCommand(
    val accountId: Long,
    val expectedVersion: Long?,
    /** 사용자가 화면에서 확인한 회사 ID. null이면 확인 없이 현재 소속 회사로 가져오고, 현재 소속 회사와 다르면 충돌로 거절한다. */
    val confirmedCompanyId: Long? = null,
)

/** 화면에 적용할 필터와 그 출처, 다음 변경에 사용할 버전을 반환한다. */
data class PersonalBidNoticeFilterResult(
    val source: PersonalBidNoticeFilterSource,
    val version: Long?,
    val canImportCompany: Boolean,
    val filter: PersonalBidNoticeFilter,
)

/** 현재 필터가 개인 저장값, 회사 기본값, 빈 기본값 중 어디에서 왔는지 나타낸다. */
enum class PersonalBidNoticeFilterSource {
    SAVED,
    COMPANY_DEFAULT,
    EMPTY_DEFAULT,
}
