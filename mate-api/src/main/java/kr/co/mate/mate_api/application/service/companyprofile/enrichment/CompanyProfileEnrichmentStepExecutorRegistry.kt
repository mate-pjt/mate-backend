package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import org.springframework.stereotype.Component

/** 현재 구현된 source executor만 claim 대상에 노출하는 registry다. */
@Component
class CompanyProfileEnrichmentStepExecutorRegistry(
    executors: List<CompanyProfileEnrichmentStepExecutor>,
) {
    private val byType = executors.associateBy(CompanyProfileEnrichmentStepExecutor::type)

    init {
        require(byType.size == executors.size) { "Company profile enrichment executor type must be unique" }
    }

    val supportedTypes: Set<CompanyProfileEnrichmentStepType> = byType.keys

    /** step type에 맞는 유일한 executor를 반환한다. */
    fun required(type: CompanyProfileEnrichmentStepType): CompanyProfileEnrichmentStepExecutor =
        requireNotNull(byType[type]) { "Company profile enrichment executor is not registered" }

    /** expired recovery hook이 없는 source도 기존 fallback을 유지할 수 있도록 optional strategy를 반환한다. */
    fun find(type: CompanyProfileEnrichmentStepType): CompanyProfileEnrichmentStepExecutor? = byType[type]
}
