package kr.co.mate.mate_api.application.service.bidnoticealert

import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertCategoryCountsResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertItemResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertReleaseScope
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ReleaseAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertCategoryCountsReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertItemReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertRecord
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertsCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 로그인 계정과 서버 시각을 기준으로 공고 알림을 켜고 끄며, 목록과 분류별 건수를 같은 조회 시점으로 맞춘다. */
@Service
@Transactional(readOnly = true)
class AccountBidNoticeAlertService(
    private val accounts: AccountPort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
    private val lifecycle: AccountBidNoticeAlertLifecyclePort,
    private val managedList: AccountBidNoticeAlertManagedListQueryPort,
    private val clock: Clock,
) : AccountBidNoticeAlertUseCase {
    /**
     * 활성 계정을 먼저 잠근 뒤 사용자에게 공개된 공고인지 확인하고 서버 시각으로 등록한다.
     * 계정 검증을 먼저 수행해 기존 소유권·보안 오류 순서를 유지하며, 미공개 상태는 공고 미존재와 구분하지 않는다.
     *
     * @param command 인증 계정과 등록할 공고 ID
     * @return 활성 상태와 저장소에서 확정한 등록 시작 시각
     * @throws MateException 식별자·계정이 유효하지 않거나 공고가 없거나 삭제·미공개 상태인 경우
     */
    @Transactional
    override fun activate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult {
        validateIds(command.accountId, command.bidNoticeId)
        lockActiveAccount(command.accountId)
        // 계정 소유권을 확인한 뒤 공개 공고만 새 알림 이력을 시작할 수 있게 한다.
        publicationGuard.requirePublished(command.bidNoticeId)
        val registeredAt = OffsetDateTime.now(clock)
        val saved =
            lifecycle.activate(SaveAccountBidNoticeAlertCommand(command.accountId, command.bidNoticeId, registeredAt))
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${command.bidNoticeId}")
        return saved.toResult()
    }

    /**
     * 활성 계정을 잠근 뒤 최초 해제 시각만 기록해 동시·중복 요청에도 등록 이력과 시간 경계를 보존한다.
     * 과거에 켠 알림은 공고가 현재 공개 상태인지 또는 삭제됐는지와 관계없이 끌 수 있어야 하므로 공개 여부를 확인하지 않는다.
     *
     * @param command 인증 계정과 해제할 공고 ID
     * @return 비활성 상태와 마지막 등록 시작 시각. 등록 행이 없으면 시각은 null이다.
     * @throws MateException 식별자 또는 계정이 유효하지 않은 경우
     */
    @Transactional
    override fun deactivate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult {
        validateIds(command.accountId, command.bidNoticeId)
        lockActiveAccount(command.accountId)
        // 공개 전이거나 삭제된 공고의 과거 알림도 끌 수 있도록 공개 여부 확인을 생략한다.
        val saved =
            lifecycle.deactivate(
                DisableAccountBidNoticeAlertCommand(command.accountId, command.bidNoticeId, OffsetDateTime.now(clock)),
            )
        return saved?.toResult() ?: AccountBidNoticeAlertStatusResult(command.bidNoticeId, false, null)
    }

    /**
     * 활성 계정의 소유 행만 읽고, 이력이 없거나 공고가 삭제됐으면 비활성 상태를 반환한다.
     *
     * @param query 인증 계정과 조회할 공고 ID
     * @return 현재 활성 여부와 마지막 등록 시작 시각. 이력이 없으면 시각은 null이다.
     * @throws MateException 식별자 또는 계정이 유효하지 않은 경우
     */
    override fun getStatus(query: AccountBidNoticeAlertStatusQuery): AccountBidNoticeAlertStatusResult {
        validateIds(query.accountId, query.bidNoticeId)
        requireActiveAccount(query.accountId)
        val current = lifecycle.find(AccountBidNoticeAlertReadQuery(query.accountId, query.bidNoticeId))
        return current?.toResult() ?: AccountBidNoticeAlertStatusResult(query.bidNoticeId, false, null)
    }

    /**
     * 요청 시각을 한 번 확정하고 현재 페이지와 모든 분류별 건수를 같은 데이터베이스 조회 시점에서 조합한다.
     * 이렇게 해야 조회 도중 등록 상태가 바뀌어도 목록과 건수가 서로 다른 시점을 나타내지 않는다.
     *
     * @param query 인증 계정, 조회 분류(null이면 전체), 페이지 번호와 페이지 크기
     * @return 요청 분류(또는 전체)의 페이지와 같은 조회 시점에서 계산한 모든 분류의 공고 수
     * @throws MateException 페이지·크기 또는 계정이 유효하지 않은 경우
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getPage(query: AccountBidNoticeAlertPageQuery): AccountBidNoticeAlertPageResult {
        if (query.accountId <= 0L || query.page < 0 || query.size !in 1..100) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        requireActiveAccount(query.accountId)
        val page =
            managedList.findPage(
                AccountBidNoticeAlertPageReadQuery(
                    query.accountId,
                    query.category,
                    query.page,
                    query.size,
                    OffsetDateTime.now(clock),
                ),
            )
        return AccountBidNoticeAlertPageResult(
            content = page.content.map { it.toResult() },
            category = query.category,
            page = query.page,
            size = query.size,
            totalElements = page.totalElements,
            counts = page.counts.toResult(),
        )
    }

    /**
     * 활성 계정을 잠근 뒤 대상 알림을 한 번에 끄고, 같은 서버 시각으로 관리 목록의 분류별 공고 수를 다시 계산한다.
     * 단건 해제와 같은 계정 잠금을 써서 같은 계정의 등록·해제 요청과 겹치지 않게 하고, 해제 후 건수를 같은 트랜잭션에서 읽어
     * 화면이 목록을 다시 받지 않고도 분류 배지를 갱신할 수 있게 한다.
     *
     * @param command 인증 계정, 해제 범위와 선택한 공고 ID
     * @return 이번에 실제로 꺼진 알림 수와 해제 직후 분류별 공고 수
     * @throws MateException 계정 ID·범위·공고 ID가 잘못됐거나 계정을 사용할 수 없는 경우
     */
    @Transactional
    override fun release(command: ReleaseAccountBidNoticeAlertsCommand): AccountBidNoticeAlertReleaseResult {
        val bidNoticeIds = releaseTargets(command)
        lockActiveAccount(command.accountId)
        val releasedAt = OffsetDateTime.now(clock)
        // 공개 전이거나 삭제된 공고의 과거 알림도 끌 수 있도록 단건 해제처럼 공개 여부 확인을 생략한다.
        val releasedCount =
            lifecycle.deactivateAll(DisableAccountBidNoticeAlertsCommand(command.accountId, bidNoticeIds, releasedAt))
        val counts = managedList.countByCategory(command.accountId, releasedAt)
        return AccountBidNoticeAlertReleaseResult(releasedCount.toLong(), counts.toResult())
    }

    /**
     * 웹 요청이 아닌 내부 호출에서도 해제 범위와 공고 ID가 계약을 지키는지 확인하고 저장 계층에 넘길 대상을 만든다.
     *
     * @return SELECTED이면 중복을 없앤 공고 ID 집합, ALL이면 계정의 켜진 알림 전부를 뜻하는 null
     */
    private fun releaseTargets(command: ReleaseAccountBidNoticeAlertsCommand): Set<Long>? {
        if (command.accountId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        return when (command.scope) {
            AccountBidNoticeAlertReleaseScope.ALL -> {
                if (command.bidNoticeIds.isNotEmpty()) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
                null
            }

            AccountBidNoticeAlertReleaseScope.SELECTED -> {
                if (command.bidNoticeIds.size !in 1..MAX_RELEASE_IDS || command.bidNoticeIds.any { it <= 0L }) {
                    throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
                command.bidNoticeIds.toSet()
            }
        }
    }

    /**
     * 같은 계정의 알림 변경이 동시에 겹치지 않도록 활성 계정을 잠근다.
     * 알림 전달은 공고를 잠근 채 알림 행의 계정 외래 키를 확인하므로, 그 확인을 막지 않는 잠금을 써야 서로 기다리다 실패하지 않는다.
     *
     * @throws MateException 계정이 없거나 비활성·삭제 상태인 경우
     */
    private fun lockActiveAccount(accountId: Long) {
        if (accounts.lockActiveAccount(accountId)) return
        throw MateException(
            if (accounts.findById(accountId) == null) AccountErrorCode.ACCOUNT_NOT_FOUND else AccountErrorCode.ACCOUNT_NOT_ACTIVE,
        )
    }

    /** 잠금 없이 계정이 존재하고 활성 상태인지 확인한다. */
    private fun requireActiveAccount(accountId: Long) {
        val account = accounts.findById(accountId) ?: throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }

    /** 웹 요청이 아닌 내부 호출에서도 계정과 공고 ID가 양수인지 확인한다. */
    private fun validateIds(
        accountId: Long,
        bidNoticeId: Long,
    ) {
        if (accountId <= 0L || bidNoticeId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    private fun AccountBidNoticeAlertRecord.toResult() = AccountBidNoticeAlertStatusResult(bidNoticeId, active, registeredAt)

    private fun AccountBidNoticeAlertItemReadModel.toResult() =
        AccountBidNoticeAlertItemResult(
            bidNoticeId,
            bidNtceNo,
            bidNtceOrd,
            noticeName,
            status,
            progressState,
            category,
            bidBeginAt,
            bidCloseAt,
            openAt,
            registeredAt,
        )

    private fun AccountBidNoticeAlertCategoryCountsReadModel.toResult() =
        AccountBidNoticeAlertCategoryCountsResult(total, general, corrected, closed, resultCompleted, cancelled)

    private companion object {
        /** 한 번의 선택 해제 요청에서 받을 수 있는 공고 ID 수의 상한 */
        const val MAX_RELEASE_IDS = 1000
    }
}
