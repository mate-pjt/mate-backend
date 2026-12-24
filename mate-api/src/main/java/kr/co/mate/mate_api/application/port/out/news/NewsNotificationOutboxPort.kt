package kr.co.mate.mate_api.application.port.out.news

import java.time.OffsetDateTime
import java.util.UUID

/** 최초 발행 승인과 함께 보존할 최종 문구·내부 경로·관리 주체다. 작업 재시도 때 글에서 다시 만들지 않는다. */
data class NewsNotificationSnapshot(
    val articleId: Long,
    val requestKey: UUID,
    val title: String,
    val body: String,
    val actionPath: String,
    val publisherPrincipal: String,
    val publisherOperatorId: Long?,
)

/** 이 시점에 알림 접수를 처리할 권한과 이미 기록된 실패 횟수다. */
data class NewsNotificationClaim(
    val snapshot: NewsNotificationSnapshot,
    val token: UUID,
    val failureCount: Int,
)

/** 기존 발송 접수의 결과다. Accepted는 사용자별 전달 완료를 뜻하지 않는다. */
sealed interface NewsNotificationOutcome {
    data class Accepted(
        val dispatchId: Long,
    ) : NewsNotificationOutcome

    data object SkippedNoRecipients : NewsNotificationOutcome

    data class Retry(
        val dueAt: OffsetDateTime,
        val failureCount: Int,
    ) : NewsNotificationOutcome

    data object Failed : NewsNotificationOutcome
}

/** 게시글의 최초 발행에서 알림 접수까지 이어지는 복구 가능한 DB 작업이다. */
interface NewsNotificationOutboxPort {
    /**
     * 이미 첫 발행을 반영한 현재 게시 트랜잭션에 알림 요청을 함께 저장한다.
     * @param snapshot 최초 발행 당시 알림·사용처·승인 주체
     * @param now 대기를 시작한 서버 시각
     */
    fun enqueue(
        snapshot: NewsNotificationSnapshot,
        now: OffsetDateTime,
    )

    /**
     * 실행 가능하거나 기존 권한이 만료된 한 건을 가져온다. 발행한 지 하루가 지난 소식은 알릴 때를 놓친 것으로 보고 가져오지 않는다.
     * @param now 현재 서버 시각
     * @param leaseUntil 다른 실행이 작업을 다시 맡을 수 있는 시각
     * @param token 이번 실행의 고유한 결과 기록 권한
     * @return 처리할 행이 없으면 null
     */
    fun claim(
        now: OffsetDateTime,
        leaseUntil: OffsetDateTime,
        token: UUID,
    ): NewsNotificationClaim?

    /**
     * 아직 같은 실행 권한이 남아 있을 때만 기존 관리자 발송의 접수 결과를 저장한다.
     * @param claim 이전에 확보한 실행 권한
     * @param outcome 후속 접수·재처리 대기·종료 중 하나
     * @param now 결과를 기록한 서버 시각
     * @return 현재 실행이 결과를 남겼으면 true, 이미 다른 실행이 인수했으면 false
     */
    fun finish(
        claim: NewsNotificationClaim,
        outcome: NewsNotificationOutcome,
        now: OffsetDateTime,
    ): Boolean
}
