package kr.co.mate.mate_api.application.port.input.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import java.time.Duration
import java.time.Instant

/** 준비된 추천의 전달을 실행한다. 외부 접수의 불확실성을 자동 재발송으로 해소하지 않는다. */
interface DeliverMatchedBidEmailUseCase {
    /**
     * @param limits 준비 단계와 공유하는 절대 종료 시각 및 이번 실행의 작업·저장·메일 한도
     * @return 시작·완료 기록·실패의 안전한 집계. 0건이면 보낼 작업이 없거나 예산이 끝났다.
     * 시작 확정 후에는 예산이 지나도 같은 외부 시도를 수행하고 결과만 제한 재기록한다.
     * 기존 저장 transaction이 있는 호출은 어떤 정리·확보·메일 호출보다 먼저 transaction 상태 오류로 거부한다.
     * 상위 transaction의 일시 중단만으로는 보유 잠금이 해제되지 않으므로 비활성 호출만 허용한다.
     */
    fun deliver(limits: MatchedBidEmailDeliveryLimits): MatchedBidEmailDeliveryResult
}

/** 외부 설정 binding과 분리된 실행 입력. deadline은 준비·전달마다 새로 계산하지 않는다. cleanupCount=0이면 DB 정리를 생략한다. */
class MatchedBidEmailDeliveryLimits(
    val deliveryCount: Int,
    val cleanupCount: Int,
    val deadline: Instant,
    val database: MatchedBidEmailDatabaseLimits,
    val lease: Duration,
    val staleSending: Duration,
    val origin: MatchedBidEmailOrigin,
    val from: Email,
    val maxMimeBytes: Long,
    val completionAttempts: Int = 3,
) {
    init {
        require(deliveryCount > 0 && cleanupCount >= 0)
        require(lease.toMillis() > 0 && staleSending.toMillis() > 0)
        require(maxMimeBytes > 0 && completionAttempts in 1..3)
    }
}

/**
 * 완료 기록 실패는 미발송을 뜻하지 않는다. started에는 제출 전 거절과 접수가 불명확한 시도도 포함된다.
 * recorded는 결과 저장 성공 건수이며 접수 성공 건수가 아니다. UNKNOWN·미접수도 기록에 성공하면 포함한다.
 */
data class MatchedBidEmailDeliveryResult(
    val started: Int,
    val recorded: Int,
    val failed: Int,
    val cleaned: Int,
)
