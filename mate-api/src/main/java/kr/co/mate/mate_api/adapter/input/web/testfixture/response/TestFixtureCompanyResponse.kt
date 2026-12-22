package kr.co.mate.mate_api.adapter.input.web.testfixture.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCompanyResult
import java.time.LocalDate

/** 테스트 서버의 테스트 회사 시나리오 한 건을 시험하는 사람에게 보여 주는 응답이다. */
data class TestFixtureCompanyResponse(
    @field:Schema(description = "화면에 입력할 사업자번호(하이픈 없는 10자리)", example = "0000000015")
    val businessNumber: String,
    @field:Schema(description = "시나리오 이름")
    val title: String,
    @field:Schema(description = "이 번호로 등록을 진행했을 때 기대하는 결과")
    val expectedResult: String,
    @field:Schema(description = "국세청 진위확인에서 일치로 판정하는 대표자명")
    val representativeName: String,
    @field:Schema(description = "국세청 진위확인에서 일치로 판정하는 개업일(yyyy-MM-dd)")
    val openingDate: LocalDate,
    @field:Schema(description = "국세청 상태 조회 결과", allowableValues = ["CONTINUING", "SUSPENDED", "CLOSED", "UNAVAILABLE"])
    val businessStatus: String,
    @field:Schema(description = "나라장터 조회 결과", allowableValues = ["REGISTERED", "NOT_REGISTERED", "UNAVAILABLE"])
    val naraRegistration: String,
    @field:Schema(nullable = true, description = "나라장터 회사명. 나라장터 미등록·장애 시나리오면 null")
    val companyName: String?,
    @field:Schema(description = "나라장터 등록 업종. 나라장터 미등록·장애 시나리오면 빈 목록")
    val industries: List<TestFixtureIndustryResponse>,
    @field:Schema(description = "공공조달 통계에 공사실적이 있는지 여부")
    val hasConstructionPerformance: Boolean,
)

/** 테스트 회사의 나라장터 등록 업종 한 건이다. */
data class TestFixtureIndustryResponse(
    @field:Schema(description = "4자리 업종 코드", example = "0003")
    val code: String,
    @field:Schema(nullable = true, description = "나라장터 업종명. 비어 있는 시나리오면 null")
    val name: String?,
    @field:Schema(description = "나라장터 대표 업종 표시 여부")
    val representative: Boolean,
)

/** use case 결과를 HTTP 응답 모양으로 옮긴다. */
fun TestFixtureCompanyResult.toResponse(): TestFixtureCompanyResponse =
    TestFixtureCompanyResponse(
        businessNumber = businessNumber,
        title = title,
        expectedResult = expectedResult,
        representativeName = representativeName,
        openingDate = openingDate,
        businessStatus = businessStatus,
        naraRegistration = naraRegistration,
        companyName = companyName,
        industries = industries.map { TestFixtureIndustryResponse(it.code, it.name, it.representative) },
        hasConstructionPerformance = hasConstructionPerformance,
    )
