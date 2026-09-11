package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaimPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecoveryPort
import kr.co.mate.mate_api.global.config.properties.AdminNotificationProperties
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 후보 읽기·만료 회수·새 처리권은 각각 독립 거래다. 실행 전체의 예산 판단은 호출자가 소유한다. */
@Service
class AdminNotificationClaimService(
    private val transactions: AdminNotificationTransactions,
    private val claims: AdminNotificationClaimPort,
    private val recovery: AdminNotificationRecoveryPort,
    private val properties: AdminNotificationProperties,
    private val clock: Clock,
) {
    /**
     * 현재 시각의 후보를 읽는다.
     * @param remainingMillis 후보 탐색에 쓸 전체 실행의 남은 양수 밀리초
     * @return 최대 설정 한도(50)의 발송 ID. 없으면 빈 목록
     * DB/거래 실패는 전파한다.
     */
    fun candidates(remainingMillis: Long): List<Long> =
        transactions.execute(true, remainingMillis) { claims.candidates(OffsetDateTime.now(clock), properties.candidateLimit, it) }

    /**
     * 만료된 처리권을 별도 거래로 회수한다.
     * @param dispatchId 후보 발송 ID
     * @param remainingMillis 새 처리 전 만료 회수에 쓸 실행의 남은 양수 밀리초
     * @return commit된 실제 회수 수. 만료 없음/잠금 경쟁이면 0
     * 거래 응답 실패는 결과 불명확할 수 있으며 이후 현재 상태로 다시 회수한다.
     */
    fun expire(
        dispatchId: Long,
        remainingMillis: Long,
    ): Long = transactions.execute(false, remainingMillis) { recovery.expire(dispatchId, properties.recipientBatchSize, it) }

    /**
     * 새 처리권을 독립 거래로 확보한다.
     * @param dispatchId 이번 실행 예산 안에 선택한 후보 ID
     * @param remainingMillis 처리권 확보 거래의 상한으로 사용할 실행의 남은 양수 밀리초
     * @return commit된 최대200명 처리권. 처리할 행/잠금이 없으면 빈 목록
     * commit 응답이 유실되면 확보 여부가 불명확하므로 lease 회수가 복구한다.
     */
    fun claim(
        dispatchId: Long,
        remainingMillis: Long,
    ): AdminNotificationClaim =
        transactions.execute(false, remainingMillis) { claims.claim(dispatchId, properties.recipientBatchSize, properties.claimLease, it) }
}
