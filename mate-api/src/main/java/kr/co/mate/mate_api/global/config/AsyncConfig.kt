package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.boot.task.SimpleAsyncTaskExecutorBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.scheduling.annotation.EnableAsync

/**
 * Mate 내부 비동기 작업 실행기를 구성한다.
 *
 * source payload 정규화는 virtual thread에서 실행하되 DB connection보다 많은 작업이 동시에 진입하지 않도록
 * 별도 executor에 동시 실행 제한을 둔다. 한도를 넘긴 작업은 이후 recovery scheduler가 DB 상태를 보고 복구한다.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
class AsyncConfig {
    @Bean(SOURCE_PAYLOAD_TASK_EXECUTOR)
    fun sourcePayloadTaskExecutor(
        builder: SimpleAsyncTaskExecutorBuilder,
        properties: SourcePayloadProperties,
    ): AsyncTaskExecutor =
        builder
            .virtualThreads(true)
            .threadNamePrefix("source-payload-")
            .concurrencyLimit(properties.asyncConcurrency)
            .rejectTasksWhenLimitReached(true)
            .build()

    companion object {
        const val SOURCE_PAYLOAD_TASK_EXECUTOR = "sourcePayloadTaskExecutor"
    }
}
