package kr.co.mate.mate_api.application.service.bidnoticealert

import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertCategoryCountsResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertItemResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertStatusResult
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertCategoryCountsReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertItemReadModel
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertPageReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertReadQuery
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertRecord
import kr.co.mate.mate_api.application.port.out.bidnoticealert.DisableAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 활성 계정 소유권과 서버 시각을 확인하고 상태 변경과 동일 snapshot 목록 조회를 조정한다. */
@Service
@Transactional(readOnly = true)
class AccountBidNoticeAlertService(
    private val accounts: AccountPort,
    private val lifecycle: AccountBidNoticeAlertLifecyclePort,
    private val managedList: AccountBidNoticeAlertManagedListQueryPort,
    private val clock: Clock,
) : AccountBidNoticeAlertUseCase {
    /**
     * 활성 계정을 먼저 잠그고 서버 시각으로 등록해 같은 계정의 동시 변경 순서와 시작 경계를 확정한다.
     *
     * @param command 인증 계정과 등록할 공고 ID
     * @return 활성 상태와 저장소에서 확정한 등록 시작 시각
     * @throws MateException 식별자·계정이 유효하지 않거나 공고가 없거나 삭제된 경우
     */
    @Transactional
    override fun activate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult {
        validateIds(command.accountId, command.bidNoticeId)
        requireActiveAccount(command.accountId, lock = true)
        val registeredAt = OffsetDateTime.now(clock)
        val saved =
            lifecycle.activate(SaveAccountBidNoticeAlertCommand(command.accountId, command.bidNoticeId, registeredAt))
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${command.bidNoticeId}")
        return saved.toResult()
    }

    /**
     * 활성 계정을 잠근 뒤 최초 해제 시각만 기록해 동시·중복 요청에도 등록 이력과 시간 경계를 보존한다.
     *
     * @param command 인증 계정과 해제할 공고 ID
     * @return 비활성 상태와 마지막 등록 시작 시각. 등록 행이 없으면 시각은 null이다.
     * @throws MateException 식별자 또는 계정이 유효하지 않은 경우
     */
    @Transactional
    override fun deactivate(command: ChangeAccountBidNoticeAlertCommand): AccountBidNoticeAlertStatusResult {
        validateIds(command.accountId, command.bidNoticeId)
        requireActiveAccount(command.accountId, lock = true)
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
        requireActiveAccount(query.accountId, lock = false)
        val current = lifecycle.find(AccountBidNoticeAlertReadQuery(query.accountId, query.bidNoticeId))
        return current?.toResult() ?: AccountBidNoticeAlertStatusResult(query.bidNoticeId, false, null)
    }

    /**
     * 요청 시각을 한 번 확정하고 page와 모든 분류 count를 반복 가능한 읽기 snapshot에서 조합한다.
     * 이렇게 해야 조회 도중 등록 상태가 바뀌어도 content와 count가 서로 다른 시점을 나타내지 않는다.
     *
     * @param query 인증 계정, 조회 분류, 페이지 번호와 페이지 크기
     * @return 요청 분류의 페이지와 같은 snapshot에서 계산한 모든 분류의 공고 수
     * @throws MateException 페이지·크기 또는 계정이 유효하지 않은 경우
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getPage(query: AccountBidNoticeAlertPageQuery): AccountBidNoticeAlertPageResult {
        if (query.accountId <= 0L || query.page < 0 || query.size !in 1..100) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        requireActiveAccount(query.accountId, lock = false)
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
     * 계정이 존재하고 활성 상태인지 확인한다.
     *
     * @param accountId 확인할 계정 ID
     * @param lock true이면 같은 계정의 알림 상태 변경을 직렬화하기 위해 계정 행을 잠그고, false이면 잠금 없이 조회한다.
     * @throws MateException 계정이 없거나 비활성·삭제 상태인 경우
     */
    private fun requireActiveAccount(
        accountId: Long,
        lock: Boolean,
    ) {
        val account = if (lock) accounts.findByIdForUpdate(accountId) else accounts.findById(accountId)
        if (account == null) throw MateException(AccountErrorCode.ACCOUNT_NOT_FOUND)
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }

    /** HTTP 밖에서 호출돼도 계정·공고 식별자가 양수라는 application 경계를 유지한다. */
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
        AccountBidNoticeAlertCategoryCountsResult(total, general, corrected, closed, resultCompleted)
}
