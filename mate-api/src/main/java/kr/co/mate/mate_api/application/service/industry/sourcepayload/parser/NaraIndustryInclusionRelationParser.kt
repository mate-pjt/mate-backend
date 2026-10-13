package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import org.springframework.stereotype.Component

/** 그룹 경계를 먼저 확정하고 정상 관측과 위치별 오류를 함께 보존한다. DB나 다른 회차의 이름은 참조하지 않는다. */
@Component
class NaraIndustryInclusionRelationParser {
    /**
     * 제한→허용 방향을 검증하고 오류가 난 그룹 또는 pair만 격리한다.
     * @param includedLicenseText null/blank는 정상 빈 관측이다.
     * @param currentIndustryCode 바깥 항목 코드. 각 관계의 양끝 중 하나여야 한다.
     * @param sameRunNames 완결성을 검산한 같은 회차의 유일 기본 코드별 이름. worker에서는 빈 사전이다.
     * @return 정상 pair와 모든 실제 관측 위치, 실패 위치. 구조 경계를 해석할 수 없으면 해당 item 전체를 보류한다.
     * 보완 수는 중복 제거 전 실제로 채운 이름 토큰 수이며 다른 오류로 보류된 그룹도 포함한다.
     */
    fun parse(
        includedLicenseText: String?,
        currentIndustryCode: String,
        sameRunNames: Map<String, String> = emptyMap(),
    ): NaraIndustryInclusionRelationParseResult {
        if (includedLicenseText.isNullOrBlank()) return NaraIndustryInclusionRelationParseResult.success(emptyList())
        // 경계가 손상되면 일부 문자열을 추측해서 정상 그룹으로 복구하지 않는다.
        val groups =
            groups(includedLicenseText) ?: return NaraIndustryInclusionRelationParseResult(
                emptyList(),
                "inclsnLcns 대괄호와 구분자 구조가 올바르지 않습니다.",
                listOf(NaraIndustryRelationFailure(null, NaraIndustryMasterParseErrorCode.INVALID_INCLUDED_LICENSE_RELATION, "inclsnLcns")),
            )
        val tokens = groups.map { it.split('^').map(String::trim) }
        val duplicateSequences =
            tokens
                .mapNotNull { it.firstOrNull()?.toIntOrNull()?.takeIf { n -> n > 0 } }
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        val observations = mutableListOf<NaraIndustryRelationObservation>()
        val failures = mutableListOf<NaraIndustryRelationFailure>()
        var resolved = 0
        var message: String? = null
        tokens.forEachIndexed { index, fields ->
            val group = index + 1
            // 정확히 5개 토큰일 때만 양끝 코드 위치를 신뢰한다.
            val pair =
                fields.takeIf { it.size == 5 }?.let {
                    (it[1] to it[3]).takeIf { (source, included) ->
                        source.isNotBlank() && included.isNotBlank() && source.length <= 20 && included.length <= 20
                    }
                }

            // 위치별 고정 분류를 남긴다. pair가 식별되면 다른 위치의 정상 중복도 우회 게시하지 못한다.
            fun fail(
                reason: String,
                code: NaraIndustryMasterParseErrorCode = NaraIndustryMasterParseErrorCode.INVALID_INCLUDED_LICENSE_RELATION,
                field: String = "inclsnLcns",
            ) {
                failures += NaraIndustryRelationFailure(group, code, field, pair)
                if (message == null) message = reason
            }
            val sequence = fields.firstOrNull()?.toIntOrNull()?.takeIf { it > 0 }
            if (sequence in duplicateSequences) fail("inclsnLcns 순번이 중복됩니다.", NaraIndustryMasterParseErrorCode.DUPLICATE_RELATION_SEQUENCE)
            if (fields.size != 5) {
                fail("inclsnLcns token 수가 올바르지 않습니다.")
                return@forEachIndexed
            }

            // 다른 문법 오류가 있어도 보완한 실제 토큰 수는 잃지 않는다.
            fun name(
                token: String,
                code: String,
                field: String,
            ): String {
                if (token.isNotBlank()) return token
                val replacement = sameRunNames[code]?.takeIf { it.isNotBlank() }
                if (replacement != null) {
                    resolved = Math.addExact(resolved, 1)
                    return replacement
                }
                fail("inclsnLcns 관계 이름이 없습니다.", NaraIndustryMasterParseErrorCode.MISSING_RELATION_NAME, field)
                return ""
            }
            val sourceName = name(fields[2], fields[1], "sourceIndustryName")
            val includedName = name(fields[4], fields[3], "includedIndustryName")
            if (sequence == null) fail("inclsnLcns 순번이 양의 정수가 아닙니다.")
            if (pair == null) fail("inclsnLcns 코드가 유효하지 않습니다.")
            if (fields[1] == fields[3]) fail("inclsnLcns 자기 관계는 허용하지 않습니다.")
            if (currentIndustryCode != fields[1] && currentIndustryCode != fields[3]) fail("inclsnLcns 양끝 코드가 현재 item과 다릅니다.")
            if (sourceName.length > 200 || includedName.length > 200) fail("inclsnLcns 이름 길이가 허용 범위를 넘습니다.")
            if (sequence != null && pair != null) {
                observations +=
                    NaraIndustryRelationObservation(
                        group,
                        NaraIndustryInclusionRelation(sequence, pair.first, sourceName, pair.second, includedName),
                    )
            }
        }
        // 같은 pair의 충돌은 모든 실제 위치에 기록한다. 정상 중복 한 곳이 실패를 우회하지 못한다.
        observations.groupBy { it.pair }.values.forEach { positions ->
            val sourceNames = positions.map { it.relation.sourceIndustryName }.filter { it.isNotBlank() }.distinct()
            val includedNames = positions.map { it.relation.includedIndustryName }.filter { it.isNotBlank() }.distinct()
            if (sourceNames.size > 1 || includedNames.size > 1) {
                positions.forEach {
                    failures +=
                        NaraIndustryRelationFailure(
                            it.groupIndex,
                            NaraIndustryMasterParseErrorCode.RELATION_PAIR_NAME_CONFLICT,
                            "inclsnLcns",
                            it.pair,
                        )
                }
                message = "inclsnLcns 같은 제한·허용 쌍의 이름이 충돌합니다."
            }
        }
        val deferredPairs = failures.mapNotNull { it.pair }.toSet()
        val failedGroups = failures.map { it.groupIndex }.toSet()
        observations.filter { it.pair in deferredPairs && it.groupIndex !in failedGroups }.forEach {
            failures +=
                NaraIndustryRelationFailure(it.groupIndex, NaraIndustryMasterParseErrorCode.RELATION_PAIR_DEFERRED, "inclsnLcns", it.pair)
        }
        val accepted = observations.filter { it.pair !in deferredPairs && it.groupIndex !in failedGroups }
        return NaraIndustryInclusionRelationParseResult(
            accepted.distinctBy { it.pair }.map { it.relation },
            message,
            failures.distinct(),
            resolved,
            accepted,
        )
    }

    /** 대괄호와 쉼표를 끝까지 검증한다. null은 item 전체의 경계 손상이며 정상 빈 관계와 다르다. */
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
}
