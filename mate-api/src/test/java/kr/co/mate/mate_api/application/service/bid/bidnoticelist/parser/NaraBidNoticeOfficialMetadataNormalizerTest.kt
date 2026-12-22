package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime

class NaraBidNoticeOfficialMetadataNormalizerTest {
    private val normalizer = NaraBidNoticeOfficialMetadataNormalizer()
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("공사 공식 필드는 trim·금액·Y/N·지역의무공동도급 의미를 손실 없이 정규화한다")
    fun normalize_constructionOfficialFields_preservesMeanings() {
        val result =
            success(
                """
                {
                  "bdgtAmt": " 1000 ",
                  "asignBdgtAmt": "9999",
                  "presmptPrce": 900,
                  "VAT": "100",
                  "refNo": " REF-1 ",
                  "prearngPrceDcsnMthdNm": " 복수예가 ",
                  "sucsfbidMthdAppStd": " 적격심사기준 ",
                  "intrbidYn": "Y",
                  "rbidPermsnYn": "N",
                  "crdtrNm": " 조달청장 ",
                  "arsltCmptYn": "Y",
                  "mtltyAdvcPsblYn": "N",
                  "cmmnSpldmdMethdCd": " 01 ",
                  "cmmnSpldmdMethdNm": " 공동이행 ",
                  "cmmnSpldmdAgrmntRcptdocMethd": " 전자문서 ",
                  "cmmnSpldmdAgrmntClseDt": "2026-08-15 18:30:45",
                  "rgnDutyJntcontrctYn": "N"
                }
                """,
                BidType.CONSTRUCTION,
            )

        assertThat(result.amount.budgetAmount?.longValue()).isEqualTo(1_000L)
        assertThat(result.amount.estimatedPrice?.longValue()).isEqualTo(900L)
        assertThat(result.amount.vatAmount?.longValue()).isEqualTo(100L)
        assertThat(result.amount.priceDecisionMethodName).isEqualTo("복수예가")
        assertThat(result.procedure.referenceNumber).isEqualTo("REF-1")
        assertThat(result.procedure.successfulBidMethodStandard).isEqualTo("적격심사기준")
        assertThat(result.procedure.internationalBid).isTrue()
        assertThat(result.procedure.rebidAllowed).isFalse()
        assertThat(result.procedure.bidSecurityCreditorName).isEqualTo("조달청장")
        assertThat(result.eligibility.performanceCompetition).isTrue()
        assertThat(result.eligibility.manufacturingRestrictionRequired).isNull()
        assertThat(result.eligibility.mutualMarketEntryAllowed).isFalse()
        assertThat(result.jointSupply.methodCode).isEqualTo("01")
        assertThat(result.jointSupply.methodName).isEqualTo("공동이행")
        assertThat(result.jointSupply.agreementReceiptMethod).isEqualTo("전자문서")
        assertThat(result.jointSupply.agreementDeadlineAt).isEqualTo(LocalDateTime.of(2026, 8, 15, 18, 30, 45))
        assertThat(result.jointSupply.regionalMandatoryRule).isEqualTo(RegionalMandatoryJointContractRule.REFER_TO_NOTICE)
    }

    @Test
    @DisplayName("물품·용역은 배정예산을 사용하고 업무별 비적용 값은 null로 보존한다")
    fun normalize_goodsAndService_useAssignedBudgetAndNullableApplicability() {
        val goods =
            success(
                """
                {"bdgtAmt":"8000","asignBdgtAmt":"7000","mnfctYn":"Y"}
                """,
                BidType.GOODS,
            )
        val service =
            success(
                """
                {"bdgtAmt":"8000","asignBdgtAmt":"6000","arsltCmptYn":"N","mnfctYn":"N"}
                """,
                BidType.SERVICE,
            )

        assertThat(goods.amount.budgetAmount?.longValue()).isEqualTo(7_000L)
        assertThat(goods.eligibility.performanceCompetition).isNull()
        assertThat(goods.eligibility.manufacturingRestrictionRequired).isTrue()
        assertThat(goods.eligibility.mutualMarketEntryAllowed).isNull()
        assertThat(goods.jointSupply.regionalMandatoryRule).isNull()
        assertThat(service.amount.budgetAmount?.longValue()).isEqualTo(6_000L)
        assertThat(service.eligibility.performanceCompetition).isFalse()
        assertThat(service.eligibility.manufacturingRestrictionRequired).isFalse()
        assertThat(service.eligibility.mutualMarketEntryAllowed).isNull()
    }

    @Test
    @DisplayName("누락·null·blank와 0원은 false 기본값으로 축소하지 않고 서로 구분한다")
    fun normalize_missingBlankAndZero_preservesNullAndZero() {
        val missing = success("{}", BidType.CONSTRUCTION)
        val blank =
            success(
                """
                {"bdgtAmt":"  ","intrbidYn":" ","cmmnSpldmdAgrmntClseDt":" "}
                """,
                BidType.CONSTRUCTION,
            )
        val zero = success("""{"bdgtAmt":"0","presmptPrce":0,"VAT":"0"}""", BidType.CONSTRUCTION)

        assertThat(missing.amount.budgetAmount).isNull()
        assertThat(missing.procedure.internationalBid).isNull()
        assertThat(blank.amount.budgetAmount).isNull()
        assertThat(blank.procedure.internationalBid).isNull()
        assertThat(blank.jointSupply.agreementDeadlineAt).isNull()
        assertThat(zero.amount.budgetAmount?.longValue()).isZero()
        assertThat(zero.amount.estimatedPrice?.longValue()).isZero()
        assertThat(zero.amount.vatAmount?.longValue()).isZero()
    }

    @Test
    @DisplayName("금액의 음수·소수·타입·Long 범위와 사업금액 overflow를 필드 오류로 거부한다")
    fun normalize_invalidAmounts_returnsFieldFailure() {
        val cases =
            listOf(
                """{"bdgtAmt":"-1"}""" to "bdgtAmt",
                """{"asignBdgtAmt":"1.5"}""" to "asignBdgtAmt",
                """{"presmptPrce":[]}""" to "presmptPrce",
                """{"VAT":"9223372036854775808"}""" to "VAT",
                """{"presmptPrce":"9223372036854775807","VAT":"1"}""" to "VAT",
            )

        cases.forEach { (json, expectedField) ->
            val bidType = if (expectedField == "asignBdgtAmt") BidType.GOODS else BidType.CONSTRUCTION
            assertThat(failure(json, bidType).field).isEqualTo(expectedField)
        }
    }

    @Test
    @DisplayName("지원하지 않는 Y/N과 업무별 비적용 필드의 의미 있는 값은 원천 모순으로 거부한다")
    fun normalize_invalidYesNoOrNonApplicableValue_returnsFieldFailure() {
        assertThat(failure("""{"intrbidYn":"y"}""", BidType.CONSTRUCTION).field).isEqualTo("intrbidYn")
        assertThat(failure("""{"rbidPermsnYn":true}""", BidType.CONSTRUCTION).field).isEqualTo("rbidPermsnYn")
        assertThat(failure("""{"arsltCmptYn":"N"}""", BidType.GOODS).field).isEqualTo("arsltCmptYn")
        assertThat(failure("""{"mnfctYn":"N"}""", BidType.CONSTRUCTION).field).isEqualTo("mnfctYn")
        assertThat(failure("""{"mtltyAdvcPsblYn":"N"}""", BidType.SERVICE).field).isEqualTo("mtltyAdvcPsblYn")
        assertThat(failure("""{"rgnDutyJntcontrctYn":"N"}""", BidType.GOODS).field).isEqualTo("rgnDutyJntcontrctYn")
    }

    @Test
    @DisplayName("협정서 마감은 분·초 형식만 엄격히 허용한다")
    fun normalize_agreementDeadline_acceptsOnlyOfficialFormats() {
        val minute = success("""{"cmmnSpldmdAgrmntClseDt":"2026-08-15 18:30"}""", BidType.CONSTRUCTION)
        val second = success("""{"cmmnSpldmdAgrmntClseDt":"2026-08-15 18:30:59"}""", BidType.CONSTRUCTION)

        assertThat(minute.jointSupply.agreementDeadlineAt).isEqualTo(LocalDateTime.of(2026, 8, 15, 18, 30))
        assertThat(second.jointSupply.agreementDeadlineAt).isEqualTo(LocalDateTime.of(2026, 8, 15, 18, 30, 59))
        assertThat(failure("""{"cmmnSpldmdAgrmntClseDt":"2026-02-29 18:30"}""", BidType.CONSTRUCTION).field)
            .isEqualTo("cmmnSpldmdAgrmntClseDt")
        assertThat(failure("""{"cmmnSpldmdAgrmntClseDt":"2026-08-15T18:30:00"}""", BidType.CONSTRUCTION).field)
            .isEqualTo("cmmnSpldmdAgrmntClseDt")
    }

    @Test
    @DisplayName("선택 문자열은 최대 길이 경계를 허용하되 초과·제어문자·비문자 타입을 거부한다")
    fun normalize_optionalText_enforcesBoundaryAndType() {
        val atBoundary = success("""{"cmmnSpldmdMethdNm":"${"a".repeat(50)}"}""", BidType.CONSTRUCTION)

        assertThat(atBoundary.jointSupply.methodName).hasSize(50)
        assertThat(failure("""{"cmmnSpldmdMethdNm":"${"a".repeat(51)}"}""", BidType.CONSTRUCTION).field).isEqualTo("cmmnSpldmdMethdNm")
        assertThat(failure("""{"cmmnSpldmdMethdNm":"a\u0001b"}""", BidType.CONSTRUCTION).field).isEqualTo("cmmnSpldmdMethdNm")
        assertThat(failure("""{"refNo":123}""", BidType.CONSTRUCTION).field).isEqualTo("refNo")
        assertThat(failure("""{"cmmnSpldmdAgrmntClseDt":"2026-08-15\t18:30"}""", BidType.CONSTRUCTION).field)
            .isEqualTo("cmmnSpldmdAgrmntClseDt")
    }

    @Test
    @DisplayName("참조번호와 채권자명은 저장 길이를 넘거나 제어문자가 있으면 그 칸만 비우고 공고는 받는다")
    fun normalize_displayOnlyTextOutOfRange_dropsOnlyThatField() {
        val atBoundary = success("""{"refNo":"${"a".repeat(105)}","crdtrNm":"${"b".repeat(200)}"}""", BidType.SERVICE)
        assertThat(atBoundary.procedure.referenceNumber).hasSize(105)
        assertThat(atBoundary.procedure.bidSecurityCreditorName).hasSize(200)

        val tooLongReference = success("""{"refNo":"${"a".repeat(106)}","crdtrNm":"조달청장"}""", BidType.SERVICE)
        assertThat(tooLongReference.procedure.referenceNumber).isNull()
        assertThat(tooLongReference.procedure.bidSecurityCreditorName).isEqualTo("조달청장")

        val invalidCreditor = success("""{"refNo":"REF-1","crdtrNm":"조달\u0001청장"}""", BidType.SERVICE)
        assertThat(invalidCreditor.procedure.referenceNumber).isEqualTo("REF-1")
        assertThat(invalidCreditor.procedure.bidSecurityCreditorName).isNull()
    }

    @Test
    @DisplayName("선택 문자열 중간의 탭과 줄바꿈은 공백으로 바꿔 값을 보존한다")
    fun normalize_optionalTextWithInnerTab_replacesWithSpace() {
        val result = success("""{"refNo":"재정지원사업실-\t5352","crdtrNm":"특별조사위원회\r\n위원장"}""", BidType.SERVICE)

        assertThat(result.procedure.referenceNumber).isEqualTo("재정지원사업실- 5352")
        assertThat(result.procedure.bidSecurityCreditorName).isEqualTo("특별조사위원회 위원장")
    }

    private fun success(
        json: String,
        bidType: BidType,
    ): NaraBidNoticeOfficialMetadataNormalizer.Result.Success {
        val result = normalizer.normalize(jsonMapper.readTree(json), bidType)
        assertThat(result).isInstanceOf(NaraBidNoticeOfficialMetadataNormalizer.Result.Success::class.java)
        return result as NaraBidNoticeOfficialMetadataNormalizer.Result.Success
    }

    private fun failure(
        json: String,
        bidType: BidType,
    ): NaraBidNoticeOfficialMetadataNormalizer.Result.Failure {
        val result = normalizer.normalize(jsonMapper.readTree(json), bidType)
        assertThat(result).isInstanceOf(NaraBidNoticeOfficialMetadataNormalizer.Result.Failure::class.java)
        return result as NaraBidNoticeOfficialMetadataNormalizer.Result.Failure
    }
}
