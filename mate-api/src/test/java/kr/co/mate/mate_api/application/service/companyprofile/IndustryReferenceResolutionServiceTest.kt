package kr.co.mate.mate_api.application.service.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingPort
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceSourceCodeMatchMode
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorByCodeQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.UnknownRegimeOfficialSuccessorQuery
import kr.co.mate.mate_api.domain.companyprofile.IndustryLegalRegime
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMapping
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMappingKind
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolutionRequest
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate

class IndustryReferenceResolutionServiceTest {
    @Test
    fun `current exact code가 이름과 모든 mapping보다 우선한다`() {
        val codeTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val nameTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port =
            FakeIndustryReferenceMappingPort(
                exactCodeTarget = codeTarget,
                normalizedNameTargets = listOf(nameTarget),
            )

        val result = service(port).resolve(request(rawCode = "4989", rawName = "도장공사업"))

        assertThat(result).isEqualTo(
            IndustryReferenceResolution.Resolved(
                target = codeTarget,
                matchMethod = IndustryReferenceMatchMethod.CURRENT_CODE,
                mappingId = null,
                displaySubcategoryName = null,
                normalizedSourceName = null,
            ),
        )
        assertThat(port.normalizedNameQueries).isEmpty()
        assertThat(port.mappingQueries).isEmpty()
    }

    @Test
    fun `current normalized name이 alias보다 우선한다`() {
        val currentTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val port = FakeIndustryReferenceMappingPort(normalizedNameTargets = listOf(currentTarget))
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(10, target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업"), IndustryReferenceMappingKind.NAME_ALIAS)),
        )

        val result = service(port).resolve(request(rawName = "지반조성·포장공사업"))

        assertThat(result).isEqualTo(
            IndustryReferenceResolution.Resolved(
                target = currentTarget,
                matchMethod = IndustryReferenceMatchMethod.CURRENT_NAME,
                mappingId = null,
                displaySubcategoryName = null,
                normalizedSourceName = "지반조성포장공사업",
            ),
        )
        assertThat(port.mappingQueries).isEmpty()
    }

    @Test
    fun `legal regime이 없으면 G2B report successor 외 mapping은 적용하지 않는다`() {
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(9, target(1, "4989", "지반조성ㆍ포장공사업"), IndustryReferenceMappingKind.NAME_ALIAS)),
        )

        val result = service(port).resolve(request(rawName = "제도미확정업종", legalRegime = null))

        assertThat(result).isEqualTo(IndustryReferenceResolution.Unmapped("제도미확정업종"))
        assertThat(port.normalizedNameQueries).containsExactly("제도미확정업종")
        assertThat(port.mappingQueries).isEmpty()
        assertThat(port.unknownRegimeQueries.map { it.sourceSystem })
            .containsExactly(IndustryReferenceSourceSystem.G2B_REPORT, IndustryReferenceSourceSystem.COMMON)
    }

    @Test
    fun `G2B report unknown regime은 current name 실패 후 COMMON official successor를 적용한다`() {
        val currentTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putUnknownRegimeMappings(
            IndustryReferenceSourceSystem.COMMON,
            listOf(
                mapping(
                    id = 101,
                    target = currentTarget,
                    kind = IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
                    displaySubcategoryName = "토공사",
                    sourceSystem = IndustryReferenceSourceSystem.COMMON,
                ),
            ),
        )

        val result = service(port).resolve(request(rawName = "토공사업", legalRegime = null))

        assertThat(result).isEqualTo(
            IndustryReferenceResolution.Resolved(
                target = currentTarget,
                matchMethod = IndustryReferenceMatchMethod.OFFICIAL_SUCCESSOR,
                mappingId = 101,
                displaySubcategoryName = "토공사",
                normalizedSourceName = "토공사업",
            ),
        )
        assertThat(port.unknownRegimeQueries.map { it.sourceSystem })
            .containsExactly(IndustryReferenceSourceSystem.G2B_REPORT, IndustryReferenceSourceSystem.COMMON)
        assertThat(port.mappingQueries).isEmpty()
    }

    @Test
    fun `unknown regime은 G2B report successor 의미가 있으면 COMMON을 조회하지 않는다`() {
        val reportTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val commonTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putUnknownRegimeMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            listOf(
                mapping(
                    102,
                    reportTarget,
                    IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
                    displaySubcategoryName = "토공사",
                ),
            ),
        )
        port.putUnknownRegimeMappings(
            IndustryReferenceSourceSystem.COMMON,
            listOf(
                mapping(
                    103,
                    commonTarget,
                    IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
                    displaySubcategoryName = "도장공사",
                    sourceSystem = IndustryReferenceSourceSystem.COMMON,
                ),
            ),
        )

        val result = service(port).resolve(request(rawName = "토공사업", legalRegime = null))

        assertThat((result as IndustryReferenceResolution.Resolved).target).isEqualTo(reportTarget)
        assertThat(port.unknownRegimeQueries.map { it.sourceSystem })
            .containsExactly(IndustryReferenceSourceSystem.G2B_REPORT)
    }

    @Test
    fun `unknown regime의 같은 target 다른 subcategory는 AmbiguousMeaning으로 자동 확정하지 않는다`() {
        val sameTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putUnknownRegimeMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            listOf(
                mapping(
                    104,
                    sameTarget,
                    IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
                    displaySubcategoryName = "토공사",
                ),
                mapping(
                    105,
                    sameTarget,
                    IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
                    displaySubcategoryName = "포장공사",
                ),
            ),
        )

        val result = service(port).resolve(request(rawName = "의미충돌업종", legalRegime = null))

        assertThat(result).isInstanceOf(IndustryReferenceResolution.AmbiguousMeaning::class.java)
        assertThat((result as IndustryReferenceResolution.AmbiguousMeaning).candidates.map { it.displaySubcategoryName })
            .containsExactly("토공사", "포장공사")
    }

    @Test
    fun `unknown regime raw code 입력과 G2B report 외 source에는 successor fallback을 적용하지 않는다`() {
        val target = target(1, "4989", "지반조성ㆍ포장공사업")
        val rawCodePort = FakeIndustryReferenceMappingPort()
        rawCodePort.putUnknownRegimeMappings(
            IndustryReferenceSourceSystem.COMMON,
            listOf(mapping(106, target, IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR)),
        )
        val noticePort = FakeIndustryReferenceMappingPort()

        val rawCodeResult = service(rawCodePort).resolve(request(rawCode = "OLD", rawName = "토공사업", legalRegime = null))
        val noticeResult =
            service(noticePort).resolve(
                IndustryReferenceResolutionRequest(
                    sourceSystem = IndustryReferenceSourceSystem.G2B_NOTICE,
                    legalRegime = null,
                    rawCode = null,
                    rawName = "토공사업",
                ),
            )

        assertThat(rawCodeResult).isInstanceOf(IndustryReferenceResolution.Unmapped::class.java)
        assertThat(noticeResult).isInstanceOf(IndustryReferenceResolution.Unmapped::class.java)
        assertThat(rawCodePort.unknownRegimeQueries).isEmpty()
        assertThat(noticePort.unknownRegimeQueries).isEmpty()
    }

    @Test
    fun `legal regime이 없어도 current exact code와 current normalized name은 허용한다`() {
        val codeTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val nameTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val codeResult =
            service(FakeIndustryReferenceMappingPort(exactCodeTarget = codeTarget))
                .resolve(request(rawCode = "4989", rawName = "무시할이름", legalRegime = null))
        val nameResult =
            service(FakeIndustryReferenceMappingPort(normalizedNameTargets = listOf(nameTarget)))
                .resolve(request(rawName = "도장ㆍ습식ㆍ방수ㆍ석공사업", legalRegime = null))

        assertThat((codeResult as IndustryReferenceResolution.Resolved).matchMethod)
            .isEqualTo(IndustryReferenceMatchMethod.CURRENT_CODE)
        assertThat((nameResult as IndustryReferenceResolution.Resolved).matchMethod)
            .isEqualTo(IndustryReferenceMatchMethod.CURRENT_NAME)
    }

    @Test
    fun `같은 source scope에서는 source code exact mapping이 generic보다 우선한다`() {
        val exactTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val genericTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(10, exactTarget, IndustryReferenceMappingKind.NAME_ALIAS, sourceCode = "OLD-01")),
            sourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.EXACT,
        )
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(11, genericTarget, IndustryReferenceMappingKind.NAME_ALIAS)),
        )

        val result = service(port).resolve(request(rawCode = "OLD-01", rawName = "코드별칭"))

        assertThat(result).isInstanceOf(IndustryReferenceResolution.Resolved::class.java)
        assertThat((result as IndustryReferenceResolution.Resolved).target).isEqualTo(exactTarget)
        assertThat(port.mappingQueries.map { it.sourceCodeMatchMode })
            .containsExactly(IndustryReferenceSourceCodeMatchMode.EXACT)
    }

    @Test
    fun `source code exact mapping이 없으면 같은 source scope의 generic으로 fallback한다`() {
        val genericTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(12, genericTarget, IndustryReferenceMappingKind.NAME_ALIAS)),
        )

        val result = service(port).resolve(request(rawCode = "UNKNOWN", rawName = "일반별칭"))

        assertThat(result).isInstanceOf(IndustryReferenceResolution.Resolved::class.java)
        assertThat((result as IndustryReferenceResolution.Resolved).target).isEqualTo(genericTarget)
        assertThat(port.mappingQueries.map { it.sourceCodeMatchMode })
            .containsExactly(
                IndustryReferenceSourceCodeMatchMode.EXACT,
                IndustryReferenceSourceCodeMatchMode.GENERIC,
            )
    }

    @Test
    fun `source specific alias가 COMMON alias보다 우선한다`() {
        val sourceTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val commonTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(11, sourceTarget, IndustryReferenceMappingKind.NAME_ALIAS)),
        )
        port.putMappings(
            IndustryReferenceSourceSystem.COMMON,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(12, commonTarget, IndustryReferenceMappingKind.NAME_ALIAS)),
        )

        val result = service(port).resolve(request(rawName = "보고서별칭")) as IndustryReferenceResolution.Resolved

        assertThat(result.target).isEqualTo(sourceTarget)
        assertThat(result.matchMethod).isEqualTo(IndustryReferenceMatchMethod.OFFICIAL_ALIAS)
        assertThat(port.mappingQueries.map { it.sourceSystem }).containsExactly(IndustryReferenceSourceSystem.G2B_REPORT)
    }

    @Test
    fun `source alias가 없으면 COMMON alias를 successor보다 먼저 사용한다`() {
        val aliasTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val successorTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.COMMON,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(mapping(21, aliasTarget, IndustryReferenceMappingKind.NAME_ALIAS)),
        )
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
            listOf(mapping(22, successorTarget, IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR)),
        )

        val result = service(port).resolve(request(rawName = "공통별칭")) as IndustryReferenceResolution.Resolved

        assertThat(result.target).isEqualTo(aliasTarget)
        assertThat(result.matchMethod).isEqualTo(IndustryReferenceMatchMethod.OFFICIAL_ALIAS)
        assertThat(port.mappingQueries.map { it.kind }).containsOnly(IndustryReferenceMappingKind.NAME_ALIAS)
    }

    @Test
    fun `source specific successor가 COMMON successor보다 우선한다`() {
        val sourceTarget = target(1, "4989", "지반조성ㆍ포장공사업")
        val commonTarget = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
            listOf(mapping(31, sourceTarget, IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR)),
        )
        port.putMappings(
            IndustryReferenceSourceSystem.COMMON,
            IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR,
            listOf(mapping(32, commonTarget, IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR)),
        )

        val result = service(port).resolve(request(rawName = "토공사업")) as IndustryReferenceResolution.Resolved

        assertThat(result.target).isEqualTo(sourceTarget)
        assertThat(result.matchMethod).isEqualTo(IndustryReferenceMatchMethod.OFFICIAL_SUCCESSOR)
        val lastQuery = port.mappingQueries.takeLast(1).single()
        assertThat(lastQuery.sourceSystem).isEqualTo(IndustryReferenceSourceSystem.G2B_REPORT)
    }

    @Test
    fun `같은 단계의 같은 target은 dedupe하고 가장 작은 mapping ID를 사용한다`() {
        val target = target(1, "4989", "지반조성ㆍ포장공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(
                mapping(42, target, IndustryReferenceMappingKind.NAME_ALIAS),
                mapping(41, target, IndustryReferenceMappingKind.NAME_ALIAS),
            ),
        )

        val result = service(port).resolve(request(rawName = "동일대상")) as IndustryReferenceResolution.Resolved

        assertThat(result.target).isEqualTo(target)
        assertThat(result.mappingId).isEqualTo(41)
    }

    @Test
    fun `같은 단계의 다른 target은 code 순서의 AMBIGUOUS로 남긴다`() {
        val first = target(1, "4989", "지반조성ㆍ포장공사업")
        val second = target(2, "4992", "도장ㆍ습식ㆍ방수ㆍ석공사업")
        val port = FakeIndustryReferenceMappingPort()
        port.putMappings(
            IndustryReferenceSourceSystem.G2B_REPORT,
            IndustryReferenceMappingKind.NAME_ALIAS,
            listOf(
                mapping(51, second, IndustryReferenceMappingKind.NAME_ALIAS),
                mapping(52, first, IndustryReferenceMappingKind.NAME_ALIAS),
            ),
        )

        val result = service(port).resolve(request(rawName = "모호업종")) as IndustryReferenceResolution.Ambiguous

        assertThat(result.candidates).containsExactly(first, second)
    }

    @Test
    fun `시설물유지관리와 근거 없는 전기 정보통신 소방 전환은 UNMAPPED다`() {
        val port = FakeIndustryReferenceMappingPort()

        val facilities =
            service(port).resolve(
                request(rawName = "시설물유지관리업", legalRegime = IndustryLegalRegime.CONSTRUCTION),
            )
        val electrical =
            service(port).resolve(
                request(rawName = "구전기업종", legalRegime = IndustryLegalRegime.ELECTRICAL),
            )
        val communication =
            service(port).resolve(
                request(rawName = "구정보통신업종", legalRegime = IndustryLegalRegime.INFORMATION_COMMUNICATION),
            )
        val fire =
            service(port).resolve(
                request(rawName = "구소방업종", legalRegime = IndustryLegalRegime.FIRE_FACILITY),
            )

        assertThat(listOf(facilities, electrical, communication, fire))
            .allMatch { it is IndustryReferenceResolution.Unmapped }
    }

    private fun service(port: IndustryReferenceMappingPort) = IndustryReferenceResolutionService(port)

    private fun request(
        rawCode: String? = null,
        rawName: String? = null,
        legalRegime: IndustryLegalRegime? = IndustryLegalRegime.CONSTRUCTION,
    ) = IndustryReferenceResolutionRequest(
        sourceSystem = IndustryReferenceSourceSystem.G2B_REPORT,
        legalRegime = legalRegime,
        rawCode = rawCode,
        rawName = rawName,
    )

    private fun target(
        id: Long,
        code: String,
        name: String,
    ) = IndustryReferenceTarget(id, code, name)

    private fun mapping(
        id: Long,
        target: IndustryReferenceTarget,
        kind: IndustryReferenceMappingKind,
        sourceCode: String? = null,
        displaySubcategoryName: String? = if (kind == IndustryReferenceMappingKind.OFFICIAL_SUCCESSOR) "테스트공사" else null,
        sourceSystem: IndustryReferenceSourceSystem = IndustryReferenceSourceSystem.G2B_REPORT,
    ) = IndustryReferenceMapping(
        id = id,
        legalRegime = IndustryLegalRegime.CONSTRUCTION,
        sourceSystem = sourceSystem,
        sourceCode = sourceCode,
        normalizedSourceName = "테스트업종",
        kind = kind,
        target = target,
        displaySubcategoryName = displaySubcategoryName,
        authorityName = "테스트 근거",
        authorityUrl = "https://example.test/authority",
        effectiveFrom = LocalDate.of(2022, 1, 1),
        mappingVersion = "TEST_V1",
    )

    private class FakeIndustryReferenceMappingPort(
        exactCodeTarget: IndustryReferenceTarget? = null,
        normalizedNameTargets: List<IndustryReferenceTarget> = emptyList(),
    ) : IndustryReferenceMappingPort {
        private val exactCodeTarget = exactCodeTarget?.toReadModel()
        private val normalizedNameTargets = normalizedNameTargets.map { it.toReadModel() }
        private val mappings = mutableMapOf<MappingKey, List<IndustryReferenceMappingReadModel>>()
        private val unknownRegimeMappings = mutableMapOf<IndustryReferenceSourceSystem, List<IndustryReferenceMappingReadModel>>()
        val normalizedNameQueries = mutableListOf<String>()
        val mappingQueries = mutableListOf<IndustryReferenceMappingQuery>()
        val unknownRegimeQueries = mutableListOf<UnknownRegimeOfficialSuccessorQuery>()

        override fun findCurrentByExactCode(code: String): IndustryReferenceTargetReadModel? = exactCodeTarget

        override fun findCurrentByNormalizedName(normalizedName: String): List<IndustryReferenceTargetReadModel> {
            normalizedNameQueries += normalizedName
            return normalizedNameTargets
        }

        override fun findMappings(query: IndustryReferenceMappingQuery): List<IndustryReferenceMappingReadModel> {
            mappingQueries += query
            return mappings[MappingKey(query.sourceSystem, query.kind, query.sourceCodeMatchMode)].orEmpty()
        }

        override fun findUnknownRegimeOfficialSuccessors(
            query: UnknownRegimeOfficialSuccessorQuery,
        ): List<IndustryReferenceMappingReadModel> {
            unknownRegimeQueries += query
            return unknownRegimeMappings[query.sourceSystem].orEmpty()
        }

        override fun findUnknownRegimeOfficialSuccessorsByExactCode(
            query: UnknownRegimeOfficialSuccessorByCodeQuery,
        ): List<IndustryReferenceMappingReadModel> = emptyList()

        fun putMappings(
            sourceSystem: IndustryReferenceSourceSystem,
            kind: IndustryReferenceMappingKind,
            values: List<IndustryReferenceMapping>,
            sourceCodeMatchMode: IndustryReferenceSourceCodeMatchMode = IndustryReferenceSourceCodeMatchMode.GENERIC,
        ) {
            mappings[MappingKey(sourceSystem, kind, sourceCodeMatchMode)] = values.map { it.toReadModel() }
        }

        fun putUnknownRegimeMappings(
            sourceSystem: IndustryReferenceSourceSystem,
            values: List<IndustryReferenceMapping>,
        ) {
            unknownRegimeMappings[sourceSystem] = values.map { it.toReadModel() }
        }

        private fun IndustryReferenceTarget.toReadModel() = IndustryReferenceTargetReadModel(id, code, name)

        private fun IndustryReferenceMapping.toReadModel() =
            IndustryReferenceMappingReadModel(
                id = id,
                legalRegime = legalRegime,
                sourceSystem = sourceSystem,
                sourceCode = sourceCode,
                normalizedSourceName = normalizedSourceName,
                kind = kind,
                target = target.toReadModel(),
                displaySubcategoryName = displaySubcategoryName,
                authorityName = authorityName,
                authorityUrl = authorityUrl,
                effectiveFrom = effectiveFrom,
                mappingVersion = mappingVersion,
            )
    }

    private data class MappingKey(
        val sourceSystem: IndustryReferenceSourceSystem,
        val kind: IndustryReferenceMappingKind,
        val sourceCodeMatchMode: IndustryReferenceSourceCodeMatchMode,
    )
}
