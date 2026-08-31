package kr.co.mate.mate_api.application.port.out.bidnoticealert

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import java.time.OffsetDateTime

/** 활성 등록 공고의 배타적 분류 page와 같은 snapshot의 분류별 count를 읽는다. */
interface AccountBidNoticeAlertManagedListQueryPort {
    /**
     * 계정·분류·기준 시각으로 활성 등록을 읽어 content와 모든 분류 count를 같은 transaction snapshot으로 반환한다.
     *
     * @param query 계정, 분류, 페이지 정보와 공고 상태를 판정할 기준 시각
     * @return 요청 분류의 페이지와 같은 snapshot에서 계산한 분류별 공고 수
     *
     * 페이지 시작점이 결과 범위를 벗어나면 content만 비우고 total과 count는 유지한다.
     */
    fun findPage(query: AccountBidNoticeAlertPageReadQuery): AccountBidNoticeAlertPageReadModel
}

/** 계정 소유 범위와 분류 기준 시각을 고정하며 page·size는 application에서 검증된 값을 전달한다. */
data class AccountBidNoticeAlertPageReadQuery(
    val accountId: Long,
    val category: AccountBidNoticeAlertCategory,
    val page: Int,
    val size: Int,
    val requestedAt: OffsetDateTime,
)

/** 요청 분류의 content가 비어도 해당 분류 total과 전체 분류 count를 같은 snapshot으로 묶는다. */
data class AccountBidNoticeAlertPageReadModel(
    val content: List<AccountBidNoticeAlertItemReadModel>,
    val totalElements: Long,
    val counts: AccountBidNoticeAlertCategoryCountsReadModel,
)

/** 요청 시각의 공고 진행 판정과 배타적 분류, 현재 등록 시작 시각을 담는 조회 projection이다. */
data class AccountBidNoticeAlertItemReadModel(
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val status: BidNoticeStatus,
    val progressState: BidNoticeProgressState,
    val category: AccountBidNoticeAlertCategory,
    val bidBeginAt: OffsetDateTime?,
    val bidCloseAt: OffsetDateTime?,
    val openAt: OffsetDateTime?,
    val registeredAt: OffsetDateTime,
)

/** 네 분류는 상호 배타적이며 total은 각 분류의 고유 공고 수 합계다. */
data class AccountBidNoticeAlertCategoryCountsReadModel(
    val total: Long,
    val general: Long,
    val corrected: Long,
    val closed: Long,
    val resultCompleted: Long,
)
