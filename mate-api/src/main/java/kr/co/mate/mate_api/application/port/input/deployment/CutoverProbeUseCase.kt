package kr.co.mate.mate_api.application.port.input.deployment

/** 구 writer를 멈춘 뒤 새 writer가 승계하지 못하는 업종 작업이 남았는지 확인한다. */
fun interface CutoverProbeUseCase {
    /**
     * 저장 이력을 바꾸지 않고 한 snapshot의 호환성만 판정한다. safe는 다른 writer의 부재를 보증하지 않는다.
     * @param request Infra가 확인한 현재 세대와 후보 이미지의 세대
     * @return legacy/v2 미완료 작업이 0이면 safe, 하나 이상이면 busy이며 입력 세대를 그대로 되돌린다
     * @throws CutoverProbeFailure 지원하지 않는 세대·schema·모순된 이력·조회 실패로 안전을 입증하지 못한 경우
     */
    fun probe(request: CutoverProbeRequest): CutoverProbeResult
}

/** from은 DB 추정값이 아니라 Infra ledger의 신뢰 입력이다. 후보 1에 대한 0→1/V128, 1→1/V129만 지원한다. */
data class CutoverProbeRequest(
    val fromWriterEpoch: Int,
    val toWriterEpoch: Int,
)

/** current/run/삭제/retry 시점과 무관한 legacy/v2 nonterminal 고유 Job 수를 담는다. */
data class CutoverProbeResult(
    val request: CutoverProbeRequest,
    val incompatibleNonterminal: Long,
) {
    val status: String = if (incompatibleNonterminal == 0L) "safe" else "busy"
}

/** 유한 진단 process 전용 공개 오류다. 원래 예외·설정값·SQL·원문은 보유하지 않는다. */
class CutoverProbeFailure(
    val code: CutoverProbeError,
) : RuntimeException(code.name, null, false, false)

/** stderr에 노출해도 되는 고정 분류만 정의한다. */
enum class CutoverProbeError {
    CUTOVER_PROBE_INVALID_INPUT,
    CUTOVER_PROBE_UNSUPPORTED_CONTRACT,
    CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE,
    CUTOVER_PROBE_SCHEMA_UNSUPPORTED,
    CUTOVER_PROBE_INCONSISTENT_HISTORY,
    CUTOVER_PROBE_DATABASE_UNAVAILABLE,
    CUTOVER_PROBE_TIMEOUT,
    CUTOVER_PROBE_INTERNAL_FAILURE,
}
