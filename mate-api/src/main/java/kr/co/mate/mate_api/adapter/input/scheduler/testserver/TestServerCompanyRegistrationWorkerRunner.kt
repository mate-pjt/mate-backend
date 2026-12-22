package kr.co.mate.mate_api.adapter.input.scheduler.testserver

import kr.co.mate.mate_api.adapter.input.scheduler.businessverification.BusinessRegistrationVerificationScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.companydocument.CompanyDocumentOcrScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.companyprofile.CompanyProfileEnrichmentStepScheduler
import kr.co.mate.mate_api.adapter.input.scheduler.companyregistration.AccountBusinessConnectionEnrichmentScheduler
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.SmartLifecycle
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 테스트 서버(dev)에서 회사 등록에 필요한 비동기 작업만 주기적으로 실행한다.
 *
 * 테스트 서버는 메일 발송·입찰공고 수집 같은 예약 작업이 외부로 나가지 않도록 전체 스케줄러(`mate.runtime.scheduling-enabled`)를 끈다.
 * 그러면 서류 판독, 국세청 확인, 번호 연결 보강, 회사 정보 수집도 함께 멈춰 회사 등록을 끝까지 시험할 수 없다.
 * 이 실행기는 전체 스케줄러를 켜지 않고 이 네 작업의 기존 처리기만 자체 스레드로 1초 간격으로 부른다.
 * 각 작업의 개별 스위치(`...scheduler-enabled`)가 꺼져 처리기 bean이 없으면 그 작업은 건너뛴다.
 * 운영(prod)은 기존 스케줄러가 같은 작업을 돌리므로 이 실행기를 만들지 않는다.
 */
@Component
@Profile("dev & !prod")
@ConditionalOnProperty(prefix = "mate.runtime", name = ["company-registration-workers-enabled"], havingValue = "true")
class TestServerCompanyRegistrationWorkerRunner internal constructor(
    private val workers: List<Runnable>,
    private val fixedDelay: Duration,
) : SmartLifecycle {
    @Autowired
    constructor(
        ocr: ObjectProvider<CompanyDocumentOcrScheduler>,
        verification: ObjectProvider<BusinessRegistrationVerificationScheduler>,
        connectionEnrichment: ObjectProvider<AccountBusinessConnectionEnrichmentScheduler>,
        profileEnrichment: ObjectProvider<CompanyProfileEnrichmentStepScheduler>,
    ) : this(
        workers =
            listOfNotNull(
                ocr.ifAvailable?.let { Runnable(it::process) },
                verification.ifAvailable?.let { Runnable(it::process) },
                connectionEnrichment.ifAvailable?.let { Runnable(it::process) },
                profileEnrichment.ifAvailable?.let { Runnable(it::process) },
            ),
        fixedDelay = Duration.ofSeconds(1),
    )

    @Volatile
    private var executor: ScheduledExecutorService? = null

    /** 작업마다 스레드 하나를 두어 서류 판독이 오래 걸려도 다른 작업이 밀리지 않게 한다. */
    @Synchronized
    override fun start() {
        if (executor != null || workers.isEmpty()) return
        val sequence = AtomicInteger()
        val started =
            Executors.newScheduledThreadPool(workers.size) { task ->
                Thread(task, "test-server-registration-worker-${sequence.incrementAndGet()}").apply { isDaemon = true }
            }
        workers.forEach { started.scheduleWithFixedDelay(it, 0, fixedDelay.toMillis(), TimeUnit.MILLISECONDS) }
        executor = started
    }

    /** 서버가 내려갈 때 진행 중인 처리를 기다리지 않고 멈춘다. 처리 중이던 작업은 각 작업의 회수 규칙으로 다시 잡힌다. */
    @Synchronized
    override fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    override fun isRunning(): Boolean = executor != null
}
