package kr.co.mate.mate_api.application.port.input.testfixture

import java.time.LocalDate

/** 테스트 서버에서 회사 등록을 시험하는 사람이 쓸 수 있는 테스트 사업자번호 시나리오를 알려 주는 use case다. */
fun interface ListTestFixtureCompaniesUseCase {
    /**
     * 테스트 회사 시나리오 전체를 순번 순서로 돌려준다.
     *
     * @return 시나리오 목록. 테스트 회사 기능이 켜진 서버에서는 항상 비어 있지 않다.
     */
    fun list(): List<TestFixtureCompanyResult>
}

/**
 * 테스트 회사 한 곳의 시나리오 설명과 각 기관이 돌려줄 결과 요약이다.
 *
 * @property businessNumber 화면에 입력할 하이픈 없는 10자리 사업자번호
 * @property representativeName 국세청 진위확인에서 일치로 판정하는 대표자명
 * @property openingDate 국세청 진위확인에서 일치로 판정하는 개업일
 * @property businessStatus 국세청 상태 조회 결과(CONTINUING, SUSPENDED, CLOSED, UNAVAILABLE)
 * @property naraRegistration 나라장터 조회 결과(REGISTERED, NOT_REGISTERED, UNAVAILABLE)
 * @property companyName 나라장터에 등록된 회사명. 나라장터 미등록·장애 시나리오면 null이다.
 * @property industries 나라장터 등록 업종. 나라장터 미등록·장애 시나리오면 비어 있다.
 * @property hasConstructionPerformance 공공조달 통계에 공사실적이 있는지 여부
 */
data class TestFixtureCompanyResult(
    val businessNumber: String,
    val title: String,
    val expectedResult: String,
    val representativeName: String,
    val openingDate: LocalDate,
    val businessStatus: String,
    val naraRegistration: String,
    val companyName: String?,
    val industries: List<TestFixtureIndustryResult>,
    val hasConstructionPerformance: Boolean,
)

/**
 * 테스트 회사의 나라장터 등록 업종 한 건이다.
 *
 * @property name 나라장터가 내려주는 업종명. 업종명이 비어 있는 시나리오면 null이다.
 * @property representative 나라장터 대표 업종 표시 여부
 */
data class TestFixtureIndustryResult(
    val code: String,
    val name: String?,
    val representative: Boolean,
)
