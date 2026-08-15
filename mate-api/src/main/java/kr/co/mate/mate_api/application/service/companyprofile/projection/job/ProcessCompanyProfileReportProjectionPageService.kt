package kr.co.mate.mate_api.application.service.companyprofile.projection.job

import kr.co.mate.mate_api.application.port.input.companyprofile.ProcessCompanyProfileReportProjectionPageUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionTargetPort
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileProjectionMetricOutcome
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileWorkerMetrics
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionCompanyFailure
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionJobClaim
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileReportProjectionPageResult
import kr.co.mate.mate_api.global.config.properties.CompanyProfileReportProjectionWorkerProperties
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.UUID

/** transaction 밖에서 bounded target page를 읽고 기존 회사별 projection transaction을 순차 호출한다. */
@Service
class ProcessCompanyProfileReportProjectionPageService(
    private val transactionService: CompanyProfileReportProjectionJobTransactions,
    private val targetPort: CompanyProfileReportProjectionTargetPort,
    private val projectionUseCase: ProjectCompanyProfileFromReportUseCase,
    private val classifier: CompanyProfileReportProjectionOutcomeClassifier,
    private val properties: CompanyProfileReportProjectionWorkerProperties,
    private val metrics: CompanyProfileWorkerMetrics,
) : ProcessCompanyProfileReportProjectionPageUseCase {
    private val workerId: UUID = UUID.randomUUID()

    override fun processNext(): Boolean {
        val sample = metrics.start()
        if (transactionService.recoverOneExpired()) {
            metrics.recordProjectionPage(sample, CompanyProfileProjectionMetricOutcome.RECOVERED)
            return true
        }
        val claim = transactionService.claimNext(workerId) ?: return false
        return try {
            val page = processPage(claim)
            val advanced = transactionService.advance(claim, page)
            val outcome =
                if (advanced) {
                    CompanyProfileProjectionMetricOutcome.PROCESSED
                } else {
                    CompanyProfileProjectionMetricOutcome.DISCARDED
                }
            val durationMillis =
                metrics.recordProjectionPage(
                    sample,
                    outcome,
                    page.processedCompanyCount.takeIf { advanced } ?: 0,
                    page.failedCompanyCount.takeIf { advanced } ?: 0,
                )
            AppLog.info(
                log,
                "COMPANY_PROFILE_REPORT_PROJECTION_PAGE_COMPLETED",
                "jobId=${claim.jobId}, snapshotId=${claim.snapshotId}, outcome=${outcome.tagValue}, " +
                    "processedCount=${page.processedCompanyCount.takeIf { advanced } ?: 0}, " +
                    "failedCount=${page.failedCompanyCount.takeIf { advanced } ?: 0}, durationMs=$durationMillis",
            )
            true
        } catch (exception: RuntimeException) {
            val durationMillis = metrics.recordProjectionPage(sample, CompanyProfileProjectionMetricOutcome.EXCEPTION)
            AppLog.warn(
                log,
                "COMPANY_PROFILE_REPORT_PROJECTION_PAGE_FAILED",
                "jobId=${claim.jobId}, snapshotId=${claim.snapshotId}, processedCount=0, failedCount=0, " +
                    "durationMs=$durationMillis, exceptionType=${exception.javaClass.simpleName}",
            )
            transactionService.failAttempt(claim)
            true
        }
    }

    private fun processPage(claim: CompanyProfileReportProjectionJobClaim): CompanyProfileReportProjectionPageResult {
        val targets =
            targetPort.findActiveRegisteredCompanyIds(
                afterCompanyId = claim.cursorCompanyId,
                upperBoundCompanyId = claim.targetCompanyIdUpperBound,
                limit = properties.pageSize,
            )
        val failures = mutableListOf<CompanyProfileReportProjectionCompanyFailure>()
        var processed = 0
        targets.forEach { companyId ->
            try {
                val result =
                    projectionUseCase.project(
                        ProjectCompanyProfileFromReportCommand(
                            snapshotId = claim.snapshotId,
                            companyId = companyId,
                        ),
                    )
                when (classifier.classify(result)) {
                    CompanyProfileReportProjectionCompanyOutcome.PROCESSED,
                    CompanyProfileReportProjectionCompanyOutcome.BENIGN_SKIP,
                    -> processed++

                    CompanyProfileReportProjectionCompanyOutcome.SOURCE_ANOMALY,
                    CompanyProfileReportProjectionCompanyOutcome.RETRY_PAGE,
                    -> error("Unexpected result classification")
                }
            } catch (exception: RuntimeException) {
                when (classifier.classify(exception)) {
                    CompanyProfileReportProjectionCompanyOutcome.SOURCE_ANOMALY ->
                        failures +=
                            CompanyProfileReportProjectionCompanyFailure(
                                companyId = companyId,
                                code = SOURCE_ANOMALY_FAILURE,
                            )

                    CompanyProfileReportProjectionCompanyOutcome.RETRY_PAGE -> throw exception
                    CompanyProfileReportProjectionCompanyOutcome.PROCESSED,
                    CompanyProfileReportProjectionCompanyOutcome.BENIGN_SKIP,
                    -> throw exception
                }
            }
        }
        val nextCursor =
            if (targets.size < properties.pageSize) {
                claim.targetCompanyIdUpperBound
            } else {
                targets.last()
            }
        return CompanyProfileReportProjectionPageResult(
            nextCursorCompanyId = nextCursor,
            processedCompanyCount = processed,
            failedCompanyCount = failures.size,
            failures = failures,
        )
    }

    private companion object {
        const val SOURCE_ANOMALY_FAILURE = "SOURCE_LIMIT_EXCEEDED"
        val log = LoggerFactory.getLogger(ProcessCompanyProfileReportProjectionPageService::class.java)
    }
}
