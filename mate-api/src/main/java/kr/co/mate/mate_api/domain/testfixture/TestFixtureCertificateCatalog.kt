package kr.co.mate.mate_api.domain.testfixture

/**
 * 테스트 서버에서 쓰는 가짜 사업자등록증명 시나리오 전체 목록이다.
 *
 * 판독 성공 증명서는 테스트 회사에 등록된 대표자명·개업일을 그대로 적어 국세청 진위확인이 일치하게 하고,
 * 불일치 시나리오만 일부러 다른 값을 적는다. 휴업·폐업·기관 장애는 사업자번호의 테스트 회사 시나리오를 따른다.
 */
object TestFixtureCertificateCatalog {
    /** 식별자 순서로 정렬한 전체 목록 */
    val certificates: List<TestFixtureCertificate> =
        listOf(
            matching("C01", 1, "인증 성공 - 정상 회사 A", "인증 회사로 등록할 수 있다. 회사 정보는 증명서 값, 전화번호·주력 업종은 나라장터 값으로 채워진다."),
            matching("C02", 4, "인증 성공 - 나라장터 미등록 회사", "나라장터 정보가 없어도 증명서와 국세청 확인으로 인증 회사로 등록할 수 있다. 주력 업종은 직접 고른다."),
            matching("C03", 2, "인증 성공 - 정상 회사 B (사업자번호 정정용)", "인증 회사로 등록할 수 있다. 정상 회사 A 번호로 미인증 등록한 뒤 올리면 사업자번호 정정 확인이 나온다."),
            matching("C04", 11, "인증 성공 - 정상 회사 K (합치기용)", "인증 회사로 등록할 수 있다. 다른 계정이 같은 번호로 미인증 등록해 두면 합치기·이의제기를 시험할 수 있다."),
            matching(
                "C05",
                9,
                "공식 확인 실패 - 나라장터 장애",
                "국세청 확인은 통과하지만 나라장터 조회가 재시도 뒤에도 실패해 공식 확인 실패(VERIFICATION_FAILED)가 된다. 수동 재시도도 같은 결과다.",
            ),
            matching("C06", 3, "인증 성공 - 정상 회사 C", "인증 회사로 등록할 수 있다. 주력 업종은 정보통신공사업으로 제안된다."),
            succeeded(
                "C07",
                1,
                "진위 불일치 (대표자명 다름)",
                "국세청 진위확인이 불일치로 나와 인증이 거절된다(VERIFICATION_REJECTED). 재업로드·사업자번호 방식을 고를 수 있다.",
                representativeName = "김다름",
            ),
            matching("C08", 7, "휴업 회사", "진위는 일치하지만 국세청 상태가 휴업이라 인증이 거절된다(VERIFICATION_REJECTED)."),
            matching("C09", 8, "폐업 회사", "진위는 일치하지만 국세청 상태가 폐업이라 인증이 거절된다(VERIFICATION_REJECTED)."),
            matching("C10", 10, "국세청 장애", "국세청 확인이 재시도 뒤에도 실패해 공식 확인 실패(VERIFICATION_FAILED)가 된다. 수동 재시도도 같은 결과다."),
            succeeded(
                "C11",
                1,
                "발급일 31일 지남",
                "발급일이 오늘보다 31일 전이라 재업로드가 필요하다(REUPLOAD_REQUIRED).",
                issueDateOffsetDays = -31,
            ),
            succeeded("C12", 1, "발급일이 미래", "발급일이 내일이라 재업로드가 필요하다(REUPLOAD_REQUIRED).", issueDateOffsetDays = 1),
            failed("C13", "사업자등록증 (증명이 아닌 문서)", "문서 종류 불일치로 재업로드가 필요하다(REUPLOAD_REQUIRED).", "DOCUMENT_TYPE_MISMATCH"),
            failed("C14", "판독 불가", "글자를 읽지 못해 재업로드가 필요하다(REUPLOAD_REQUIRED).", "UNREADABLE"),
            failed(
                "C15",
                "문자 판독 서비스 장애",
                "자동 재시도 뒤 판독 실패(OCR_FAILED)가 된다. 수동 재시도도 같은 결과다.",
                "ENGINE_UNAVAILABLE",
                retryable = true,
            ),
        )

    private val bySha256: Map<String, TestFixtureCertificate> by lazy { certificates.associateBy { it.sha256 } }
    private val byId: Map<String, TestFixtureCertificate> = certificates.associateBy { it.certificateId }

    /**
     * 업로드된 파일의 SHA-256으로 가짜 증명서를 찾는다.
     *
     * @param sha256 업로드 때 확인한 파일 SHA-256(16진수). 대소문자는 구분하지 않는다.
     * @return 가짜 증명서. 목록의 PDF와 바이트가 다르면 null이며, 호출자는 실제 문자 판독을 그대로 진행한다.
     */
    fun findBySha256(sha256: String): TestFixtureCertificate? = bySha256[sha256.lowercase()]

    /**
     * 식별자로 가짜 증명서를 찾는다.
     *
     * @param certificateId 목록의 증명서 식별자(예: C01)
     * @return 가짜 증명서. 없는 식별자면 null이다.
     */
    fun findById(certificateId: String): TestFixtureCertificate? = byId[certificateId]

    /** 테스트 회사에 등록된 대표자명·개업일을 그대로 적은 판독 성공 증명서를 만든다. */
    private fun matching(
        certificateId: String,
        companySequence: Int,
        title: String,
        expectedResult: String,
    ): TestFixtureCertificate = succeeded(certificateId, companySequence, title, expectedResult)

    /**
     * 판독 성공 증명서를 만든다. 지정하지 않은 값은 테스트 회사 시나리오의 등록값을 쓴다.
     *
     * @param representativeName 증명서 대표자명. null이면 테스트 회사의 등록 대표자명이다.
     * @param issueDateOffsetDays 판독한 날 기준 발급일. 0이면 오늘이다.
     */
    private fun succeeded(
        certificateId: String,
        companySequence: Int,
        title: String,
        expectedResult: String,
        representativeName: String? = null,
        issueDateOffsetDays: Long = 0,
    ): TestFixtureCertificate {
        val company = requireNotNull(TestFixtureCompanyCatalog.find(TestFixtureCompanyCatalog.businessNumberOf(companySequence)))
        val nara = company.nara as? TestFixtureNaraResponse.Registered
        return TestFixtureCertificate(
            certificateId = certificateId,
            title = title,
            expectedResult = expectedResult,
            businessNumber = company.businessNumber,
            ocr =
                TestFixtureCertificateOcr.Succeeded(
                    companyName = nara?.companyName ?: "테스트회사 ${company.representativeName}",
                    representativeName = representativeName ?: company.representativeName,
                    openingDate = company.openingDate,
                    businessAddress = nara?.baseAddress ?: DEFAULT_ADDRESS,
                    issueDateOffsetDays = issueDateOffsetDays,
                ),
        )
    }

    /** 판독 실패 결과를 돌려주는 증명서를 만든다. 실패는 사업자번호와 무관해 정상 회사 A 번호를 적는다. */
    private fun failed(
        certificateId: String,
        title: String,
        expectedResult: String,
        category: String,
        retryable: Boolean = false,
    ): TestFixtureCertificate =
        TestFixtureCertificate(
            certificateId = certificateId,
            title = title,
            expectedResult = expectedResult,
            businessNumber = TestFixtureCompanyCatalog.businessNumberOf(1),
            ocr = TestFixtureCertificateOcr.Failed(category, retryable),
        )

    private const val DEFAULT_ADDRESS = "세종특별자치시 한누리대로 2130"
}
