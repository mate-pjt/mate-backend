package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.query.IndustrySearchPortQuery
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryFilterCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchItemReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchReadModel
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

class IndustryMasterServiceTest {
    @Test
    @DisplayName("bulk upsert command를 persistence save command로 변환해 전달하고 결과를 반환한다")
    fun upsertAll_delegatesSaveCommandsAndReturnsResult() {
        val port =
            FakeIndustryMasterPort(
                saveResult =
                    IndustryMasterSaveResult(
                        requestedCount = 2,
                        insertedCount = 1,
                        updatedCount = 1,
                        skippedDeletedCount = 0,
                    ),
            )
        val service = service(port)

        val result =
            service.upsertAll(
                listOf(
                    command(
                        code = "0037",
                        name = "전기공사업",
                        categoryCodes = listOf("ELECTRIC_COMM_FIRE", "ELECTRIC_COMM_FIRE"),
                    ),
                    command(code = "0036", name = "정보통신공사업", categoryCodes = listOf("ELECTRIC_COMM_FIRE")),
                ),
            )

        assertThat(port.saveCommands).hasSize(2)
        assertThat(port.saveCommands.first())
            .isEqualTo(
                saveCommand(
                    code = "0037",
                    name = "전기공사업",
                    categoryCodes = listOf("ELECTRIC_COMM_FIRE"),
                ),
            )
        assertThat(result.requestedCount).isEqualTo(2)
        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(result.skippedDeletedCount).isZero()
    }

    @Test
    @DisplayName("단건 upsert helper는 bulk upsert 계약을 사용한다")
    fun upsert_singleCommand_delegatesAsSingleItemBulk() {
        val port = FakeIndustryMasterPort(saveResult = IndustryMasterSaveResult(1, 1, 0, 0))
        val service = service(port)

        val result = service.upsert(command(code = "0001", name = "토목공사업"))

        assertThat(port.saveCommands).hasSize(1)
        assertThat(port.saveCommands.single().code).isEqualTo("0001")
        assertThat(result.requestedCount).isEqualTo(1)
        assertThat(result.insertedCount).isEqualTo(1)
    }

    @Test
    @DisplayName("빈 bulk upsert는 persistence port를 호출하지 않고 0건 결과를 반환한다")
    fun upsertAll_emptyCommands_returnsEmptyResult() {
        val port = FakeIndustryMasterPort()
        val service = service(port)

        val result = service.upsertAll(emptyList())

        assertThat(port.saveCommands).isEmpty()
        assertThat(result.requestedCount).isZero()
        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedDeletedCount).isZero()
    }

    @Test
    @DisplayName("업종 코드가 비어 있으면 400 도메인 예외로 거절한다")
    fun upsertAll_blankCode_throwsInvalidInput() {
        val service = service(FakeIndustryMasterPort())

        assertThatThrownBy { service.upsertAll(listOf(command(code = " ", name = "전기공사업"))) }
            .isInstanceOf(MateException::class.java)
            .hasMessage("업종 코드는 비어 있을 수 없습니다.")
            .extracting("errorCode")
            .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_CODE)
    }

    @Test
    @DisplayName("업종명이 비어 있으면 400 도메인 예외로 거절한다")
    fun upsertAll_blankName_throwsInvalidInput() {
        val service = service(FakeIndustryMasterPort())

        assertThatThrownBy { service.upsertAll(listOf(command(code = "0037", name = " "))) }
            .isInstanceOf(MateException::class.java)
            .hasMessage("업종명은 비어 있을 수 없습니다. code=0037")
            .extracting("errorCode")
            .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_NAME)
    }

    @Test
    @DisplayName("Mate 대분류 코드가 비어 있으면 400 도메인 예외로 거절한다")
    fun upsertAll_blankCategoryCode_throwsInvalidInput() {
        val service = service(FakeIndustryMasterPort())

        assertThatThrownBy { service.upsertAll(listOf(command(code = "0037", name = "전기공사업", categoryCodes = listOf(" ")))) }
            .isInstanceOf(MateException::class.java)
            .hasMessage("Mate 대분류 코드는 비어 있을 수 없습니다. industryCode=0037")
            .extracting("errorCode")
            .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE)
    }

    @Test
    @DisplayName("업종 코드를 persistence port에 전달하고 조회 결과를 application result로 변환한다")
    fun getIndustryByCode_existingIndustry_returnsResult() {
        val port = FakeIndustryMasterPort(readModel = readModel())
        val service = service(port)

        val result = service.getIndustryByCode("0037")

        assertThat(port.findCode).isEqualTo("0037")
        assertThat(result?.code).isEqualTo("0037")
        assertThat(result?.name).isEqualTo("전기공사업")
        assertThat(result?.classificationCode).isEqualTo("61")
        assertThat(result?.categoryCodes).containsExactly("ELECTRIC_COMM_FIRE")
    }

    @Test
    @DisplayName("업종 코드 조회 결과가 없으면 null을 반환한다")
    fun getIndustryByCode_missingIndustry_returnsNull() {
        val port = FakeIndustryMasterPort(readModel = null)
        val service = service(port)

        val result = service.getIndustryByCode("9999")

        assertThat(port.findCode).isEqualTo("9999")
        assertThat(result).isNull()
    }

    @Test
    @DisplayName("대분류 목록을 조회하고 application result로 변환한다")
    fun getCategories_returnsCategoryResults() {
        val port =
            FakeIndustryMasterPort(
                categories =
                    listOf(
                        IndustryCategoryReadModel(
                            code = "ELECTRIC_COMM_FIRE",
                            name = "전기/통신/소방",
                            displayMode = "VISIBLE",
                            sortOrder = 3,
                            isActive = true,
                        ),
                    ),
            )
        val service = service(port)

        val result = service.getCategories()

        assertThat(result).hasSize(1)
        assertThat(result.single().code).isEqualTo("ELECTRIC_COMM_FIRE")
        assertThat(result.single().name).isEqualTo("전기/통신/소방")
        assertThat(result.single().displayMode).isEqualTo("VISIBLE")
        assertThat(result.single().sortOrder).isEqualTo(3)
        assertThat(result.single().isActive).isTrue()
    }

    @Test
    @DisplayName("필터 대분류 목록을 조회하고 active 업종 수를 application result로 변환한다")
    fun getFilterCategories_returnsCategoryResultsWithIndustryCount() {
        val port =
            FakeIndustryMasterPort(
                filterCategories =
                    listOf(
                        IndustryFilterCategoryReadModel(
                            code = "GENERAL_CONSTRUCTION",
                            name = "종합건설",
                            displayMode = "VISIBLE",
                            sortOrder = 1,
                            industryCount = 12,
                        ),
                        IndustryFilterCategoryReadModel(
                            code = "IT_SOFTWARE",
                            name = "IT/소프트웨어",
                            displayMode = "SEARCH_ONLY",
                            sortOrder = 8,
                            industryCount = 3,
                        ),
                    ),
            )
        val service = service(port)

        val result = service.getFilterCategories()

        assertThat(result.categories)
            .extracting<String> { it.code }
            .containsExactly("GENERAL_CONSTRUCTION", "IT_SOFTWARE")
        assertThat(result.categories.first().industryCount).isEqualTo(12)
        assertThat(result.categories.last().displayMode).isEqualTo("SEARCH_ONLY")
    }

    @Test
    @DisplayName("업종 검색 조건을 정규화해 persistence port로 전달하고 결과를 변환한다")
    fun searchIndustries_trimmedQuery_returnsSearchResult() {
        val port =
            FakeIndustryMasterPort(
                searchReadModel =
                    IndustrySearchReadModel(
                        items =
                            listOf(
                                IndustrySearchItemReadModel(
                                    industryId = 42L,
                                    code = "0037",
                                    name = "전기공사업",
                                    classificationCode = "61",
                                    classificationName = "정보통신",
                                    categoryCodes = listOf("ELECTRIC_COMM_FIRE"),
                                ),
                            ),
                        totalCount = 1,
                    ),
            )
        val service = service(port)

        val result =
            service.searchIndustries(
                IndustrySearchQuery(
                    categoryCode = " ELECTRIC_COMM_FIRE ",
                    keyword = " 전기 ",
                ),
            )

        assertThat(port.searchQuery)
            .isEqualTo(
                IndustrySearchPortQuery(
                    categoryCode = "ELECTRIC_COMM_FIRE",
                    keyword = "전기",
                ),
            )
        assertThat(result.totalCount).isEqualTo(1)
        assertThat(result.items.single().industryId).isEqualTo(42L)
        assertThat(result.items.single().code).isEqualTo("0037")
        assertThat(result.items.single().name).isEqualTo("전기공사업")
        assertThat(result.items.single().classificationCode).isEqualTo("61")
        assertThat(result.items.single().categoryCodes).containsExactly("ELECTRIC_COMM_FIRE")
    }

    @Test
    @DisplayName("blank 업종 검색 조건은 null로 정규화해 persistence port로 전달한다")
    fun searchIndustries_blankQuery_passesNullQuery() {
        val port = FakeIndustryMasterPort()
        val service = service(port)

        val result =
            service.searchIndustries(
                IndustrySearchQuery(
                    categoryCode = "   ",
                    keyword = "\t",
                ),
            )

        assertThat(port.searchQuery).isEqualTo(IndustrySearchPortQuery(categoryCode = null, keyword = null))
        assertThat(result.items).isEmpty()
        assertThat(result.totalCount).isZero()
    }

    private class FakeIndustryMasterPort(
        private val saveResult: IndustryMasterSaveResult = IndustryMasterSaveResult(0, 0, 0, 0),
        private val readModel: IndustryMasterReadModel? = null,
        private val categories: List<IndustryCategoryReadModel> = emptyList(),
        private val filterCategories: List<IndustryFilterCategoryReadModel> = emptyList(),
        private val searchReadModel: IndustrySearchReadModel = IndustrySearchReadModel(items = emptyList(), totalCount = 0),
    ) : IndustryMasterPort {
        val saveCommands = mutableListOf<IndustryMasterSaveCommand>()
        var savedAt: OffsetDateTime? = null
        var findCode: String? = null
        var searchQuery: IndustrySearchPortQuery? = null

        override fun saveAll(
            commands: List<IndustryMasterSaveCommand>,
            savedAt: OffsetDateTime,
        ): IndustryMasterSaveResult {
            saveCommands += commands
            this.savedAt = savedAt
            return saveResult
        }

        override fun findByCode(code: String): IndustryMasterReadModel? {
            findCode = code
            return readModel
        }

        override fun findCategories(): List<IndustryCategoryReadModel> = categories

        override fun findFilterCategories(): List<IndustryFilterCategoryReadModel> = filterCategories

        override fun searchIndustries(query: IndustrySearchPortQuery): IndustrySearchReadModel {
            searchQuery = query
            return searchReadModel
        }
    }

    private fun command(
        code: String,
        name: String,
        categoryCodes: List<String> = emptyList(),
    ): IndustryMasterUpsertCommand =
        IndustryMasterUpsertCommand(
            code = code,
            name = name,
            classificationCode = "61",
            classificationName = "정보통신",
            baseLawName = "전기공사업법",
            baseLawArticle = "제4조",
            baseLawUrl = "https://example.com/law",
            relatedRegulation = "전기공사업 등록",
            includedLicenseText = "[1^0037^전기공사업]",
            isActive = true,
            registeredAt = LocalDateTime.of(2006, 1, 12, 18, 7, 22),
            changedAt = LocalDateTime.of(2024, 5, 2, 11, 0, 48),
            categoryCodes = categoryCodes,
        )

    private fun saveCommand(
        code: String,
        name: String,
        categoryCodes: List<String>,
    ): IndustryMasterSaveCommand =
        IndustryMasterSaveCommand(
            code = code,
            name = name,
            classificationCode = "61",
            classificationName = "정보통신",
            baseLawName = "전기공사업법",
            baseLawArticle = "제4조",
            baseLawUrl = "https://example.com/law",
            relatedRegulation = "전기공사업 등록",
            includedLicenseText = "[1^0037^전기공사업]",
            isActive = true,
            registeredAt = OffsetDateTime.parse("2006-01-12T18:07:22+09:00"),
            changedAt = OffsetDateTime.parse("2024-05-02T11:00:48+09:00"),
            categoryCodes = categoryCodes,
        )

    private fun readModel(): IndustryMasterReadModel =
        IndustryMasterReadModel(
            code = "0037",
            name = "전기공사업",
            classificationCode = "61",
            classificationName = "정보통신",
            baseLawName = "전기공사업법",
            baseLawArticle = "제4조",
            baseLawUrl = "https://example.com/law",
            relatedRegulation = "전기공사업 등록",
            includedLicenseText = "[1^0037^전기공사업]",
            isActive = true,
            registeredAt = LocalDateTime.of(2006, 1, 12, 18, 7, 22),
            changedAt = LocalDateTime.of(2024, 5, 2, 11, 0, 48),
            categoryCodes = listOf("ELECTRIC_COMM_FIRE"),
        )

    private fun service(port: IndustryMasterPort): IndustryMasterService =
        IndustryMasterService(port, IndustryMasterWriter(port, FIXED_CLOCK))

    companion object {
        private val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-07-02T00:00:00Z"), ZoneId.of("Asia/Seoul"))
    }
}
