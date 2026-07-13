package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.global.config.AsyncConfig
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.stereotype.Service

/**
 * 나라장터 원문 처리 Job ID를 bounded queue에 제출하는 공통 dispatcher다.
 *
 * 대기열 거부 예외는 원문 저장 commit 이후 event listener가 잡아 접수 성공과 비동기 제출 실패를 분리한다.
 */
@Service
class NaraSourcePayloadJobDispatcher(
    @param:Qualifier(AsyncConfig.SOURCE_PAYLOAD_TASK_EXECUTOR)
    private val taskExecutor: AsyncTaskExecutor,
    private val coordinator: NaraSourcePayloadJobCoordinator,
) {
    /** JSON 대신 작은 Job ID만 실행기에 전달한다. */
    fun dispatch(jobId: Long) {
        taskExecutor.execute { coordinator.process(jobId) }
    }
}
