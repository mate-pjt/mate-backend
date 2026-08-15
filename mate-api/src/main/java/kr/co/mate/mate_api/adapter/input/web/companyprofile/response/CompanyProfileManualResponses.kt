package kr.co.mate.mate_api.adapter.input.web.companyprofile.response

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationResult

/** 수기 capability 결과를 Slice 9의 단일 assessment 응답 계약으로 변환한다. */
fun CompanyConstructionCapabilityAssessmentResult.toManualResponse(): CompanyConstructionCapabilityAssessmentResponse =
    CompanyConstructionCapabilityAssessmentResponse(
        assessmentId,
        version,
        assessmentSubjectName,
        amountKrw,
        assessmentYear,
        representativeLicense,
        snapshotDate,
        provenanceType,
    )

/** 수기 certification 결과를 Slice 9의 단일 certification 응답 계약으로 변환한다. */
fun CompanyPublicCertificationResult.toManualResponse(): CompanyPublicCertificationResponse =
    CompanyPublicCertificationResponse(type, status, version, source, snapshotDate, confirmedAt)
