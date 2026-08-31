package kr.co.mate.mate_api.application.port.input.bidnoticealert

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import java.time.OffsetDateTime

/** 로그인 계정이 공고별 알림 등록 상태를 변경하고 확인하는 경계다. */
interface AccountBidNoticeAlertUseCase {
    /**
     * 활성 계정이 삭제되지 않은 공고를 서버 시각부터 알림 대상으로 등록한다.
     *
     * @param command 인증 계정과 등록할 공고 ID
     * @return 저장소에서 확정한 활성 상태와 등록 시작 시각
     *
     * 식별자가 잘못됐거나 계정을 사용할 수 없거나 공고가 없으면 application 오류를 발생시킨다.
     */
    fun activate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult

    /**
     * 기존 이력과 이미 생성된 알림은 보존하고 이후 공고 사건에 대한 알림만 중단한다.
     *
     * @param command 인증 계정과 해제할 공고 ID
     * @return 저장소에서 확정한 비활성 상태와 마지막 등록 시작 시각. 이력이 없으면 시각은 null이다.
     *
     * 등록 행이나 공고가 없어도 비활성으로 수렴하며, 식별자 또는 계정 오류만 실패한다.
     */
    fun deactivate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult

    /**
     * 계정 소유 범위에서 한 공고의 현재 알림 상태를 조회한다.
     *
     * @param query 인증 계정과 조회할 공고 ID
     * @return 현재 활성 여부와 마지막 등록 시작 시각. 이력이 없으면 시각은 null이다.
     *
     * 공고가 삭제됐으면 이력이 남아 있어도 비활성으로 반환한다.
     */
    fun getStatus(query: AccountBidNoticeAlertStatusQuery): AccountBidNoticeAlertStatusResult

    /**
     * 한 조회 시각과 반복 가능한 DB snapshot으로 활성 알림의 분류별 페이지를 조회한다.
     *
     * @param query 인증 계정, 조회 분류, 0 기반 페이지 번호와 페이지 크기
     * @return 요청한 페이지와 같은 snapshot에서 계산한 모든 분류의 공고 수
     *
     * 페이지가 범위를 벗어나면 content만 비우고 공고 수는 유지한다.
     */
    fun getPage(query: AccountBidNoticeAlertPageQuery): AccountBidNoticeAlertPageResult
}

/** accountId는 인증 principal에서 확정하며 bidNoticeId의 등록 상태만 변경한다. */
data class ChangeAccountBidNoticeAlertCommand(
    val accountId: Long,
    val bidNoticeId: Long,
)

/** 인증 계정 소유 범위에서 한 공고의 현재 등록 상태를 찾는다. */
data class AccountBidNoticeAlertStatusQuery(
    val accountId: Long,
    val bidNoticeId: Long,
)

/** registeredAt은 현재 또는 마지막 활성 주기의 시작 시각이며 등록 이력이 없으면 null이다. */
data class AccountBidNoticeAlertStatusResult(
    val bidNoticeId: Long,
    val active: Boolean,
    val registeredAt: OffsetDateTime?,
)

/** 인증 계정의 활성 등록을 요청 분류로 조회하며 page는 0 이상, size는 1..100이어야 한다. */
data class AccountBidNoticeAlertPageQuery(
    val accountId: Long,
    val category: AccountBidNoticeAlertCategory,
    val page: Int,
    val size: Int,
)

/** content가 비어도 요청 분류의 total과 전체 분류 count를 한 requestedAt·repeatable-read snapshot으로 유지한다. */
data class AccountBidNoticeAlertPageResult(
    val content: List<AccountBidNoticeAlertItemResult>,
    val category: AccountBidNoticeAlertCategory,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val counts: AccountBidNoticeAlertCategoryCountsResult,
) {
    val totalPages: Int = if (totalElements == 0L) 0 else ((totalElements + size - 1) / size).toInt()
}

/** 사용자에게 표시할 진행 상태와 배타적 분류를 등록 시작 시각과 함께 전달한다. */
data class AccountBidNoticeAlertItemResult(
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

/** 네 분류의 고유 공고 수 합계는 total과 일치한다. */
data class AccountBidNoticeAlertCategoryCountsResult(
    val total: Long,
    val general: Long,
    val corrected: Long,
    val closed: Long,
    val resultCompleted: Long,
)
