package kr.co.mate.mate_api.adapter.out.persistence.feedback

import kr.co.mate.mate_api.application.port.out.feedback.FeedbackPersistencePort
import kr.co.mate.mate_api.generated.jooq.tables.references.FEEDBACK_SUBMISSIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.ExecuteListener
import org.jooq.ExecuteListenerProvider
import org.jooq.conf.SettingsTools
import org.jooq.exception.DataAccessException
import org.jooq.impl.DSL
import org.springframework.boot.jooq.autoconfigure.ExceptionTranslatorExecuteListener
import org.springframework.stereotype.Repository
import java.util.UUID
import org.springframework.dao.DataAccessException as SpringDataAccessException

/** 동시 제출은 계정과 접수 키의 기본 키로 직렬화하고, 첫 제출 내용과 시각은 변경하지 않는다. */
@Repository
class FeedbackPersistenceAdapter(
    dsl: DSLContext,
) : FeedbackPersistencePort {
    // 이 저장소에서만 바인딩 값의 디버그 출력과 DB 예외 원문 로깅을 막고 기존 트랜잭션은 유지한다.
    private val privateDsl =
        DSL.using(
            dsl.configuration().derive(SettingsTools.clone(dsl.settings()).withExecuteLogging(false)).apply {
                set(
                    *executeListenerProviders()
                        .map { original ->
                            ExecuteListenerProvider {
                                val listener = original.provide()
                                if (listener is ExceptionTranslatorExecuteListener) object : ExecuteListener {} else listener
                            }
                        }.toTypedArray(),
                )
            },
        )

    override fun save(
        accountId: Long,
        requestId: UUID,
        message: String,
    ): Boolean =
        try {
            val submissions = FEEDBACK_SUBMISSIONS
            val inserted =
                privateDsl
                    .insertInto(submissions)
                    .set(submissions.ACCOUNT_ID, accountId)
                    .set(submissions.REQUEST_ID, requestId)
                    .set(submissions.MESSAGE, message)
                    .onConflict(submissions.ACCOUNT_ID, submissions.REQUEST_ID)
                    .doNothing()
                    .execute()
            inserted == 1 ||
                privateDsl.fetchExists(
                    submissions,
                    submissions.ACCOUNT_ID
                        .eq(accountId)
                        .and(submissions.REQUEST_ID.eq(requestId))
                        .and(submissions.MESSAGE.eq(message)),
                )
        } catch (_: DataAccessException) {
            // 저장 오류에 들어 있을 수 있는 계정과 의견 원문을 공통 예외 로그에 전달하지 않는다.
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        } catch (_: SpringDataAccessException) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
}
