package kr.co.mate.mate_api.application.service.matchedbidemail

import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailAttempt
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailClaim
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDeliveryPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.application.port.out.notificationemail.NotificationEmailSettingPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailRetryDecision
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** 외부 호출과 분리하여 확보·시작·완료를 각각 짧게 commit한다. 이 클래스는 메일 경계에 의존하지 않는다. */
@Service
@Transactional(propagation = Propagation.REQUIRES_NEW)
class MatchedBidEmailDeliveryTransactionService(
    private val delivery: MatchedBidEmailDeliveryPort,
    private val accounts: AccountPort,
    private val recipients: NotificationEmailSettingPort,
    private val clock: Clock,
) {
    /**
     * @param limits 과거 시작 작업과 미시작 만료 작업 정리의 DB·개수·시간 한도
     * @return 정리한 작업 수. 정리 한도가0이거나 공유 예산이 끝났으면 DB를 호출하지 않고0을 반환한다.
     * DB 실패는 전파하며 다음 실행에서 다시 정리할 수 있다.
     */
    fun cleanup(limits: MatchedBidEmailDeliveryLimits): Int {
        if (limits.cleanupCount == 0 || !clock.instant().isBefore(limits.deadline)) return 0
        delivery.limit(limits.database)
        return delivery.cleanup(clock.instant(), limits.staleSending, limits.cleanupCount)
    }

    /**
     * @param limits 최신 회차 작업의 DB·확보 기간·공유 예산
     * @param excludedIds 이번 실행에서 이미 확보한 작업 식별자
     * @return 아직 시작하지 않은 작업 권한. 예산 종료·대상 부재면 null이며 DB 실패는 전파한다.
     */
    fun claim(
        limits: MatchedBidEmailDeliveryLimits,
        excludedIds: Set<Long>,
    ): MatchedBidEmailClaim? {
        val now = clock.instant()
        if (!now.isBefore(limits.deadline)) return null
        delivery.limit(limits.database)
        return delivery.claim(MatchedBidEmailWindow.latestAt(now), now, limits.lease, excludedIds)
    }

    /**
     * @param claimed 확보 단계에서 받은 아직 미시작인 작업 권한
     * @param limits 현재 수신처·공개 항목 확인과 시작 확정에 적용할 한도 및 발신 정보
     * @return commit 후 한 번만 외부에 제출할 시도. 권한 만료·예산 종료·발송 제외면 null
     * DB·저장 형식 오류는 전파하며 시작 확정 전체를 rollback한다.
     */
    fun begin(
        claimed: MatchedBidEmailClaim,
        limits: MatchedBidEmailDeliveryLimits,
    ): MatchedBidEmailAttempt? {
        delivery.limit(limits.database)
        // 수신처 변경과 같은 계정 잠금을 먼저 잡고, 아직 우리가 시작할 수 있는 작업인지 확인한다.
        val account = accounts.findByIdForUpdate(claimed.accountId)
        val claim = delivery.lockClaim(claimed) ?: return null
        var now = clock.instant()
        if (!claim.window.canStartAt(now)) {
            delivery.closeUnstarted(claim, MatchedBidEmailJobStatus.EXPIRED, now)
            return null
        }
        if (!now.isBefore(limits.deadline) || !now.isBefore(claim.expiresAt)) return null
        if (account == null || account.status != AccountStatus.ACTIVE || account.deletedAt != null || !delivery.isEnabled(account.id)) {
            delivery.closeUnstarted(claim, MatchedBidEmailJobStatus.INELIGIBLE, now)
            return null
        }

        // 현재 선택된 인증 주소와 아직 공개된 카드만 조합한다. 추천 조건·표시 내용은 다시 계산하지 않는다.
        val setting = recipients.findByAccountId(account.id)
        val recipient =
            when (setting?.recipientType ?: NotificationEmailRecipientType.SIGNUP_EMAIL) {
                NotificationEmailRecipientType.SIGNUP_EMAIL -> account.email
                NotificationEmailRecipientType.ALTERNATE_EMAIL -> setting?.alternateEmail
            }
        if (recipient == null) {
            delivery.closeUnstarted(claim, MatchedBidEmailJobStatus.INELIGIBLE, clock.instant())
            return null
        }
        val visible = delivery.visibleCards(claim.jobId)
        now = clock.instant()
        if (!claim.window.canStartAt(now)) {
            delivery.closeUnstarted(claim, MatchedBidEmailJobStatus.EXPIRED, now)
            return null
        }
        if (!now.isBefore(limits.deadline) || !now.isBefore(claim.expiresAt)) return null
        if (visible.cards.isEmpty()) {
            delivery.closeUnstarted(claim, MatchedBidEmailJobStatus.SKIPPED_EMPTY, now)
            return null
        }
        // 시도와 실제 내용을 함께 확정한다. 이 commit 이후에는 시간 경과를 미접수로 되돌리지 않는다.
        val payload =
            MatchedBidEmailPayload(
                recipient,
                limits.from,
                limits.origin,
                visible.cards,
                claim.window.deliveryDate,
                visible.listings,
            )
        return delivery.begin(claim, payload, now)
    }

    /**
     * @param attempt 이미 수행한 동일 외부 시도
     * @param outcome 해당 시도에서 확인한 접수 결과와 저장할 안전한 원인
     * @param decision 최초 결과 관찰 시 계산한 상태. 기록 재시도 중 다시 계산하지 않는다.
     * @param observedAt 최초 결과 관찰 시각
     * @param limits 완료 저장에만 적용하는 DB 한도. 전체 예산 경과 후에도 이미 시작한 결과는 기록한다.
     * @return 동일 결과 기록 성공은 true, 권한 불일치·허용하지 않는 늦은 결과는 false. DB 실패는 전파한다.
     */
    fun finish(
        attempt: MatchedBidEmailAttempt,
        outcome: MatchedBidEmailMailResult,
        decision: MatchedBidEmailRetryDecision,
        observedAt: Instant,
        limits: MatchedBidEmailDatabaseLimits,
    ): Boolean {
        delivery.limit(limits)
        return delivery.finish(attempt, outcome, decision, observedAt)
    }
}
