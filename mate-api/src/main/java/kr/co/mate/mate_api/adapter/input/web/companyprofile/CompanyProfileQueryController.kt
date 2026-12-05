package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyConstructionCapabilityAssessmentsResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyProfileDataStatusesResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyPublicCertificationsResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyPublicProcurementPerformancesResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** active company ADMIN에게 확정 profile과 저장된 공사실적 조회 API를 제공한다. */
@Tag(name = "회사 프로필 조회 API", description = "회사 ADMIN의 확정 프로필과 저장된 조달 공사실적 조회 API")
@RestController
@RequestMapping("/api/v1/companies/{companyId}")
class CompanyProfileQueryController(
    private val capabilityUseCase: GetCompanyConstructionCapabilityAssessmentsUseCase,
    private val certificationUseCase: GetCompanyPublicCertificationsUseCase,
    private val performanceUseCase: GetCompanyPublicProcurementPerformancesUseCase,
    private val dataStatusUseCase: GetCompanyProfileDataStatusesUseCase,
) {
    /** current 또는 as-of capability를 current industry별로 반환한다. */
    @Operation(
        summary = "시공능력평가 조회",
        description = "current 또는 Asia/Seoul 기준 as-of 확정값을 업종별 세부 공종으로 반환하며 금액을 합산하지 않는다.",
    )
    @GetMapping("/construction-capability-assessments", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun capabilities(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestParam(required = false) asOf: LocalDate?,
    ): ResponseEntity<CommonResponse<CompanyConstructionCapabilityAssessmentsResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    capabilityUseCase
                        .get(GetCompanyConstructionCapabilityAssessmentsCommand(principal.accountId, companyId, asOf))
                        .toResponse(),
                ),
            )

    /** 세 public certification의 확정 상태와 provenance를 반환한다. */
    @Operation(summary = "공공 인증 조회", description = "여성·장애인·사회적기업 확정 상태와 source 날짜를 반환한다.")
    @GetMapping("/public-certifications", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun certifications(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
    ): ResponseEntity<CommonResponse<CompanyPublicCertificationsResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    certificationUseCase.get(GetCompanyPublicCertificationsCommand(principal.accountId, companyId)).toResponse(),
                ),
            )

    /** 외부 재수집 없이 저장된 공공조달 공사실적을 연도별 최신값으로 반환한다. */
    @Operation(
        summary = "공공조달 공사실적 조회",
        description = "외부 재수집 없이 요청 연도별 최신 SUCCESS 저장 관측만 반환한다.",
    )
    @GetMapping("/public-procurement-performances", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun performances(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestParam(required = false) fromYear: Int?,
        @RequestParam(required = false) toYear: Int?,
    ): ResponseEntity<CommonResponse<CompanyPublicProcurementPerformancesResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    performanceUseCase
                        .get(
                            GetCompanyPublicProcurementPerformancesCommand(
                                principal.accountId,
                                companyId,
                                fromYear,
                                toYear,
                            ),
                        ).toResponse(),
                ),
            )

    /** 세 묶음의 자료 최신 상태를 외부 수집 없이 반환한다. */
    @Operation(
        summary = "회사 자료 최신 상태 조회",
        description = DATA_STATUS_DESCRIPTION,
    )
    @GetMapping("/profile-data-statuses", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun dataStatuses(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
    ): ResponseEntity<CommonResponse<CompanyProfileDataStatusesResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    dataStatusUseCase.get(GetCompanyProfileDataStatusesCommand(principal.accountId, companyId)).toResponse(),
                ),
            )

    private companion object {
        const val DATA_STATUS_DESCRIPTION =
            "시공능력평가·공공 인증·공공조달 공사실적 묶음마다 상태 하나를 반환한다. 회사 정보 조회 권한이 필요하다.\n\n" +
                "위에서부터 처음 맞는 상태 하나를 고른다(\"올해\"는 한국 시간 연도).\n" +
                "1. COLLECTING(수집 중): 취소되지 않은 가장 최근 수집(회사 재조회 또는 등록 때의 가입 수집)의 해당 단계가 대기·처리 중·자동 재시도 예정\n" +
                "2. NEW_DATA_PENDING(새 자료 도착, 확인 필요): 결정 대기 변경 제안 항목이 있음(공사실적은 제안이 없음)\n" +
                "3. FETCH_FAILED(외부 조회 실패): 그 단계가 영구 실패 또는 사업자 정보 불일치로 끝남\n" +
                "4. NO_DATA_THIS_YEAR(올해 자료 없음): 올해 자료 연도를 가진 저장 항목이 없음\n" +
                "5. NONE: 표시할 상태 없음\n\n" +
                "단계: 시공능력평가·공공 인증은 G2B_CAPABILITY_REPORT, 공사실적은 PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE.\n" +
                "자료 연도: 시공능력평가는 관측일 연도, 없으면 평가연도. 공공 인증은 관측일 연도, 없으면 확정 시각 연도. " +
                "공사실적은 올해 누적(CURRENT_YTD) 저장값이 있는지."
    }
}
