package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationClaim
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDeliveryPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecoveryPort
import org.springframework.stereotype.Service

/** 전달과 실패 기록을 서로 다른 거래로 분리해 rollback된 알림이 전달 완료로 남지 않게 한다. */
@Service
class AdminNotificationDeliveryService(
    private val transactions: AdminNotificationTransactions,
    private val delivery: AdminNotificationDeliveryPort,
    private val recovery: AdminNotificationRecoveryPort,
) {
    /**
     * 이미 확보한 묶음을 서버 알림으로 저장한다.
     * @param claim 앞선 거래에서 commit된 처리권
     * @return commit된 실제 전달 전이 수. 처리권이 오래됐으면 0
     * DB 실패는 rollback되고 commit 응답 예외는 결과 불명확할 수 있다.
     */
    fun deliver(claim: AdminNotificationClaim): Long = transactions.execute(false) { delivery.deliver(claim, it) }

    /**
     * 실패한 전달의 현재 상태와 token을 다시 검사한다.
     * @param claim 전달을 시도했던 처리권
     * @return commit된 실제 실패/대기 전이 수. 이미 완료/회수됐으면 0
     * 기록 실패는 숨기지 않으며 lease 회수가 이어받는다.
     */
    fun fail(claim: AdminNotificationClaim): Long = transactions.execute(false) { recovery.fail(claim, it) }
}
