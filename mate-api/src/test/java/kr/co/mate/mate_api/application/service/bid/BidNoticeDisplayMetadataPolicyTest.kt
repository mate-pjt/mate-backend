package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeJointSupplyAgreementReceiptType
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeMetadataAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeRegionalMandatoryStatus
import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeDisplayMetadataPolicyTest {
    @Test
    @DisplayName("Boolean 표시값은 제공·미제공·비적용을 false 기본값 없이 구분한다")
    fun booleanMetadata_distinguishesAvailability() {
        assertThat(BidNoticeDisplayMetadataPolicy.booleanMetadata(true, applicable = true).availability)
            .isEqualTo(BidNoticeMetadataAvailability.PROVIDED)
        assertThat(BidNoticeDisplayMetadataPolicy.booleanMetadata(false, applicable = true).value).isFalse()
        assertThat(BidNoticeDisplayMetadataPolicy.booleanMetadata(null, applicable = true).availability)
            .isEqualTo(BidNoticeMetadataAvailability.NOT_PROVIDED)
        assertThat(BidNoticeDisplayMetadataPolicy.booleanMetadata(null, applicable = false).availability)
            .isEqualTo(BidNoticeMetadataAvailability.NOT_APPLICABLE)
    }

    @Test
    @DisplayName("비적용 Boolean에 저장값이 있으면 C006 불변식 오류다")
    fun booleanMetadata_nonApplicableValue_throwsC006() {
        assertC006 {
            BidNoticeDisplayMetadataPolicy.booleanMetadata(false, applicable = false)
        }
    }

    @Test
    @DisplayName("사업금액은 추정가격과 VAT가 모두 있을 때만 합산하고 overflow는 C006이다")
    fun projectAmount_requiresBothValuesAndRejectsOverflow() {
        assertThat(BidNoticeDisplayMetadataPolicy.projectAmount(Money.wons(900L), Money.wons(100L))?.longValue())
            .isEqualTo(1_000L)
        assertThat(BidNoticeDisplayMetadataPolicy.projectAmount(null, Money.wons(100L))).isNull()
        assertThat(BidNoticeDisplayMetadataPolicy.projectAmount(Money.wons(900L), null)).isNull()
        assertC006 {
            BidNoticeDisplayMetadataPolicy.projectAmount(Money.wons(Long.MAX_VALUE), Money.wons(1L))
        }
    }

    @Test
    @DisplayName("사업금액과 순공사비 availability는 입력 완전성·업무 적용성·수집 성공을 구분한다")
    fun amountAvailability_distinguishesDisplayMeaning() {
        assertThat(BidNoticeDisplayMetadataPolicy.projectAmountAvailability(true, true))
            .isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(BidNoticeDisplayMetadataPolicy.projectAmountAvailability(true, false))
            .isEqualTo(BidNoticeValueAvailability.INCOMPLETE_INPUT)
        assertThat(
            BidNoticeDisplayMetadataPolicy.pureConstructionCostAvailability(
                BidType.CONSTRUCTION,
                BidNoticeSectionCollectionStatus.PENDING,
                false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertThat(
            BidNoticeDisplayMetadataPolicy.pureConstructionCostAvailability(
                BidType.CONSTRUCTION,
                BidNoticeSectionCollectionStatus.PARTIALLY_FAILED,
                false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.NOT_EVALUATED)
        assertThat(
            BidNoticeDisplayMetadataPolicy.pureConstructionCostAvailability(
                BidType.CONSTRUCTION,
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.SOURCE_NOT_PROVIDED)
        assertThat(
            BidNoticeDisplayMetadataPolicy.pureConstructionCostAvailability(
                BidType.GOODS,
                BidNoticeSectionCollectionStatus.SUCCEEDED,
                false,
            ),
        ).isEqualTo(BidNoticeValueAvailability.NOT_APPLICABLE)
    }

    @Test
    @DisplayName("협정서 접수 원문은 명시된 다섯 상태와 기타 값으로 분류한다")
    fun agreementReceiptType_mapsOfficialLabels() {
        val cases =
            mapOf(
                null to BidNoticeJointSupplyAgreementReceiptType.NOT_PROVIDED,
                "전자" to BidNoticeJointSupplyAgreementReceiptType.ELECTRONIC,
                "전자문서" to BidNoticeJointSupplyAgreementReceiptType.ELECTRONIC,
                "수기" to BidNoticeJointSupplyAgreementReceiptType.MANUAL,
                "없음" to BidNoticeJointSupplyAgreementReceiptType.NOT_REQUIRED,
                "공고서참고" to BidNoticeJointSupplyAgreementReceiptType.REFER_TO_NOTICE,
                "공고서참조" to BidNoticeJointSupplyAgreementReceiptType.REFER_TO_NOTICE,
                "우편" to BidNoticeJointSupplyAgreementReceiptType.OTHER,
            )

        cases.forEach { (raw, expected) ->
            assertThat(BidNoticeDisplayMetadataPolicy.agreementReceiptType(raw)).isEqualTo(expected)
        }
    }

    @Test
    @DisplayName("협정서 마감 상태는 날짜 존재를 우선하고 접수 불필요일 때만 비적용이다")
    fun agreementDeadlineAvailability_usesDeadlineAndReceiptType() {
        assertThat(
            BidNoticeDisplayMetadataPolicy.agreementDeadlineAvailability(
                hasDeadline = true,
                BidNoticeJointSupplyAgreementReceiptType.NOT_REQUIRED,
            ),
        ).isEqualTo(BidNoticeMetadataAvailability.PROVIDED)
        assertThat(
            BidNoticeDisplayMetadataPolicy.agreementDeadlineAvailability(
                hasDeadline = false,
                BidNoticeJointSupplyAgreementReceiptType.NOT_REQUIRED,
            ),
        ).isEqualTo(BidNoticeMetadataAvailability.NOT_APPLICABLE)
        assertThat(
            BidNoticeDisplayMetadataPolicy.agreementDeadlineAvailability(
                hasDeadline = false,
                BidNoticeJointSupplyAgreementReceiptType.ELECTRONIC,
            ),
        ).isEqualTo(BidNoticeMetadataAvailability.NOT_PROVIDED)
    }

    @Test
    @DisplayName("지역의무공동도급은 공사의 Y·N·누락과 비공사의 비적용을 각각 보존한다")
    fun regionalMandatoryStatus_preservesRuleMeanings() {
        assertThat(
            BidNoticeDisplayMetadataPolicy.regionalMandatoryStatus(
                BidType.CONSTRUCTION,
                RegionalMandatoryJointContractRule.APPLICABLE,
            ),
        ).isEqualTo(BidNoticeRegionalMandatoryStatus.APPLICABLE)
        assertThat(
            BidNoticeDisplayMetadataPolicy.regionalMandatoryStatus(
                BidType.CONSTRUCTION,
                RegionalMandatoryJointContractRule.REFER_TO_NOTICE,
            ),
        ).isEqualTo(BidNoticeRegionalMandatoryStatus.REFER_TO_NOTICE)
        assertThat(BidNoticeDisplayMetadataPolicy.regionalMandatoryStatus(BidType.CONSTRUCTION, null))
            .isEqualTo(BidNoticeRegionalMandatoryStatus.NOT_PROVIDED)
        assertThat(BidNoticeDisplayMetadataPolicy.regionalMandatoryStatus(BidType.GOODS, null))
            .isEqualTo(BidNoticeRegionalMandatoryStatus.NOT_APPLICABLE)
    }

    @Test
    @DisplayName("비공사 공고에 지역의무공동도급 규칙이 저장되어 있으면 C006이다")
    fun regionalMandatoryStatus_nonConstructionRule_throwsC006() {
        assertC006 {
            BidNoticeDisplayMetadataPolicy.regionalMandatoryStatus(
                BidType.SERVICE,
                RegionalMandatoryJointContractRule.REFER_TO_NOTICE,
            )
        }
    }

    private fun assertC006(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }
}
