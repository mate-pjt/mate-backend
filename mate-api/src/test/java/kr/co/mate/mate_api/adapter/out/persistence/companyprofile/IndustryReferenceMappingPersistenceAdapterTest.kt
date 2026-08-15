package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingPort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceSourceCodeMatchMode
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorByCodeQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorQuery
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.domain.companyprofile.IndustryLegalRegime
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMappingKind
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class IndustryReferenceMappingPersistenceAdapterTest {
    @Autowired
    private lateinit var mappingPort: IndustryReferenceMappingPort

    @Autowired
    private lateinit var bidNoticeReferencePort: BidNoticeConstructionCapabilityIndustryReferencePort

    @Autowired
    private lateinit var industryMasterPort: IndustryMasterPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `current code와 normalized current name은 active target만 반환한다`() {
        val byCode = mappingPort.findCurrentByExactCode("4989")
        val byName = mappingPort.findCurrentByNormalizedName(IndustryNameNormalizer.normalize("지반조성·포장공사업"))

        assertThat(byCode?.code).isEqualTo("4989")
        assertThat(byName.map { it.code }).containsExactly("4989")

        jdbc.update("UPDATE industries SET is_active=FALSE WHERE code='4989'")
        assertThat(mappingPort.findCurrentByExactCode("4989")).isNull()
        assertThat(mappingPort.findCurrentByNormalizedName("지반조성포장공사업")).isEmpty()
    }

    @Test
    fun `mapping 조회는 inactive deleted non-deterministic mapping과 inactive deleted target을 제외한다`() {
        val validTarget = insertIndustry("T100", "정상대상", active = true)
        val inactiveMappingTarget = insertIndustry("T101", "비활성매핑대상", active = true)
        val deletedMappingTarget = insertIndustry("T102", "삭제매핑대상", active = true)
        val nonDeterministicTarget = insertIndustry("T103", "비결정대상", active = true)
        val inactiveTarget = insertIndustry("T104", "비활성대상", active = false)
        val deletedTarget = insertIndustry("T105", "삭제대상", active = true, deleted = true)
        insertAlias(validTarget)
        insertAlias(inactiveMappingTarget, active = false)
        insertAlias(deletedMappingTarget, deleted = true)
        insertAlias(nonDeterministicTarget, deterministic = false)
        insertAlias(inactiveTarget)
        insertAlias(deletedTarget)

        val found =
            mappingPort.findMappings(
                IndustryReferenceMappingQuery(
                    sourceSystem = IndustryReferenceSourceSystem.G2B_REPORT,
                    legalRegime = IndustryLegalRegime.CONSTRUCTION,
                    sourceCode = null,
                    sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.GENERIC,
                    normalizedSourceName = "테스트별칭",
                    kind = IndustryReferenceMappingKind.NAME_ALIAS,
                ),
            )

        assertThat(found.map { it.target.code }).containsExactly("T100")
    }

    @Test
    fun `source scope와 legal regime를 정확히 제한한다`() {
        val reportTarget = insertIndustry("T200", "보고서대상", active = true)
        val commonTarget = insertIndustry("T201", "공통대상", active = true)
        val electricalTarget = insertIndustry("T202", "전기대상", active = true)
        insertAlias(reportTarget, sourceSystem = "G2B_REPORT")
        insertAlias(commonTarget, sourceSystem = "COMMON")
        insertAlias(electricalTarget, legalRegime = "ELECTRICAL")

        val report = findAliases(IndustryReferenceSourceSystem.G2B_REPORT, IndustryLegalRegime.CONSTRUCTION)
        val common = findAliases(IndustryReferenceSourceSystem.COMMON, IndustryLegalRegime.CONSTRUCTION)
        val electrical = findAliases(IndustryReferenceSourceSystem.G2B_REPORT, IndustryLegalRegime.ELECTRICAL)

        assertThat(report.map { it.target.code }).containsExactly("T200")
        assertThat(common.map { it.target.code }).containsExactly("T201")
        assertThat(electrical.map { it.target.code }).containsExactly("T202")
    }

    @Test
    fun `source code exact와 generic mapping은 서로 섞지 않고 조회한다`() {
        val exactTarget = insertIndustry("T300", "코드전용대상", active = true)
        val genericTarget = insertIndustry("T301", "일반대상", active = true)
        insertAlias(exactTarget, sourceCode = "OLD-01")
        insertAlias(genericTarget)

        val exact = findAliases(sourceCode = "OLD-01", sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.EXACT)
        val generic = findAliases(sourceCode = null, sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.GENERIC)

        assertThat(exact.map { it.target.code }).containsExactly("T300")
        assertThat(generic.map { it.target.code }).containsExactly("T301")
    }

    @Test
    fun `normalized current와 mapping 후보 조회는 ambiguity 판단에 필요한 두 target으로 제한한다`() {
        insertIndustry("T400", "경계 업종", active = true)
        insertIndustry("T401", "경계·업종", active = true)
        insertIndustry("T402", "경계ㆍ업종", active = true)
        val firstMappingTarget = insertIndustry("T410", "첫번째매핑대상", active = true)
        val secondMappingTarget = insertIndustry("T411", "두번째매핑대상", active = true)
        val thirdMappingTarget = insertIndustry("T412", "세번째매핑대상", active = true)
        insertAlias(firstMappingTarget)
        insertAlias(secondMappingTarget)
        insertAlias(thirdMappingTarget)

        val currentCandidates = mappingPort.findCurrentByNormalizedName("경계업종")
        val mappingCandidates = findAliases()

        assertThat(currentCandidates).hasSize(2)
        assertThat(mappingCandidates).hasSize(2)
        assertThat(currentCandidates.map { it.code }).containsExactly("T400", "T401")
        assertThat(mappingCandidates.map { it.target.code }).containsExactly("T410", "T411")
    }

    @Test
    fun `unknown regime successor는 semantic distinct 이후 두 의미로 제한한다`() {
        val sameTarget = insertIndustry("T420", "동일대상", active = true)
        insertSuccessor(sameTarget, "semanticfallback", "토공사", legalRegime = "CONSTRUCTION")
        insertSuccessor(sameTarget, "semanticfallback", "토공사", legalRegime = "ELECTRICAL")
        insertSuccessor(sameTarget, "semanticfallback", "포장공사", legalRegime = "INFORMATION_COMMUNICATION")

        val found =
            mappingPort.findUnknownRegimeOfficialSuccessors(
                UnknownRegimeOfficialSuccessorQuery(
                    sourceSystem = IndustryReferenceSourceSystem.G2B_REPORT,
                    normalizedSourceName = "semanticfallback",
                ),
            )

        assertThat(found).hasSize(2)
        assertThat(found.map { it.target.code to it.displaySubcategoryName })
            .containsExactly("T420" to "토공사", "T420" to "포장공사")
    }

    @Test
    fun `notice unknown regime exact source code successor는 generic과 섞지 않는다`() {
        val exactTarget = insertIndustry("T421", "공고코드대상", active = true)
        val genericTarget = insertIndustry("T422", "공고일반대상", active = true)
        insertSuccessor(
            exactTarget,
            normalizedSourceName = "공고구업종",
            displaySubcategoryName = "코드공사",
            legalRegime = "CONSTRUCTION",
            sourceSystem = "G2B_NOTICE",
            sourceCode = "OLD-77",
        )
        insertSuccessor(
            genericTarget,
            normalizedSourceName = "공고구업종",
            displaySubcategoryName = "일반공사",
            legalRegime = "CONSTRUCTION",
            sourceSystem = "G2B_NOTICE",
        )

        val exact =
            mappingPort.findUnknownRegimeOfficialSuccessorsByExactCode(
                UnknownRegimeOfficialSuccessorByCodeQuery(
                    IndustryReferenceSourceSystem.G2B_NOTICE,
                    "OLD-77",
                    "공고구업종",
                ),
            )
        val generic =
            mappingPort.findUnknownRegimeOfficialSuccessors(
                UnknownRegimeOfficialSuccessorQuery(IndustryReferenceSourceSystem.G2B_NOTICE, "공고구업종"),
            )

        assertThat(exact.map { it.target.code }).containsExactly("T421")
        assertThat(generic.map { it.target.code }).containsExactly("T422")
    }

    @Test
    fun `공고 batch reference는 active current와 notice common successor만 한 snapshot으로 반환한다`() {
        val noticeTarget = insertIndustry("T423", "공고 batch 대상", active = true)
        val reportTarget = insertIndustry("T424", "보고서 batch 제외 대상", active = true)
        insertSuccessor(
            noticeTarget,
            normalizedSourceName = "공고batch구업종",
            displaySubcategoryName = "공고공사",
            legalRegime = "CONSTRUCTION",
            sourceSystem = "G2B_NOTICE",
        )
        insertSuccessor(
            reportTarget,
            normalizedSourceName = "공고batch구업종",
            displaySubcategoryName = "보고서공사",
            legalRegime = "CONSTRUCTION",
            sourceSystem = "G2B_REPORT",
        )

        val referenceData = bidNoticeReferencePort.load()

        assertThat(referenceData.currentIndustries.map { it.target.code }).contains("T423", "T424")
        assertThat(
            referenceData.officialSuccessorMappings
                .filter { it.normalizedSourceName == "공고batch구업종" }
                .map { it.target.code },
        ).containsExactly("T423")
    }

    @Test
    fun `sparse anchor는 정상 industry master upsert가 같은 row를 보강한다`() {
        val originalId = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val savedAt = OffsetDateTime.parse("2026-08-14T00:00:00Z")

        val result =
            industryMasterPort.saveAll(
                listOf(
                    IndustryMasterSaveCommand(
                        code = "4989",
                        name = "지반조성·포장공사업",
                        classificationCode = "49",
                        classificationName = "건설업",
                        baseLawName = "건설산업기본법",
                        baseLawArticle = "제9조",
                        baseLawUrl = null,
                        relatedRegulation = null,
                        includedLicenseText = null,
                        isActive = true,
                        registeredAt = null,
                        changedAt = null,
                        categoryCodes = emptyList(),
                    ),
                ),
                savedAt,
            )

        val enhanced = jdbc.queryForMap("SELECT id, name, classification_code, base_law_name FROM industries WHERE code='4989'")
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(enhanced)
            .containsEntry("id", originalId)
            .containsEntry("name", "지반조성·포장공사업")
            .containsEntry("classification_code", "49")
            .containsEntry("base_law_name", "건설산업기본법")
        assertThat(findOfficialSuccessor("토공사업").map { it.target.code }).containsExactly("4989")
    }

    private fun findAliases(
        sourceSystem: IndustryReferenceSourceSystem = IndustryReferenceSourceSystem.G2B_REPORT,
        legalRegime: IndustryLegalRegime = IndustryLegalRegime.CONSTRUCTION,
        sourceCode: String? = null,
        sourceCodeMatchMode: IndustryReferenceSourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.GENERIC,
    ) = mappingPort.findMappings(
        IndustryReferenceMappingQuery(
            sourceSystem = sourceSystem,
            legalRegime = legalRegime,
            sourceCode = sourceCode,
            sourceCodeMatchMode = sourceCodeMatchMode,
            normalizedSourceName = "테스트별칭",
            kind = IndustryReferenceMappingKind.NAME_ALIAS,
        ),
    )

    private fun findOfficialSuccessor(sourceName: String) =
        mappingPort.findMappings(
            IndustryReferenceMappingQuery(
                sourceSystem = IndustryReferenceSourceSystem.COMMON,
                legalRegime = IndustryLegalRegime.CONSTRUCTION,
                sourceCode = null,
                sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.GENERIC,
                normalizedSourceName = IndustryNameNormalizer.normalize(sourceName),
                kind = IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
            ),
        )

    private fun insertIndustry(
        code: String,
        name: String,
        active: Boolean,
        deleted: Boolean = false,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO industries (code, name, is_active, deleted_at)
                VALUES (?, ?, ?, CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                code,
                name,
                active,
                deleted,
            ),
        )

    private fun insertAlias(
        targetId: Long,
        sourceSystem: String = "G2B_REPORT",
        legalRegime: String = "CONSTRUCTION",
        sourceCode: String? = null,
        deterministic: Boolean = true,
        active: Boolean = true,
        deleted: Boolean = false,
    ) {
        jdbc.update(
            """
            INSERT INTO industry_reference_mappings (
                legal_regime, source_system, source_code, normalized_source_name,
                mapping_kind, target_industry_id, display_subcategory_name,
                authority_name, authority_url, effective_from, mapping_version,
                is_deterministic, is_active, deleted_at, updated_at
            )
            VALUES (?, ?, ?, '테스트별칭', 'NAME_ALIAS', ?, NULL,
                    '테스트 근거', 'https://example.test/authority', DATE '2022-01-01',
                    'TEST_' || ?, ?, ?,
                    CASE WHEN ? THEN CURRENT_TIMESTAMP ELSE NULL END,
                    CURRENT_TIMESTAMP)
            """.trimIndent(),
            legalRegime,
            sourceSystem,
            sourceCode,
            targetId,
            targetId,
            deterministic,
            active,
            deleted,
        )
    }

    private fun insertSuccessor(
        targetId: Long,
        normalizedSourceName: String,
        displaySubcategoryName: String,
        legalRegime: String,
        sourceSystem: String = "G2B_REPORT",
        sourceCode: String? = null,
    ) {
        jdbc.update(
            """
            INSERT INTO industry_reference_mappings (
                legal_regime, source_system, source_code, normalized_source_name,
                mapping_kind, target_industry_id, display_subcategory_name,
                authority_name, authority_url, effective_from, mapping_version,
                is_deterministic, is_active, updated_at
            )
            VALUES (?, ?, ?, ?, 'OFFICIAL_SUCCESSOR', ?, ?,
                    '테스트 근거', 'https://example.test/authority', DATE '2022-01-01',
                    'TEST_' || nextval('industry_reference_mappings_id_seq'), TRUE, TRUE, CURRENT_TIMESTAMP)
            """.trimIndent(),
            legalRegime,
            sourceSystem,
            sourceCode,
            normalizedSourceName,
            targetId,
            displaySubcategoryName,
        )
    }
}
