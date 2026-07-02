package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.Advised
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.interceptor.TransactionInterceptor
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, IndustryMasterServiceFixedClockConfiguration::class)
class IndustryMasterServiceIntegrationTest {
    @Autowired
    private lateinit var industryMasterUseCase: IndustryMasterUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE industry_category_mappings RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE industries RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("업종 마스터를 use case로 저장하면 code 조회에서 같은 application 의미로 반환된다")
    fun upsertAll_thenGetIndustryByCode_returnsSavedApplicationMeaning() {
        val command =
            command(
                code = "0001",
                categoryCodes = listOf("GENERAL_CONSTRUCTION"),
            )

        val saveResult = industryMasterUseCase.upsertAll(listOf(command))
        val industry = requireNotNull(industryMasterUseCase.getIndustryByCode("0001"))

        assertThat(saveResult.requestedCount).isEqualTo(1)
        assertThat(saveResult.insertedCount).isEqualTo(1)
        assertThat(saveResult.updatedCount).isZero()
        assertThat(saveResult.skippedDeletedCount).isZero()
        assertThat(industry.code).isEqualTo(command.code)
        assertThat(industry.name).isEqualTo(command.name)
        assertThat(industry.classificationCode).isEqualTo(command.classificationCode)
        assertThat(industry.classificationName).isEqualTo(command.classificationName)
        assertThat(industry.baseLawName).isEqualTo(command.baseLawName)
        assertThat(industry.baseLawArticle).isEqualTo(command.baseLawArticle)
        assertThat(industry.baseLawUrl).isEqualTo(command.baseLawUrl)
        assertThat(industry.relatedRegulation).isEqualTo(command.relatedRegulation)
        assertThat(industry.includedLicenseText).isEqualTo(command.includedLicenseText)
        assertThat(industry.isActive).isEqualTo(command.isActive)
        assertThat(industry.registeredAt).isEqualTo(command.registeredAt)
        assertThat(industry.changedAt).isEqualTo(command.changedAt)
        assertThat(industry.categoryCodes).containsExactly("GENERAL_CONSTRUCTION")
    }

    @Test
    @DisplayName("seed 대분류 목록은 use case에서 조회된다")
    fun getCategories_seededCategories_returnsGeneralConstruction() {
        val categories = industryMasterUseCase.getCategories()

        val generalConstruction = categories.first { it.code == "GENERAL_CONSTRUCTION" }
        assertThat(generalConstruction.name).isEqualTo("종합건설")
        assertThat(generalConstruction.displayMode).isEqualTo("VISIBLE")
        assertThat(generalConstruction.sortOrder).isEqualTo(1)
        assertThat(generalConstruction.isActive).isTrue()
    }

    @Test
    @DisplayName("저장 중 대분류 검증이 실패하면 service transaction이 전체 저장을 rollback한다")
    fun upsertAll_unknownCategoryCode_rollsBackEntireSave() {
        assertThatThrownBy {
            industryMasterUseCase.upsertAll(
                listOf(
                    command(code = "0001", categoryCodes = listOf("GENERAL_CONSTRUCTION")),
                    command(code = "0002", categoryCodes = listOf("UNKNOWN_CATEGORY")),
                ),
            )
        }.isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE)

        assertThat(countIndustries()).isZero()
        assertThat(countMappings()).isZero()
    }

    @Test
    @DisplayName("업종 마스터 use case bean은 transaction advisor를 가진 Spring AOP proxy이다")
    fun useCaseBean_springContext_hasTransactionAdvisor() {
        assertThat(AopUtils.isAopProxy(industryMasterUseCase)).isTrue()

        val advices = (industryMasterUseCase as Advised).advisors.map { it.advice }
        assertThat(advices).anyMatch { it is TransactionInterceptor }
    }

    private fun command(
        code: String,
        categoryCodes: List<String>,
    ): IndustryMasterUpsertCommand =
        IndustryMasterUpsertCommand(
            code = code,
            name = "테스트 업종",
            classificationCode = "01",
            classificationName = "공사업",
            baseLawName = "건설산업기본법",
            baseLawArticle = "제9조",
            baseLawUrl = "https://example.com/law",
            relatedRegulation = "관련 규정",
            includedLicenseText = "포함 면허",
            isActive = true,
            registeredAt = LocalDateTime.of(2026, 1, 1, 9, 0),
            changedAt = LocalDateTime.of(2026, 2, 1, 9, 0),
            categoryCodes = categoryCodes,
        )

    private fun countIndustries(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM industries", Int::class.java) ?: 0

    private fun countMappings(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM industry_category_mappings", Int::class.java) ?: 0
}

@TestConfiguration(proxyBeanMethods = false)
class IndustryMasterServiceFixedClockConfiguration {
    @Bean
    @Primary
    fun industryMasterServiceFixedClock(): Clock = Clock.fixed(Instant.parse("2026-07-02T00:00:00Z"), ZoneId.of("Asia/Seoul"))
}
