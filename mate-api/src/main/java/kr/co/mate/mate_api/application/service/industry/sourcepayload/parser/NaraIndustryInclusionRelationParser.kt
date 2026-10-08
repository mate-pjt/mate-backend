package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import org.springframework.stereotype.Component

/** 관계 문자열의 문법·방향을 확인하며 원문이나 외부 이름을 오류에 노출하지 않는다. */
@Component
class NaraIndustryInclusionRelationParser {
    /**
     * 공식 제한→허용 방향과 양끝 소속을 검증하고 같은 의미의 쌍을 합친다.
     * @param includedLicenseText null/blank는 정상 빈 관측이다.
     * @param currentIndustryCode 바깥 항목 코드. 관계 양끝 중 하나여야 한다.
     * @param sameRunNames 완결성을 검산한 같은 회차의 기본 코드별 이름. 페이지 처리에서는 빈 사전이다.
     * @return 오류가 있으면 관계 전체를 보류하고 위치를 반환한다. 보완 수는 중복 합치기 전 이름 토큰 수다.
     */
    fun parse(
        includedLicenseText: String?,
        currentIndustryCode: String,
        sameRunNames: Map<String, String> = emptyMap(),
    ): NaraIndustryInclusionRelationParseResult {
        if (includedLicenseText.isNullOrBlank()) return NaraIndustryInclusionRelationParseResult.success(emptyList())
        val groups =
            groups(includedLicenseText)
                ?: return failure("inclsnLcns 대괄호와 구분자 구조가 올바르지 않습니다.", null)
        val bySequence = mutableSetOf<Int>()
        val byPair = linkedMapOf<Pair<String, String>, NaraIndustryInclusionRelation>()
        val positions = linkedMapOf<Pair<String, String>, Int>()
        val failures = mutableListOf<NaraIndustryRelationFailure>()
        var resolved = 0
        for ((index, group) in groups.withIndex()) {
            val position = index + 1
            val tokens = group.split('^').map(String::trim)
            if (tokens.size != 5) return failure("inclsnLcns token 수가 올바르지 않습니다.", position, resolved)
            val sequence =
                tokens[0].toIntOrNull()?.takeIf { it > 0 }
                    ?: return failure("inclsnLcns 순번이 양의 정수가 아닙니다.", position, resolved)
            if (!bySequence.add(sequence)) return failure("inclsnLcns 순번이 중복됩니다.", position, resolved)
            val source = tokens[1]
            val included = tokens[3]
            if (source.isBlank() || included.isBlank() || source.length > 20 || included.length > 20) {
                return failure("inclsnLcns 코드가 유효하지 않습니다.", position, resolved)
            }
            if (source == included) return failure("inclsnLcns 자기 관계는 허용하지 않습니다.", position, resolved)
            if (currentIndustryCode != source && currentIndustryCode != included) {
                return failure("inclsnLcns 양끝 코드가 현재 item과 다릅니다.", position, resolved)
            }

            // 빈 이름만 같은 회차의 기본 항목으로 보완한다. 명시된 이름을 임의로 덮어쓰지 않는다.
            fun name(
                token: String,
                code: String,
                field: String,
            ): String {
                if (token.isNotBlank()) return token
                val replacement = sameRunNames[code]?.takeIf { it.isNotBlank() }
                if (replacement != null) {
                    resolved++
                    return replacement
                }
                failures += NaraIndustryRelationFailure(position, NaraIndustryMasterParseErrorCode.MISSING_RELATION_NAME, field)
                return ""
            }
            val sourceName = name(tokens[2], source, "sourceIndustryName")
            val includedName = name(tokens[4], included, "includedIndustryName")
            if (sourceName.length > 200 || includedName.length > 200) {
                return failure("inclsnLcns 이름 길이가 허용 범위를 넘습니다.", position, resolved)
            }
            val relation = NaraIndustryInclusionRelation(sequence, source, sourceName, included, includedName)
            val pair = source to included
            val previous = byPair[pair]
            if (previous != null &&
                (previous.sourceIndustryName != sourceName || previous.includedIndustryName != includedName)
            ) {
                return failure("inclsnLcns 같은 제한·허용 쌍의 이름이 충돌합니다.", position, resolved)
            }
            if (previous == null || sequence < previous.sequenceNo) byPair[pair] = relation
            positions.putIfAbsent(pair, position)
        }
        if (failures.isNotEmpty()) {
            return NaraIndustryInclusionRelationParseResult(emptyList(), "inclsnLcns 관계 이름이 없습니다.", failures, resolvedNameCount = resolved)
        }
        return NaraIndustryInclusionRelationParseResult(
            byPair.values.toList(),
            null,
            resolvedNameCount = resolved,
            groupIndexes = positions,
        )
    }

    /** 대괄호와 쉼표를 끝까지 검증한다. null은 전체 문자열의 문법 오류이며 빈 관계와 다르다. */
    private fun groups(value: String): List<String>? {
        val result = mutableListOf<String>()
        var cursor = 0
        while (cursor < value.length) {
            while (cursor < value.length && value[cursor].isWhitespace()) cursor++
            if (cursor >= value.length || value[cursor] != '[') return null
            val end = value.indexOf(']', cursor + 1)
            if (end < 0 || value.substring(cursor + 1, end).contains('[')) return null
            result += value.substring(cursor + 1, end)
            cursor = end + 1
            while (cursor < value.length && value[cursor].isWhitespace()) cursor++
            if (cursor == value.length) break
            if (value[cursor++] != ',') return null
            while (cursor < value.length && value[cursor].isWhitespace()) cursor++
            if (cursor == value.length) return null
        }
        return result
    }

    /** 분류 가능한 그룹 위치와 이미 보완한 이름 수를 보존한다. 원문은 복제하지 않는다. */
    private fun failure(
        message: String,
        group: Int?,
        resolved: Int = 0,
    ): NaraIndustryInclusionRelationParseResult =
        NaraIndustryInclusionRelationParseResult(
            emptyList(),
            message,
            listOf(NaraIndustryRelationFailure(group, NaraIndustryMasterParseErrorCode.INVALID_INCLUDED_LICENSE_RELATION, "inclsnLcns")),
            resolvedNameCount = resolved,
        )
}
