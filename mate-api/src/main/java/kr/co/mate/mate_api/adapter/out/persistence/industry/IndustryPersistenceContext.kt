package kr.co.mate.mate_api.adapter.out.persistence.industry

import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.ExecuteListenerProvider
import org.jooq.conf.SettingsTools
import org.jooq.impl.DSL
import org.springframework.boot.jooq.autoconfigure.ExceptionTranslatorExecuteListener
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.TransientDataAccessResourceException

/**
 * 업종 원문·DB 오류 자유문이 framework 로그에 먼저 노출되지 않도록 실행 설정만 복제한다.
 * Spring connection/transaction provider는 유지하므로 기존 transaction에 참여한다.
 * @receiver application에 주입된 공유 DB 실행 환경
 * @return bind 값·조회 행·SQLException cause를 출력하지 않는 업종 전용 실행 환경
 */
internal fun DSLContext.privateIndustryContext(): DSLContext =
    DSL.using(
        configuration().derive(SettingsTools.clone(settings()).withExecuteLogging(false)).apply {
            set(
                *executeListenerProviders()
                    .map { original ->
                        ExecuteListenerProvider {
                            val listener = original.provide()
                            if (listener is ExceptionTranslatorExecuteListener) IndustrySafeSqlFailureListener() else listener
                        }
                    }.toTypedArray(),
            )
        },
    )

/** SQLSTATE만 분류하고 메시지·원인·bind 값을 공통 worker나 HTTP logger로 전달하지 않는다. */
private class IndustrySafeSqlFailureListener : ExecuteListener {
    /**
     * DB 제약 오류만 영구 무결성 실패로 구분하고 나머지는 공통 기술 retry에 맡긴다.
     * @param ctx 실패한 업종 SQL 실행. SQL 문자열·DB 자유문은 읽지 않는다.
     */
    override fun exception(ctx: ExecuteContext) {
        val state = ctx.sqlException()?.sqlState ?: return
        ctx.exception(
            if (state.startsWith("23")) {
                DataIntegrityViolationException("INDUSTRY_DATA_INTEGRITY_FAILURE")
            } else {
                TransientDataAccessResourceException("INDUSTRY_PROCESSING_TECHNICAL_FAILURE")
            },
        )
    }
}
