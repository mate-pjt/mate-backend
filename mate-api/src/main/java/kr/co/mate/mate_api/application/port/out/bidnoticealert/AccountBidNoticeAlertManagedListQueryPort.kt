package kr.co.mate.mate_api.application.port.out.bidnoticealert

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import java.time.OffsetDateTime

/** 사용자가 알림을 켠 공개 공고를 선택한 분류로 나누어 조회하고 같은 시점의 분류별 공고 수도 읽는다. */
interface AccountBidNoticeAlertManagedListQueryPort {
    /**
     * 계정, 분류, 기준 시각에 맞는 공개 공고를 읽어 현재 페이지와 모든 분류별 공고 수를 한 번의 읽기 작업으로 반환한다.
     *
     * @param query 계정, 분류(null이면 전체), 페이지 정보와 공고 상태를 판정할 기준 시각
     * @return 요청 분류(또는 전체)의 페이지와 그 페이지를 읽은 시점에 계산한 분류별 공고 수
     *
     * 페이지 시작점이 결과 범위를 벗어나면 목록만 비우고 전체 건수와 분류별 건수는 유지한다.
     */
    fun findPage(query: AccountBidNoticeAlertPageReadQuery): AccountBidNoticeAlertPageReadModel

    /**
     * 목록 조회와 같은 포함 규칙(켜진 알림, 삭제되지 않은 공개 공고)과 분류 규칙으로 분류별 공고 수만 계산한다.
     *
     * @param accountId 알림을 소유한 계정 ID
     * @param requestedAt 공고 진행 상태와 분류를 판정할 기준 시각
     * @return 다섯 분류의 고유 공고 수와 그 합계. 켜진 알림이 없으면 모두 0이다.
     */
    fun countByCategory(
        accountId: Long,
        requestedAt: OffsetDateTime,
    ): AccountBidNoticeAlertCategoryCountsReadModel
}

/** 로그인 계정, 조회 분류와 기준 시각을 고정하며 검증을 마친 페이지 번호·크기만 전달한다. */
data class AccountBidNoticeAlertPageReadQuery(
    val accountId: Long,
    /** 조회할 분류. null이면 분류 조건 없이 전체를 조회하고 항목마다 우선순위로 정한 분류를 채운다. */
    val category: AccountBidNoticeAlertCategory?,
    val page: Int,
    val size: Int,
    val requestedAt: OffsetDateTime,
)

/** 요청한 페이지가 비어도 해당 분류와 전체 분류별 건수를 같은 조회 시점의 값으로 묶는다. */
data class AccountBidNoticeAlertPageReadModel(
    val content: List<AccountBidNoticeAlertItemReadModel>,
    val totalElements: Long,
    val counts: AccountBidNoticeAlertCategoryCountsReadModel,
)

/** 요청 시각에 사용자에게 공개된 공고의 진행 상태, 하나로 정해진 분류, 현재 알림 등록 시작 시각을 담는다. */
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

/** 다섯 분류는 상호 배타적이며 total은 각 분류의 고유 공고 수 합계다. */
data class AccountBidNoticeAlertCategoryCountsReadModel(
    val total: Long,
    val general: Long,
    val corrected: Long,
    val closed: Long,
    val resultCompleted: Long,
    val cancelled: Long,
)
