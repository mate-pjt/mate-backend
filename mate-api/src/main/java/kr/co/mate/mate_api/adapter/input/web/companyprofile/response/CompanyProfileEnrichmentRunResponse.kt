package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import java.time.OffsetDateTime
import java.util.UUID

/** 실패 분류와 source·회사 식별값을 제외한 polling 응답이다. */
data class CompanyProfileEnrichmentRunResponse(
    val id: UUID,
    val triggerType: String,
    @field:Schema(description = "run 상태", example = "RUNNING")
    val status: String,
    @field:Schema(description = "고정 전체 step 수", example = "3")
    val totalSteps: Int,
    @field:Schema(description = "terminal 상태인 step 수", example = "1")
    val completedSteps: Int,
    @field:Schema(description = "정책으로 고정된 3개 source step 진행 상태")
    val steps: List<CompanyProfileEnrichmentStepResponse>,
    val startedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

/** step type·status·attempt·다음 시도·완료 시각만 노출한다. */
data class CompanyProfileEnrichmentStepResponse(
    @field:Schema(description = "보강 source step type", example = "G2B_CAPABILITY_REPORT")
    val type: String,
    @field:Schema(description = "step 실행 상태", example = "TRANSIENT_FAILURE")
    val status: String,
    @field:Schema(description = "현재까지 실행 attempt 수", example = "2", minimum = "0", maximum = "4")
    val attemptCount: Int,
    @field:Schema(description = "다음 retry 예정 시각. retry 대기가 아니면 null", nullable = true)
    val nextAttemptAt: OffsetDateTime?,
    @field:Schema(description = "terminal 완료 시각. 미완료면 null", nullable = true)
    val completedAt: OffsetDateTime?,
)

/** application polling result를 redacted HTTP 응답으로 변환한다. */
fun CompanyProfileEnrichmentRunResult.toResponse(): CompanyProfileEnrichmentRunResponse =
    CompanyProfileEnrichmentRunResponse(
        id = id,
        triggerType = triggerType.name,
        status = status.name,
        totalSteps = totalSteps,
        completedSteps = completedSteps,
        steps =
            steps.map {
                CompanyProfileEnrichmentStepResponse(
                    type = it.type.name,
                    status = it.status.name,
                    attemptCount = it.attemptCount,
                    nextAttemptAt = it.nextAttemptAt,
                    completedAt = it.completedAt,
                )
            },
        startedAt = startedAt,
        completedAt = completedAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
