package kr.co.mate.mate_api.application.port.input.matchedbidemail

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import java.time.Duration

/** 하루치 준비와 전달을 하나의 실행 예산 아래 조합하는 입력 경계다. */
interface ProcessMatchedBidEmailUseCase {
    /**
     * @param command 검증된 실행 한도와 서비스 원점·발신 주소. 개인별 발송 시각은 받지 않는다.
     * @return 기존 전달→신규 준비→잔여 전달의 안전한 집계. 기록 수는 접수 성공 수가 아니다.
     * 기존 transaction 안에서 호출하면 모든 처리 전에 transaction 상태 오류로 거부한다.
     * 단계 실패는 집계하고 남은 시간의 다음 단계를 진행한다. 이미 확정한 외부 호출은 예산으로 강제 취소하지 않는다.
     */
    fun process(command: ProcessMatchedBidEmailCommand): MatchedBidEmailProcessResult
}

/** 입력 adapter가 설정을 검증한 후 만드는 실행 요청이다. 주소는 자동 진단 문자열에 포함하지 않는다. */
class ProcessMatchedBidEmailCommand(
    val limits: MatchedBidEmailProcessLimits,
    val origin: MatchedBidEmailOrigin,
    val from: Email,
)

/**
 * 한 번의 실행에서 처리할 작업 수·시간·크기 상한이다. 추천 카드 수를 잘라내는 한도가 아니다.
 * 잘못된 값은 생성 시 거부하여 설정과 직접 호출이 같은 제한을 사용한다.
 * 이미 시작한 마지막 호출의 완료 기록은 전체 예산 이후에도 허용되므로 executionBudget은 강제 취소 시간이 아니다.
 */
class MatchedBidEmailProcessLimits(
    val accountCount: Int = 25,
    val preparationCount: Int = 25,
    val deliveryCount: Int = 10,
    val cleanupCount: Int = 25,
    val candidateChunkSize: Int = 100,
    val executionBudget: Duration = Duration.ofSeconds(30),
    val statementTimeout: Duration = Duration.ofSeconds(10),
    val lockTimeout: Duration = Duration.ofSeconds(2),
    val lease: Duration = Duration.ofMinutes(1),
    val staleSending: Duration = Duration.ofMinutes(2),
    val maxMimeBytes: Long = 5L * 1024 * 1024,
    val completionAttempts: Int = 3,
) {
    init {
        require(accountCount in 1..1000 && preparationCount in 1..1000 && candidateChunkSize in 1..1000)
        require(deliveryCount in 1..100 && cleanupCount in 1..1000)
        require(executionBudget >= Duration.ofMillis(1) && executionBudget <= Duration.ofSeconds(30))
        require(lockTimeout >= Duration.ofMillis(1) && lockTimeout <= statementTimeout && statementTimeout <= executionBudget)
        require(lease >= executionBudget && lease <= Duration.ofMinutes(5))
        require(staleSending >= lease && staleSending <= Duration.ofMinutes(10))
        require(maxMimeBytes in 1..(5L * 1024 * 1024) && completionAttempts in 1..3)
    }
}

/** 개인정보 없는 실행 결과다. 단계 호출 자체 실패와 계정별 실패를 구별하고 예산 소진은 오류로 단정하지 않는다. */
data class MatchedBidEmailProcessResult(
    val prepared: Int,
    val preparationFailed: Int,
    val failureRecordingFailed: Int,
    val started: Int,
    val recorded: Int,
    val deliveryFailed: Int,
    val cleaned: Int,
    val stageFailed: Int,
    val budgetExhausted: Boolean,
)
