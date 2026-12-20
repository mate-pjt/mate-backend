package kr.co.mate.mate_api.domain.testfixture

import java.time.LocalDate

/**
 * 테스트 서버에서 실제 기관 대신 정해 둔 응답을 받는 가짜 회사 한 곳이다.
 *
 * 회사 등록 화면을 시험하는 사람이 사업자번호 하나로 원하는 결과(정상 등록, 휴업, 기관 장애 등)를
 * 매번 똑같이 재현할 수 있게, 국세청·나라장터·공공조달 통계가 돌려줄 값을 한곳에 묶는다.
 *
 * @property businessNumber 하이픈 없는 10자리 사업자번호. 세무서 코드가 000이라 실제 사업자와 겹치지 않는다.
 * @property title 시험하는 사람이 목록에서 고를 때 보는 짧은 시나리오 이름
 * @property expectedResult 이 번호로 등록을 진행했을 때 화면에서 기대하는 결과 설명
 * @property representativeName 국세청에 등록된 것으로 간주하는 대표자명. 진위확인 일치 여부의 기준이다.
 * @property openingDate 국세청에 등록된 것으로 간주하는 개업일. 진위확인 일치 여부의 기준이다.
 * @property businessStatus 국세청 사업자 상태 조회가 돌려줄 결과
 * @property nara 나라장터 기업정보 조회가 돌려줄 결과
 * @property constructionPerformance 공공조달 통계의 기간별 공사실적. null이면 모든 기간이 자료 없음이다.
 */
data class TestFixtureCompany(
    val businessNumber: String,
    val title: String,
    val expectedResult: String,
    val representativeName: String,
    val openingDate: LocalDate,
    val businessStatus: TestFixtureBusinessStatus,
    val nara: TestFixtureNaraResponse,
    val constructionPerformance: TestFixtureConstructionPerformance?,
) {
    init {
        require(businessNumber.matches(BUSINESS_NUMBER)) { "Test fixture business number must contain ten digits" }
        require(businessNumber.startsWith(RESERVED_TAX_OFFICE_CODE)) { "Test fixture business number must use reserved tax office code" }
    }

    private companion object {
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")

        /** 실제로 배정되지 않는 세무서 코드라 실제 사업자번호와 겹치지 않는다. */
        const val RESERVED_TAX_OFFICE_CODE = "000"
    }
}

/**
 * 국세청 사업자 상태 조회가 돌려줄 결과다.
 *
 * @property ntsStatusCode 국세청 응답의 상태 코드(01 계속, 02 휴업, 03 폐업). UNAVAILABLE은 코드 없이 일시 장애로 응답한다.
 */
enum class TestFixtureBusinessStatus(
    val ntsStatusCode: String?,
) {
    CONTINUING("01"),
    SUSPENDED("02"),
    CLOSED("03"),

    /** 상태 조회와 진위확인이 모두 국세청 일시 장애로 실패한다. */
    UNAVAILABLE(null),
}

/** 나라장터 기업정보 조회가 돌려줄 결과다. */
sealed interface TestFixtureNaraResponse {
    /** 나라장터에 등록된 회사로 응답한다. null인 값은 나라장터에 비어 있는 값이다. */
    data class Registered(
        val companyName: String,
        val representativeName: String?,
        val baseAddress: String?,
        val detailAddress: String?,
        val telephoneNumber: String?,
        val industries: List<TestFixtureIndustry>,
    ) : TestFixtureNaraResponse

    /** 나라장터에 등록되지 않은 회사로 응답한다. 오류가 아닌 정상 결과다. */
    data object NotRegistered : TestFixtureNaraResponse

    /** 나라장터 일시 장애로 응답한다. 재시도해도 같은 결과다. */
    data object Unavailable : TestFixtureNaraResponse
}

/**
 * 나라장터에 등록된 업종 한 건이다.
 *
 * @property code 업종 마스터와 같은 4자리 업종 코드
 * @property sourceName 나라장터가 내려주는 업종명. 실제 응답처럼 비어 있을 수 있다.
 * @property representative 나라장터에서 대표 업종으로 표시했는지 여부
 */
data class TestFixtureIndustry(
    val code: String,
    val sourceName: String?,
    val representative: Boolean,
)

/**
 * 공공조달 통계가 조회 기간마다 돌려줄 공사실적 합계다.
 *
 * @property contractCount 기간 안의 공사 계약 건수
 * @property contractAmount 기간 안의 공사 계약 금액(원)
 */
data class TestFixtureConstructionPerformance(
    val contractCount: Long,
    val contractAmount: Long,
)
