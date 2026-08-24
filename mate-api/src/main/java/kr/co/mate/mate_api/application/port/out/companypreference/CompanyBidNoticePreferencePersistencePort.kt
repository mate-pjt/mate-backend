package kr.co.mate.mate_api.application.port.out.companypreference

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import java.time.OffsetDateTime

/** active company의 희망 입찰공고 금액대를 단건 조회·수정하는 persistence 경계다. */
interface CompanyBidNoticePreferencePersistencePort {
    /** active company가 있으면 nullable 설정을 감싼 read model을 반환한다. */
    fun findActive(companyId: Long): CompanyBidNoticePreferenceReadModel?

    /** caller-held company mutation lock 아래 active company를 update-returning하고 없으면 null을 반환한다. */
    fun updateActive(command: UpdateCompanyBidNoticePreferencePersistenceCommand): CompanyBidNoticePreferenceReadModel?
}

/** 회사 row 존재와 nullable 선호값을 서로 구분하는 persistence read model이다. */
data class CompanyBidNoticePreferenceReadModel(
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
)

/** last-write-wins 단일 값 갱신을 persistence adapter에 전달한다. */
data class UpdateCompanyBidNoticePreferencePersistenceCommand(
    val companyId: Long,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange,
    val updatedAt: OffsetDateTime,
)
