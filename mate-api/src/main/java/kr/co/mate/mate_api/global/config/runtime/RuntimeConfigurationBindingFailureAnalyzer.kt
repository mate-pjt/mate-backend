package kr.co.mate.mate_api.global.config.runtime

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer
import org.springframework.boot.diagnostics.FailureAnalysis
import org.springframework.core.Ordered

/** 서버 전용 바인딩 경계가 만든 오류만 처리하여 기본 Binder 진단의 값 출력을 피한다. */
class RuntimeConfigurationBindingFailureAnalyzer :
    AbstractFailureAnalyzer<RuntimeConfigurationBindingException>(),
    Ordered {
    /** @return 기본 바인딩 분석기보다 먼저 안전한 진단을 선택하는 순서 */
    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    /**
     * 원본 BindException의 값·origin·description 대신 안전 경계에서 만든 키만 보고한다.
     * @param rootFailure 상위 시작 실패이며 원문이나 원인 체인을 출력하지 않는다
     * @param cause 서버 전용 advisor가 만든 값 없는 바인딩 실패
     * @return debug 로그에도 원본 예외가 연결되지 않는 실패 안내
     */
    override fun analyze(
        rootFailure: Throwable,
        cause: RuntimeConfigurationBindingException,
    ): FailureAnalysis =
        FailureAnalysis(
            "런타임 설정 바인딩 오류: ${cause.propertyName}",
            "해당 설정의 형식과 필수값을 확인하세요. 비밀값은 로그에 출력하지 마세요.",
            cause,
        )
}
