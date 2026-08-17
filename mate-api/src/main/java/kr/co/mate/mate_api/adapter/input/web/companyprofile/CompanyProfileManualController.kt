package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.CreateCompanyCapabilityAssessmentRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.UpdateCompanyCapabilityAssessmentRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.UpdateCompanyPublicCertificationRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyConstructionCapabilityAssessmentResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyPublicCertificationResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toManualResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.DeleteCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DeleteCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationUseCase
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** active company ADMIN에게 capability와 certification 수기 보완 API를 제공한다. */
@Tag(name = "회사 프로필 수기 보완 API", description = "회사 ADMIN의 시공능력평가와 공공 인증 수기 보완 API")
@RestController
@RequestMapping("/api/v1/companies/{companyId}")
class CompanyProfileManualController(
    private val createCapability: CreateCompanyCapabilityAssessmentUseCase,
    private val updateCapability: UpdateCompanyCapabilityAssessmentUseCase,
    private val deleteCapability: DeleteCompanyCapabilityAssessmentUseCase,
    private val updateCertification: UpdateCompanyPublicCertificationUseCase,
) {
    /** capability 수기 항목을 생성하거나 inactive stable ID로 재활성화한다. */
    @Operation(summary = "시공능력평가 수기 생성", description = "새 항목을 만들거나 같은 stable identity의 비활성 항목을 재활성화한다.")
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "시공능력평가 생성 또는 재활성화"),
        ApiResponse(responseCode = "404", description = "사용 가능한 현재 업종을 찾을 수 없음"),
        ApiResponse(responseCode = "409", description = "동일 평가 항목 중복"),
    )
    @PostMapping(
        "/construction-capability-assessments",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun createCapability(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @Valid @RequestBody request: CreateCompanyCapabilityAssessmentRequest,
    ): ResponseEntity<CommonResponse<CompanyConstructionCapabilityAssessmentResponse>> {
        val result =
            createCapability.create(
                CreateCompanyCapabilityAssessmentCommand(
                    principal.accountId,
                    companyId,
                    request.industryId,
                    request.assessmentSubjectName,
                    request.amountKrw,
                    request.assessmentYear,
                    request.representativeLicense,
                ),
            )
        return ResponseEntity
            .status(
                HttpStatus.CREATED,
            ).cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toManualResponse()))
    }

    /** capability 금액·연도·대표면허를 exact expectedVersion으로 수정한다. */
    @Operation(summary = "시공능력평가 수기 수정", description = "exact expectedVersion으로 금액·nullable 평가연도·대표면허를 수정한다.")
    @ApiResponses(
        ApiResponse(responseCode = "404", description = "회사에 속한 활성 평가 항목 없음"),
        ApiResponse(responseCode = "409", description = "expectedVersion 충돌"),
    )
    @PatchMapping(
        "/construction-capability-assessments/{assessmentId}",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun updateCapability(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @PathVariable assessmentId: UUID,
        @Valid @RequestBody request: UpdateCompanyCapabilityAssessmentRequest,
    ): ResponseEntity<CommonResponse<CompanyConstructionCapabilityAssessmentResponse>> {
        val result =
            updateCapability.update(
                UpdateCompanyCapabilityAssessmentCommand(
                    principal.accountId,
                    companyId,
                    assessmentId,
                    request.amountKrw,
                    request.assessmentYear,
                    request.representativeLicense,
                    request.expectedVersion,
                ),
            )
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(result.toManualResponse()))
    }

    /** capability stable aggregate를 이력을 보존하며 비활성화한다. */
    @Operation(summary = "시공능력평가 수기 삭제", description = "stable aggregate와 이력은 보존하고 현재 항목을 비활성화한다.")
    @ApiResponse(responseCode = "204", description = "시공능력평가 비활성화 완료")
    @ApiResponse(responseCode = "404", description = "회사에 속한 활성 평가 항목 없음")
    @DeleteMapping("/construction-capability-assessments/{assessmentId}")
    fun deleteCapability(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @PathVariable assessmentId: UUID,
    ): ResponseEntity<Void> {
        deleteCapability.delete(DeleteCompanyCapabilityAssessmentCommand(principal.accountId, companyId, assessmentId))
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
    }

    /** nullable boolean certification을 YES·NO·UNKNOWN 수기 상태로 확정한다. */
    @Operation(
        summary = "공공 인증 수기 수정",
        description = "value true·false·null을 YES·NO·UNKNOWN으로 확정하며 expectedVersion을 검사한다.",
    )
    @ApiResponse(responseCode = "409", description = "expectedVersion 충돌")
    @PatchMapping(
        "/public-certifications/{certificationType}",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun updateCertification(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @PathVariable certificationType: ProcurementCompanyCertificationType,
        @Valid @RequestBody request: UpdateCompanyPublicCertificationRequest,
    ): ResponseEntity<CommonResponse<CompanyPublicCertificationResponse>> {
        val result =
            updateCertification.update(
                UpdateCompanyPublicCertificationCommand(
                    principal.accountId,
                    companyId,
                    certificationType,
                    request.value,
                    request.expectedVersion,
                ),
            )
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(result.toManualResponse()))
    }
}
