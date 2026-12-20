package kr.co.mate.mate_api.domain.testfixture

import java.time.LocalDate

/**
 * 테스트 서버에서 쓰는 가짜 회사 시나리오 전체 목록이다.
 *
 * 번호는 `000-00-00NN?` 모양이다. NN은 시나리오 순번이고 마지막 자리는 사업자번호 검증 숫자라서
 * 화면의 형식 검사를 그대로 통과한다. 목록에 없는 번호는 가짜 응답을 받지 않고 실제 기관에 조회한다.
 */
object TestFixtureCompanyCatalog {
    private val CHECKSUM_WEIGHTS = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)

    /** 시나리오 순번 순서로 정렬한 전체 목록 */
    val companies: List<TestFixtureCompany> =
        listOf(
            company(
                sequence = 1,
                title = "정상 회사 A (업종 3개, 공사실적 있음)",
                expectedResult = "계속사업 회사로 조회되고 회사 정보·대표 업종(토목건축공사업)·공사실적이 채워진다.",
                representativeName = "김테스트",
                openingDate = LocalDate.of(2015, 3, 2),
                nara =
                    registered(
                        companyName = "테스트건설A 주식회사",
                        representativeName = "김테스트",
                        baseAddress = "서울특별시 중구 세종대로 110",
                        detailAddress = "10층",
                        telephoneNumber = "02-0000-0001",
                        industries =
                            listOf(
                                TestFixtureIndustry("0003", "토목건축공사업", representative = true),
                                TestFixtureIndustry("0001", "토목공사업", representative = false),
                                TestFixtureIndustry("0005", "조경공사업", representative = false),
                            ),
                    ),
                constructionPerformance = TestFixtureConstructionPerformance(contractCount = 12, contractAmount = 3_450_000_000),
            ),
            company(
                sequence = 2,
                title = "정상 회사 B (업종 1개, 공사실적 없음)",
                expectedResult = "계속사업 회사로 조회되고 대표 업종이 전기공사업 하나다. 공사실적은 자료 없음이다.",
                representativeName = "이테스트",
                openingDate = LocalDate.of(2019, 7, 15),
                nara =
                    registered(
                        companyName = "테스트전기B 주식회사",
                        representativeName = "이테스트",
                        baseAddress = "부산광역시 연제구 중앙대로 1001",
                        detailAddress = "2층",
                        telephoneNumber = "051-000-0002",
                        industries = listOf(TestFixtureIndustry("0037", "전기공사업", representative = true)),
                    ),
            ),
            company(
                sequence = 3,
                title = "정상 회사 C (정보통신·소방, 공사실적 있음)",
                expectedResult = "계속사업 회사로 조회되고 대표 업종 정보통신공사업과 전문소방시설공사업이 함께 보인다.",
                representativeName = "박테스트",
                openingDate = LocalDate.of(2010, 1, 4),
                nara =
                    registered(
                        companyName = "테스트통신C 주식회사",
                        representativeName = "박테스트",
                        baseAddress = "대전광역시 서구 둔산로 100",
                        detailAddress = "5층",
                        telephoneNumber = "042-000-0003",
                        industries =
                            listOf(
                                TestFixtureIndustry("0036", "정보통신공사업", representative = true),
                                TestFixtureIndustry("0040", "전문소방시설공사업", representative = false),
                            ),
                    ),
                constructionPerformance = TestFixtureConstructionPerformance(contractCount = 3, contractAmount = 280_000_000),
            ),
            company(
                sequence = 4,
                title = "나라장터 미등록 회사",
                expectedResult = "계속사업 회사지만 나라장터에 없어 회사 정보가 채워지지 않는다. 번호만으로는 미인증 등록을 할 수 없다(회사 정보 준비 안 됨 오류).",
                representativeName = "최테스트",
                openingDate = LocalDate.of(2023, 11, 1),
                nara = TestFixtureNaraResponse.NotRegistered,
            ),
            company(
                sequence = 5,
                title = "나라장터 정보 일부 없음",
                expectedResult = "회사명·주소·업종만 채워지고 대표자명·전화번호·상세주소가 비어 있다. 나라장터 업종명도 비어 있다.",
                representativeName = "정테스트",
                openingDate = LocalDate.of(2018, 5, 20),
                nara =
                    registered(
                        companyName = "테스트건축E",
                        representativeName = null,
                        baseAddress = "광주광역시 서구 내방로 111",
                        detailAddress = null,
                        telephoneNumber = null,
                        industries = listOf(TestFixtureIndustry("0002", null, representative = true)),
                    ),
            ),
            company(
                sequence = 6,
                title = "대표 업종 표시 없음 (업종 3개)",
                expectedResult = "나라장터에 대표 업종 표시가 없어 등록 화면에서 주력 업종을 직접 골라야 한다.",
                representativeName = "강테스트",
                openingDate = LocalDate.of(2012, 9, 10),
                nara =
                    registered(
                        companyName = "테스트종합F 주식회사",
                        representativeName = "강테스트",
                        baseAddress = "인천광역시 남동구 정각로 29",
                        detailAddress = "3층",
                        telephoneNumber = "032-000-0006",
                        industries =
                            listOf(
                                TestFixtureIndustry("0001", "토목공사업", representative = false),
                                TestFixtureIndustry("0002", "건축공사업", representative = false),
                                TestFixtureIndustry("4990", "실내건축공사업", representative = false),
                            ),
                    ),
            ),
            company(
                sequence = 7,
                title = "휴업 회사",
                expectedResult = "국세청 상태가 휴업으로 나온다. 사업자등록증명 인증은 거절된다.",
                representativeName = "조테스트",
                openingDate = LocalDate.of(2016, 4, 1),
                businessStatus = TestFixtureBusinessStatus.SUSPENDED,
                nara = simpleRegistered("테스트조경G 주식회사", "조테스트", "0005", "조경공사업"),
            ),
            company(
                sequence = 8,
                title = "폐업 회사",
                expectedResult = "국세청 상태가 폐업으로 나와 등록할 수 없다.",
                representativeName = "윤테스트",
                openingDate = LocalDate.of(2008, 6, 30),
                businessStatus = TestFixtureBusinessStatus.CLOSED,
                nara = simpleRegistered("테스트토목H 주식회사", "윤테스트", "0001", "토목공사업"),
            ),
            company(
                sequence = 9,
                title = "나라장터 일시 장애",
                expectedResult = "나라장터 조회가 재시도 뒤에도 실패해 회사 정보 보강이 실패 상태로 끝난다.",
                representativeName = "장테스트",
                openingDate = LocalDate.of(2020, 2, 3),
                nara = TestFixtureNaraResponse.Unavailable,
            ),
            company(
                sequence = 10,
                title = "국세청 일시 장애",
                expectedResult = "국세청 상태를 확인하지 못한다. 사업자등록증명 인증은 공식 확인 실패(수동 재시도 가능)로 끝난다.",
                representativeName = "임테스트",
                openingDate = LocalDate.of(2017, 8, 8),
                businessStatus = TestFixtureBusinessStatus.UNAVAILABLE,
                nara = simpleRegistered("테스트실내J 주식회사", "임테스트", "4990", "실내건축공사업"),
            ),
            company(
                sequence = 11,
                title = "정상 회사 K (여분: 가입 요청·합치기용)",
                expectedResult = "계속사업 회사로 조회된다. 여러 계정으로 같은 회사에 가입·합치기를 시험할 때 쓴다.",
                representativeName = "한테스트",
                openingDate = LocalDate.of(2014, 12, 1),
                nara = simpleRegistered("테스트인테리어K 주식회사", "한테스트", "4990", "실내건축공사업"),
                constructionPerformance = TestFixtureConstructionPerformance(contractCount = 1, contractAmount = 55_000_000),
            ),
            company(
                sequence = 12,
                title = "정상 회사 L (여분: 비건설 업종)",
                expectedResult = "계속사업 회사로 조회되고 건물위생관리업·소독업이 보인다.",
                representativeName = "오테스트",
                openingDate = LocalDate.of(2021, 3, 15),
                nara =
                    registered(
                        companyName = "테스트위생L 주식회사",
                        representativeName = "오테스트",
                        baseAddress = "대구광역시 중구 공평로 88",
                        detailAddress = "1층",
                        telephoneNumber = "053-000-0012",
                        industries =
                            listOf(
                                TestFixtureIndustry("1162", "건물위생관리업", representative = true),
                                TestFixtureIndustry("1192", "소독업", representative = false),
                            ),
                    ),
            ),
        )

    private val byBusinessNumber: Map<String, TestFixtureCompany> = companies.associateBy { it.businessNumber }

    /**
     * 사업자번호에 해당하는 테스트 회사를 찾는다.
     *
     * @param businessNumber 하이픈 없는 10자리 사업자번호
     * @return 테스트 회사. 목록에 없는 번호면 null이며, 호출자는 실제 기관 조회를 그대로 진행한다.
     */
    fun find(businessNumber: String): TestFixtureCompany? = byBusinessNumber[businessNumber]

    /**
     * 시나리오 순번으로 테스트 사업자번호를 만든다.
     *
     * 앞 9자리 `0000000NN`에 사업자번호 검증 규칙(가중치 1,3,7,1,3,7,1,3,5)으로 마지막 자리를 붙인다.
     *
     * @param sequence 1부터 99까지의 시나리오 순번
     * @return 형식과 검증 숫자를 통과하는 하이픈 없는 10자리 사업자번호
     */
    fun businessNumberOf(sequence: Int): String {
        require(sequence in 1..99) { "Test fixture sequence must be between 1 and 99" }
        val prefix = "0000000" + sequence.toString().padStart(2, '0')
        var sum = prefix.indices.sumOf { (prefix[it] - '0') * CHECKSUM_WEIGHTS[it] }
        sum += ((prefix[8] - '0') * 5) / 10
        return prefix + ((10 - sum % 10) % 10)
    }

    private fun company(
        sequence: Int,
        title: String,
        expectedResult: String,
        representativeName: String,
        openingDate: LocalDate,
        nara: TestFixtureNaraResponse,
        businessStatus: TestFixtureBusinessStatus = TestFixtureBusinessStatus.CONTINUING,
        constructionPerformance: TestFixtureConstructionPerformance? = null,
    ): TestFixtureCompany =
        TestFixtureCompany(
            businessNumber = businessNumberOf(sequence),
            title = title,
            expectedResult = expectedResult,
            representativeName = representativeName,
            openingDate = openingDate,
            businessStatus = businessStatus,
            nara = nara,
            constructionPerformance = constructionPerformance,
        )

    private fun registered(
        companyName: String,
        representativeName: String?,
        baseAddress: String?,
        detailAddress: String?,
        telephoneNumber: String?,
        industries: List<TestFixtureIndustry>,
    ): TestFixtureNaraResponse.Registered =
        TestFixtureNaraResponse.Registered(companyName, representativeName, baseAddress, detailAddress, telephoneNumber, industries)

    /** 업종 하나를 대표 업종으로 가진 나라장터 등록 회사를 만든다. 주소·전화번호는 시험에 영향이 없어 고정값을 쓴다. */
    private fun simpleRegistered(
        companyName: String,
        representativeName: String,
        industryCode: String,
        industryName: String,
    ): TestFixtureNaraResponse.Registered =
        registered(
            companyName = companyName,
            representativeName = representativeName,
            baseAddress = "세종특별자치시 한누리대로 2130",
            detailAddress = null,
            telephoneNumber = "044-000-0000",
            industries = listOf(TestFixtureIndustry(industryCode, industryName, representative = true)),
        )
}
