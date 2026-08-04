package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.scheduling.annotation.EnableAsync
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * Mate 내부 비동기 작업 실행기를 구성한다.
 *
 * 나라장터 원문 JSON 처리는 고정된 worker와 bounded queue를 사용해 DB 작업 진입량과 JVM 대기 작업 수를 함께 제한한다.
 * 대기열에서 거부된 Job은 DB에 남아 이후 recovery scheduler가 다시 제출한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
class AsyncConfig {
    @Bean(SOURCE_PAYLOAD_TASK_EXECUTOR)
    fun sourcePayloadTaskExecutor(properties: SourcePayloadProperties): AsyncTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            corePoolSize = properties.asyncConcurrency
            maxPoolSize = properties.asyncConcurrency
            queueCapacity = properties.asyncQueueCapacity
            setThreadNamePrefix("source-payload-")
            setWaitForTasksToCompleteOnShutdown(true)
            setAwaitTerminationSeconds(EXECUTOR_SHUTDOWN_WAIT_SECONDS)
            initialize()
        }

    @Bean(AIRFLOW_TRIGGER_TASK_EXECUTOR)
    fun airflowTriggerTaskExecutor(): AsyncTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            corePoolSize = 2
            maxPoolSize = 2
            queueCapacity = 100
            setThreadNamePrefix("airflow-trigger-")
            setWaitForTasksToCompleteOnShutdown(true)
            setAwaitTerminationSeconds(EXECUTOR_SHUTDOWN_WAIT_SECONDS)
            initialize()
        }

    companion object {
        const val SOURCE_PAYLOAD_TASK_EXECUTOR = "sourcePayloadTaskExecutor"
        const val AIRFLOW_TRIGGER_TASK_EXECUTOR = "airflowTriggerTaskExecutor"
        private const val EXECUTOR_SHUTDOWN_WAIT_SECONDS = 30
    }
}
