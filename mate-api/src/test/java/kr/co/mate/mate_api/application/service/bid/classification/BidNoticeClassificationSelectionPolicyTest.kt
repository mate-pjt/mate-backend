package kr.co.mate.mate_api.application.service.bid.classification

import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogReadModel
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeResultClassificationIdentityPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.OffsetDateTime

class BidNoticeClassificationSelectionPolicyTest {
    @ParameterizedTest
    @ValueSource(strings = ["", "00", "01", "-1", "1.0", "true", " 1"])
    @DisplayName("분류 query는 정규화된 0 또는 양의 10진 문자열이 아니면 C001로 거부한다")
    fun select_invalidRequestedClassification_throwsInvalidInput(value: String) {
        val resolver = resolver(catalog(BidType.GOODS, "1"))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, value))
        }
    }

    @Test
    @DisplayName("공사 공고는 분류 query를 C001로 거부한다")
    fun select_constructionWithClassification_throwsInvalidInput() {
        val resolver = resolver(catalog(BidType.CONSTRUCTION))

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, "1"))
        }
    }

    @Test
    @DisplayName("현재 공고 catalog가 소유하지 않은 분류는 C003으로 거부한다")
    fun select_classificationOwnedByAnotherNotice_throwsNotFound() {
        val resolver = resolver(catalog(BidType.SERVICE, "2"))

        assertError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, "3"))
        }
    }

    @Test
    @DisplayName("전체 분류는 overflow 없이 숫자 의미 순서로 정렬된다")
    fun select_allClassifications_sortsByNumericMeaning() {
        val resolver = resolver(catalog(BidType.GOODS, MAX_LENGTH_VALUE, "10", "2", "1", "0"))

        val selection =
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, null))
                as BidNoticeClassificationSelection.AllClassifications

        assertThat(selection.classifications.map { it.bidClsfcNo })
            .containsExactly("0", "1", "2", "10", MAX_LENGTH_VALUE)
    }

    @Test
    @DisplayName("선택 분류는 immutable 전체 catalog에 정확히 한 번 포함된다")
    fun select_selectedClassification_preservesImmutableWholeCatalog() {
        val resolver = resolver(catalog(BidType.SERVICE, "10", "2", "1"))

        val selection =
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, "2"))
                as BidNoticeClassificationSelection.SelectedClassification

        assertThat(selection.classification.bidClsfcNo).isEqualTo("2")
        assertThat(selection.classifications.map { it.bidClsfcNo }).containsExactly("1", "2", "10")
        assertThat(selection.classifications.count { it.bidClsfcNo == selection.classification.bidClsfcNo }).isEqualTo(1)
        assertThatThrownBy {
            (selection.classifications as MutableList).add(selection.classification)
        }.isInstanceOf(UnsupportedOperationException::class.java)
    }

    @Test
    @DisplayName("공개 catalog의 분류 0을 선택할 수 있다")
    fun select_zeroClassification() {
        val selection =
            resolver(catalog(BidType.SERVICE, "0", "1"))
                .resolve(BidNoticeClassificationSelectionQuery(1L, "0"))
                as BidNoticeClassificationSelection.SelectedClassification
        assertThat(selection.classification.bidClsfcNo).isEqualTo("0")
    }

    @Test
    @DisplayName("직접 생성한 선택 분류가 전체 catalog에 없으면 C006으로 거부한다")
    fun selectedClassification_missingSelectedIdentity_throwsConsistencyError() {
        val selected = BidNoticeClassification("2", OBSERVED_AT)

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            BidNoticeClassificationSelection.SelectedClassification(
                bidNoticeId = 1L,
                businessType = BidType.GOODS,
                classification = selected,
                classifications = listOf(BidNoticeClassification("1", OBSERVED_AT)),
            )
        }
    }

    @Test
    @DisplayName("직접 생성한 선택 분류가 전체 catalog에 중복되면 C006으로 거부한다")
    fun selectedClassification_duplicateSelectedIdentity_throwsConsistencyError() {
        val selected = BidNoticeClassification("2", OBSERVED_AT)

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            BidNoticeClassificationSelection.SelectedClassification(
                bidNoticeId = 1L,
                businessType = BidType.SERVICE,
                classification = selected,
                classifications = listOf(selected, selected),
            )
        }
    }

    @ParameterizedTest
    @CsvSource(
        "1, true",
        "2, true",
        "10, true",
        "01, false",
        "0, true",
        "가, false",
    )
    @DisplayName("canonical identity는 ASCII 0 또는 양의 10진 문자열만 허용한다")
    fun identityPolicy_asciiPositiveDecimalBoundary(
        value: String,
        expected: Boolean,
    ) {
        assertThat(BidNoticeClassificationIdentityPolicy.isCanonical(value)).isEqualTo(expected)
    }

    @Test
    @DisplayName("canonical identity는 50자를 허용하고 51자를 거부한다")
    fun identityPolicy_maxLengthBoundary() {
        assertThat(BidNoticeClassificationIdentityPolicy.isCanonical(MAX_LENGTH_VALUE)).isTrue()
        assertThat(BidNoticeClassificationIdentityPolicy.isCanonical("1".repeat(51))).isFalse()
        assertThat(BidNoticeClassificationIdentityPolicy.isCanonical("")).isFalse()
    }

    @Test
    @DisplayName("공통 comparator는 길이 다음 문자열 순서로 숫자 의미를 정렬한다")
    fun identityPolicy_comparator_ordersByLengthThenString() {
        val values = listOf(MAX_LENGTH_VALUE, "10", "2", "1", "0").sortedWith(BidNoticeClassificationIdentityPolicy.comparator)

        assertThat(values).containsExactly("0", "1", "2", "10", MAX_LENGTH_VALUE)
    }

    @Test
    @DisplayName("공사 결과 key는 trim된 1..5자이고 물품 용역 결과는 0 또는 positive canonical이다")
    fun resultIdentityPolicy_preservesBusinessTypeBoundaries() {
        listOf("0", "1", "ABCDE").forEach { value ->
            assertThat(BidNoticeResultClassificationIdentityPolicy.isValid(BidType.CONSTRUCTION, value)).isTrue()
        }
        listOf<String?>(null, "", " ", " 1", "1 ", "123456").forEach { value ->
            assertThat(BidNoticeResultClassificationIdentityPolicy.isValid(BidType.CONSTRUCTION, value)).isFalse()
        }
        listOf(BidType.GOODS, BidType.SERVICE).forEach { bidType ->
            assertThat(BidNoticeResultClassificationIdentityPolicy.isValid(bidType, "2")).isTrue()
            assertThat(BidNoticeResultClassificationIdentityPolicy.isValid(bidType, "0")).isTrue()
        }
    }

    @Test
    @DisplayName("저장 catalog의 중복 분류 identity는 C006으로 거부한다")
    fun select_duplicateStoredClassification_throwsConsistencyError() {
        val resolver = resolver(catalog(BidType.GOODS, "1", "1"))

        assertError(GlobalErrorCode.INTERNAL_SERVER_ERROR) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, null))
        }
    }

    @Test
    @DisplayName("0 이하 공고 ID는 persistence 조회 전에 C001로 거부한다")
    fun resolve_nonPositiveNoticeId_doesNotQueryPersistence() {
        var called = false
        val resolver =
            BidNoticeClassificationSelectionResolver(
                BidNoticeClassificationCatalogQueryPort {
                    called = true
                    null
                },
                publicationGuard(),
            )

        assertError(GlobalErrorCode.INVALID_INPUT_VALUE) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(0L, null))
        }
        assertThat(called).isFalse()
    }

    @Test
    @DisplayName("활성 공고가 없으면 C003으로 거부한다")
    fun resolve_missingNotice_throwsNotFound() {
        val resolver =
            BidNoticeClassificationSelectionResolver(
                BidNoticeClassificationCatalogQueryPort { null },
                publicationGuard(),
            )

        assertError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, null))
        }
    }

    @Test
    @DisplayName("미공개 공고는 catalog를 읽기 전에 C003으로 거부한다")
    fun resolve_unpublishedNotice_rejectsBeforeCatalogRead() {
        var catalogQueried = false
        val resolver =
            BidNoticeClassificationSelectionResolver(
                BidNoticeClassificationCatalogQueryPort {
                    catalogQueried = true
                    catalog(BidType.CONSTRUCTION)
                },
                publicationGuard(published = false),
            )

        assertError(GlobalErrorCode.RESOURCE_NOT_FOUND) {
            resolver.resolve(BidNoticeClassificationSelectionQuery(1L, null))
        }
        assertThat(catalogQueried).isFalse()
    }

    private fun resolver(readModel: BidNoticeClassificationCatalogReadModel) =
        BidNoticeClassificationSelectionResolver(
            BidNoticeClassificationCatalogQueryPort { readModel },
            publicationGuard(),
        )

    private fun publicationGuard(published: Boolean = true) = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published })

    private fun catalog(
        bidType: BidType,
        vararg classificationNos: String,
    ) = BidNoticeClassificationCatalogReadModel(
        bidNoticeId = 1L,
        businessType = bidType,
        items =
            classificationNos.mapIndexed { index, value ->
                BidNoticeClassificationCatalogReadModel.Item(value, OBSERVED_AT.plusMinutes(index.toLong()))
            },
    )

    private fun assertError(
        errorCode: GlobalErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(errorCode)
            }
    }

    private companion object {
        val OBSERVED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T10:00:00+09:00")
        const val MAX_LENGTH_VALUE = "99999999999999999999999999999999999999999999999999"
    }
}
