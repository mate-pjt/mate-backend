package kr.co.mate.mate_api.application.port.input.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import java.time.Instant

/** 최신 회차 후보와 계정별 추천을 준비한다. 메일 전송·스케줄러·설정 binding은 호출자의 별도 책임이다. */
fun interface PrepareMatchedBidEmailUseCase {
    /**
     * 영구 PENDING 생성 위치와 계정별 추천 완료를 구별하고 실패 계정만 다음 실행에서 복구한다.
     * @param limits 한 실행의 계정 생성·준비 수와 공유 종료 시각, DB 한도. 이미 시작한 DB 작업을 강제 취소하는 예산은 아니다.
     * @return 최신 회차와 이번 실행의 준비 집계. null 회차는 공유 예산이 이미 끝났거나 잠금 대기 중 회차가 만료된 경우다.
     * 계정 준비 오류는 안전한 집계로 돌려주며 다른 READY를 전송하지 말라는 뜻이 아니다.
     * 회차/열거 저장 자체의 실패는 호출 실패로 전달한다. 추천 준비 완료 전 일부 카드만 저장하지 않는다.
     */
    fun prepare(limits: MatchedBidEmailPreparationLimits): MatchedBidEmailPreparationResult
}

/**
 * 속도 제어 입력이며 개인 추천 결과를 잘라내는 상한이 아니다. candidateChunkSize만큼 반복해 모든 후보를 검사한다.
 * deadline은 준비와 전달을 시작한 상위 호출자가 한 번 정한 절대 종료 시각이다. 단계마다 예산을 새로 시작하지 않는다.
 */
data class MatchedBidEmailPreparationLimits(
    val accountCount: Int,
    val preparationCount: Int,
    val candidateChunkSize: Int,
    val deadline: Instant,
    val database: MatchedBidEmailDatabaseLimits,
) {
    init {
        require(accountCount > 0 && preparationCount > 0 && candidateChunkSize > 0) { "준비 실행 한도는 양수여야 합니다." }
    }
}

/** 개인정보 없이 회차 ID와 준비 결과만 돌려준다. failed는 PENDING으로 남은 계정 준비 실패 수다. */
data class MatchedBidEmailPreparationResult(
    val campaignId: Long?,
    val prepared: Int,
    val failed: Int,
    val failureRecordingFailed: Int,
)
