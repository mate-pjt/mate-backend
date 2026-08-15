package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolutionRequest

/** 내부 ingestion 흐름이 구체 application service 없이 업종 reference를 해석하는 역할 계약이다. */
fun interface IndustryReferenceResolver {
    /** raw code/name을 current 업종 또는 명시적인 ambiguous/unmapped 결과로 해석한다. */
    fun resolve(request: IndustryReferenceResolutionRequest): IndustryReferenceResolution
}
