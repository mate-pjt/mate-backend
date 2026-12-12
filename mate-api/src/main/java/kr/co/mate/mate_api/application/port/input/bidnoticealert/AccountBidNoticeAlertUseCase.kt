package kr.co.mate.mate_api.application.port.input.bidnoticealert

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 로그인 계정이 공고별 알림 등록 상태를 변경하고 확인하는 경계다. */
interface AccountBidNoticeAlertUseCase {
    /**
     * 활성 계정이 사용자에게 공개된 삭제되지 않은 공고를 서버 시각부터 알림 대상으로 등록한다.
     *
     * @param command 인증 계정과 등록할 공고 ID
     * @return 저장소에서 확정한 활성 상태와 등록 시작 시각
     *
     * @throws MateException 식별자가 잘못됐거나 계정을 사용할 수 없거나 공고가 없거나 삭제·미공개 상태인 경우
     */
    fun activate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult

    /**
     * 기존 이력과 이미 생성된 알림은 보존하고 이후 공고 사건에 대한 알림만 중단한다.
     * 미공개·삭제된 공고의 과거 등록도 해제할 수 있도록 사용자 공개 여부는 확인하지 않는다.
     *
     * @param command 인증 계정과 해제할 공고 ID
     * @return 저장소에서 확정한 비활성 상태와 마지막 등록 시작 시각. 이력이 없으면 시각은 null이다.
     *
     * @throws MateException 식별자가 잘못됐거나 계정을 사용할 수 없는 경우
     */
    fun deactivate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult

    /**
     * 계정 소유 범위에서 한 공고의 현재 알림 상태를 조회한다.
     *
     * @param query 인증 계정과 조회할 공고 ID
     * @return 현재 활성 여부와 마지막 등록 시작 시각. 이력이 없으면 시각은 null이다.
     *
     * 공고가 삭제됐으면 이력이 남아 있어도 비활성으로 반환한다.
     *
     * @throws MateException 식별자가 잘못됐거나 계정을 사용할 수 없는 경우
     */
    fun getStatus(query: AccountBidNoticeAlertStatusQuery): AccountBidNoticeAlertStatusResult

    /**
     * 조회 도중 알림 상태가 바뀌더라도 목록과 분류별 공고 수가 같은 시점을 나타내도록 한 번의 읽기 작업으로 조회한다.
     *
     * @param query 인증 계정, 조회 분류(null이면 전체), 0 기반 페이지 번호와 페이지 크기
     * @return 요청한 페이지와 그 페이지를 읽은 시점에 계산한 모든 분류의 공고 수. 전체 조회의 항목은 각자 우선순위로 정한 하나의 분류를 가진다.
     *
     * 사용자에게 공개된 공고만 목록과 모든 분류별 건수에 포함한다. 페이지가 범위를 벗어나면 목록만 비우고 건수는 유지한다.
     *
     * @throws MateException 계정을 사용할 수 없거나 페이지 번호·크기가 허용 범위를 벗어난 경우
     */
    fun getPage(query: AccountBidNoticeAlertPageQuery): AccountBidNoticeAlertPageResult

    /**
     * 선택한 공고들 또는 계정의 켜진 알림 전체를 한 번에 끈다. 단건 해제와 같은 규칙을 따른다.
     * 켜진 알림에만 서버 시각을 처음 끈 시각으로 기록하고, 이미 꺼졌거나 등록 이력이 없는 공고는 오류 없이 건너뛴다.
     * 등록 이력과 이미 받은 알림은 보존하며, 공고의 공개·삭제 여부와 관계없이 끌 수 있다.
     *
     * @param command 인증 계정, 해제 범위와 선택한 공고 ID. ALL이면 화면에 불러오지 않은 알림까지 계정의 켜진 알림 전부를 끈다.
     * @return 이번 요청으로 실제로 꺼진 알림 수와 해제 직후 관리 목록의 분류별 공고 수. 꺼진 알림이 없으면 해제 수는 0이다.
     *
     * @throws MateException 계정 ID가 잘못됐거나, 선택 범위의 공고 ID가 비었거나 1,000개를 넘거나 양수가 아니거나,
     * 전체 범위에 공고 ID가 함께 왔거나, 계정을 사용할 수 없는 경우
     */
    fun release(command: ReleaseAccountBidNoticeAlertsCommand): AccountBidNoticeAlertReleaseResult
}

/** 알림 일괄 해제 범위. SELECTED는 지정한 공고만, ALL은 계정의 켜진 알림 전부를 끈다. */
enum class AccountBidNoticeAlertReleaseScope { SELECTED, ALL }

/** 인증 계정의 알림 일괄 해제 요청. SELECTED의 공고 ID는 중복 없이 1~1,000개, ALL은 빈 목록이다. */
data class ReleaseAccountBidNoticeAlertsCommand(
    val accountId: Long,
    val scope: AccountBidNoticeAlertReleaseScope,
    val bidNoticeIds: List<Long> = emptyList(),
)

/** 이번 요청으로 실제로 꺼진 알림 수와 해제 직후 같은 서버 시각으로 계산한 관리 목록 분류별 공고 수다. */
data class AccountBidNoticeAlertReleaseResult(
    val releasedCount: Long,
    val counts: AccountBidNoticeAlertCategoryCountsResult,
)

/** 로그인한 계정과 공고를 식별해 해당 공고의 알림 등록 상태만 변경한다. */
data class ChangeAccountBidNoticeAlertCommand(
    val accountId: Long,
    val bidNoticeId: Long,
)

/** 인증 계정 소유 범위에서 한 공고의 현재 등록 상태를 찾는다. */
data class AccountBidNoticeAlertStatusQuery(
    val accountId: Long,
    val bidNoticeId: Long,
)

/** 등록 시각은 현재 또는 마지막으로 알림을 켠 시각이며, 한 번도 켠 적이 없으면 null이다. */
data class AccountBidNoticeAlertStatusResult(
    val bidNoticeId: Long,
    val active: Boolean,
    val registeredAt: OffsetDateTime?,
)

/** 로그인한 계정의 활성 알림을 분류별 또는 전체로 조회하며 페이지 번호는 0 이상, 크기는 1~100이어야 한다. */
data class AccountBidNoticeAlertPageQuery(
    val accountId: Long,
    /** 조회할 분류. null이면 다섯 분류를 합친 전체 목록이며 정렬·페이지·건수 규칙은 분류별 조회와 같다. */
    val category: AccountBidNoticeAlertCategory?,
    val page: Int,
    val size: Int,
)

/** 현재 페이지가 비어도 요청 분류와 전체 분류별 건수는 목록과 같은 조회 시점의 값으로 유지한다. */
data class AccountBidNoticeAlertPageResult(
    val content: List<AccountBidNoticeAlertItemResult>,
    /** 요청한 분류. 전체 조회이면 null이고, 이때 totalElements는 counts.total과 같다. */
    val category: AccountBidNoticeAlertCategory?,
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

/** 다섯 분류의 고유 공고 수 합계는 total과 일치한다. */
data class AccountBidNoticeAlertCategoryCountsResult(
    val total: Long,
    val general: Long,
    val corrected: Long,
    val closed: Long,
    val resultCompleted: Long,
    val cancelled: Long,
)
