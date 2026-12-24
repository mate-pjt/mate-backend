package kr.co.mate.mate_api.application.service.news

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.input.news.ProcessNewsNotificationsUseCase
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationClaim
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutboxPort
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutcome
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 글 저장과 분리된 거래에서 기존 관리자 발송을 접수하고, 다시 시작해도 같은 UUID로 이어서 처리한다. */
@Service
class ProcessNewsNotificationsService(
    private val outbox: NewsNotificationOutboxPort,
    private val dispatch: AdminNotificationDispatchUseCase,
    private val clock: Clock,
) : ProcessNewsNotificationsUseCase {
    private val log = LoggerFactory.getLogger(ProcessNewsNotificationsService::class.java)

    override fun processNext(): Boolean {
        val now = OffsetDateTime.now(clock)
        // 실행권을 먼저 저장한 뒤 별도 거래에서 기존 발송 시스템에 명단 확정을 요청한다.
        val claim = outbox.claim(now, now.plusMinutes(2), UUID.randomUUID()) ?: return false
        val outcome = confirm(claim)
        // 접수 commit 후 서버가 끊기면 기존 UUID로 재요청한다. 다른 실행이 넘겨받았다면 뒤늦은 결과는 버린다.
        val recorded = outbox.finish(claim, outcome, OffsetDateTime.now(clock))
        if (recorded && outcome == NewsNotificationOutcome.Failed) {
            AppLog.error(log, "news_notification_permanent_failure", "articleId=${claim.snapshot.articleId}")
        }
        return true
    }

    /** 명단 없음은 접수 거래에서 이미 되돌아온 뒤 종료한다. 일시적인 DB 오류만 간격을 두고 재요청한다. */
    private fun confirm(claim: NewsNotificationClaim): NewsNotificationOutcome {
        val saved = claim.snapshot
        return try {
            val result =
                dispatch.confirm(
                    ConfirmAdminNotificationCommand(
                        requestKey = saved.requestKey,
                        target = AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS),
                        content = AdminNotificationContent(saved.title, saved.body, saved.actionPath),
                        templateReference = null,
                        actor = AdminNotificationActor(saved.publisherPrincipal, saved.publisherOperatorId),
                    ),
                )
            NewsNotificationOutcome.Accepted(result.dispatch.summary.dispatchId)
        } catch (failure: MateException) {
            if (failure.errorCode == AdminNotificationErrorCode.EMPTY_RECIPIENTS) {
                NewsNotificationOutcome.SkippedNoRecipients
            } else {
                NewsNotificationOutcome.Failed
            }
        } catch (failure: RuntimeException) {
            retry(claim).also {
                AppLog.warn(
                    log,
                    "news_notification_retry_scheduled",
                    "articleId=${saved.articleId} failureCount=${it.failureCount} exceptionType=${failure.javaClass.simpleName}",
                )
            }
        }
    }

    /** 중복 부하를 막기 위해 기다리는 시간을 늘리되, 실행 실패 뒤에도 분당 일정한 빈도로 다시 확인한다. */
    private fun retry(claim: NewsNotificationClaim): NewsNotificationOutcome.Retry {
        val failures = (claim.failureCount + 1).coerceAtMost(10)
        val seconds = (10L shl (failures - 1)).coerceAtMost(600)
        return NewsNotificationOutcome.Retry(OffsetDateTime.now(clock).plusSeconds(seconds), failures)
    }
}
