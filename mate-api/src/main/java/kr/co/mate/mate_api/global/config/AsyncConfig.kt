package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.adapter.input.web.bid.BidNoticeAttachmentStreamingCallableInterceptor
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.scheduling.annotation.EnableAsync
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

/**
 * Mate 내부 비동기 작업 실행기를 구성한다.
 *
 * 나라장터 원문 JSON, Airflow 호출, 회사 소속 메일은 전용 bounded 실행기로 작업 수를 제한한다.
 * Spring MVC 비동기 응답은 Boot가 구성한 virtual-thread `applicationTaskExecutor`를 사용한다.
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

    /**
     * 메일 서버를 기다리는 동안 요청이 DB 연결을 쥐고 있지 않게 한다.
     *
     * 대기열이 차도 요청 스레드에서 보내지 않고 그 메일을 거절한다. 거절은 커밋 뒤에 일어나 로그에만 남고 요청은 성공한다.
     * 초대 메일은 발송 대기 기록이 남아 관리자가 다시 보낼 수 있고, 승인 메일은 발송 실패와 같이 앱 알림만 남는다.
     */
    @Bean(COMPANY_MEMBERSHIP_MAIL_TASK_EXECUTOR)
    fun companyMembershipMailTaskExecutor(): AsyncTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            corePoolSize = 2
            maxPoolSize = 2
            queueCapacity = 100
            setThreadNamePrefix("company-membership-mail-")
            setWaitForTasksToCompleteOnShutdown(true)
            setAwaitTerminationSeconds(EXECUTOR_SHUTDOWN_WAIT_SECONDS)
            initialize()
        }

    /** Boot의 MVC 비동기 실행기 설정은 유지하고 첨부파일 자원 정리 interceptor만 등록한다. */
    @Bean
    fun mvcAsyncConfigurer(attachmentStreamingInterceptor: BidNoticeAttachmentStreamingCallableInterceptor): MvcAsyncConfig =
        MvcAsyncConfig(attachmentStreamingInterceptor)

    companion object {
        const val SOURCE_PAYLOAD_TASK_EXECUTOR = "sourcePayloadTaskExecutor"
        const val AIRFLOW_TRIGGER_TASK_EXECUTOR = "airflowTriggerTaskExecutor"
        const val COMPANY_MEMBERSHIP_MAIL_TASK_EXECUTOR = "companyMembershipMailTaskExecutor"
        private const val EXECUTOR_SHUTDOWN_WAIT_SECONDS = 30
    }
}
