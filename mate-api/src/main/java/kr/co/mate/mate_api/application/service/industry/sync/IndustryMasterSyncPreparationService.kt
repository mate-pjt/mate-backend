package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPageRecord
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationState
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunSnapshot
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationSetPolicy
import kr.co.mate.mate_api.domain.industry.IndustryMasterSyncCompletenessPolicy
import kr.co.mate.mate_api.domain.industry.IndustryRelationItemPosition
import kr.co.mate.mate_api.domain.industry.IndustryRelationObservation
import kr.co.mate.mate_api.domain.industry.IndustrySyncPageEvidence
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.util.HexFormat

/** 긴 원문 해석과 이름 보완을 쓰기 TX 밖에서 수행한다. 준비 결과는 최종 잠금 뒤 같은 선택인지 다시 확인한다. */
@Service
class IndustryMasterSyncPreparationService(
    private val runs: IndustryMasterSyncRunPort,
    private val publication: IndustryMasterSyncPublicationPort,
    private val parser: NaraIndustryMasterPayloadParser,
    private val pageContract: IndustryMasterSyncPageContract,
) {
    /**
     * 정확히 한 회차의 현재 원문을 두 번 해석해 기본 이름 사전과 최종 관측을 만든다.
     * @param snapshot 요청한 변경 번호에서 읽은 회차와 현재 집계
     * @return 원문 manifest·기본/관계 위치 집계·현재 관계 대조. 미완결은 해석하지 않고 INCOMPLETE다.
     * @throws MateException 조회 사이 페이지 선택·파서 버전·원문 hash가 달라지면 I011, 저장 계약 모순은 I014
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun prepare(snapshot: IndustryMasterSyncRunSnapshot): IndustryMasterSyncPrepared {
        val run = snapshot.run
        val pages = runs.pages(run.id)
        if (pages.size != snapshot.sourcePayloadCount || pages.any { it.parserContractVersion != PARSER_VERSION }) conflict()
        val digest = pages.industryManifestDigest()
        if (run.totalCount == null || pages.size != run.expectedPageCount || pages.any { it.status in PENDING }) {
            return IndustryMasterSyncPrepared(snapshot, pages, digest, "INCOMPLETE")
        }
        // 최초 귀속의 고정 조건과 저장된 본문 hash를 직접 검산한다. 날짜는 표시 정보로만 검사한다.
        val metadata =
            pages.associate { page ->
                if (page.source != "NARA" ||
                    page.operation != "getIndstrytyBaseLawrgltInfoList" ||
                    page.contentHash != pageContract.contentHash(page.payloadJson)
                ) {
                    conflict()
                }
                val command =
                    IndustrySourcePayloadIngestCommand(
                        page.source,
                        page.operation,
                        page.requestKey,
                        page.requestParams,
                        page.payloadJson,
                        page.fetchedAt,
                        run.id,
                        page.pageNo,
                    )
                pageContract.validateIdentity(command, run)
                page.id to pageContract.metadata(command, run)
            }
        val initial = pages.associate { it.id to parser.parse(it.payloadJson) }
        val uniqueBasics =
            initial.values
                .flatMap { it.parsedItems }
                .groupBy { it.code }
                .filterValues { it.size == 1 }
        val names = uniqueBasics.mapValues { it.value.single().name }
        val parsed = pages.associate { it.id to parser.parse(it.payloadJson, names) }
        val completeness =
            IndustryMasterSyncCompletenessPolicy.evaluate(
                run.totalCount,
                run.numOfRows,
                pages.map { page ->
                    val result = parsed.getValue(page.id)
                    IndustrySyncPageEvidence(
                        page.pageNo,
                        run.numOfRows,
                        metadata.getValue(page.id).totalCount,
                        page.itemCount,
                        result.parsedItems.map { it.code },
                        failed = page.status == "FAILED",
                        batchFailed = result.batchFailure != null || result.itemCount != page.itemCount,
                        basicFailureIndexes =
                            result.itemFailures
                                .filter { it.scope == "ITEM" }
                                .map { it.itemIndex }
                                .toSet(),
                        codeItemIndexes = result.parsedItems.map { it.itemIndex },
                    )
                },
            )
        val deferred =
            pages
                .flatMap { page ->
                    parsed
                        .getValue(page.id)
                        .itemFailures
                        .filter { it.scope == "RELATION" }
                        .map { IndustryRelationItemPosition(page.id, it.itemIndex) }
                }.toMutableSet()
        val resolved = parsed.values.flatMap { it.parsedItems }.fold(0) { sum, item -> Math.addExact(sum, item.resolvedNameCount) }
        val observations =
            pages.flatMap { page ->
                parsed.getValue(page.id).parsedItems.flatMap { item ->
                    item.inclusionRelations.map { relation ->
                        IndustryRelationObservation(
                            relation.sourceIndustryCode,
                            relation.sourceIndustryName,
                            relation.includedIndustryCode,
                            relation.includedIndustryName,
                            page.id,
                            page.pageNo,
                            item.itemIndex,
                            item.relationGroupIndexes[relation.sourceIndustryCode to relation.includedIndustryCode]
                                ?: throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID),
                            relation.sequenceNo,
                        )
                    }
                }
            }
        if (completeness.status != "READY" || deferred.isNotEmpty()) {
            return IndustryMasterSyncPrepared(
                snapshot,
                pages,
                digest,
                "BLOCKED",
                completeness.unresolvedItemCount ?: 0,
                deferred.size,
                resolved,
                observations,
            )
        }
        // 원문 전체가 완결된 뒤에만 live history를 대조한다. 이 조회는 최종 잠금 검사를 대신하지 않는다.
        val state = publication.inspect(observations, run.previousAppliedRunId, false)
        val change =
            IndustryInclusionRelationSetPolicy.compare(
                observations,
                state.active,
                state.unavailableSources,
                state.unverifiedDeletedPairs,
            )
        deferred += change.deferredItems
        return IndustryMasterSyncPrepared(
            snapshot,
            pages,
            digest,
            if (change.blocked) "BLOCKED" else "READY",
            completeness.unresolvedItemCount ?: 0,
            deferred.size,
            resolved,
            observations,
            state,
        )
    }

    private fun conflict(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_SYNC_REVISION_CONFLICT)

    private companion object {
        const val PARSER_VERSION = "industry-master-v2"
        private val PENDING = setOf("RECEIVED", "PROCESSING", "RETRY_WAIT")
    }
}

/** 미검산이면 최종 수는 null이다. raw body를 manifest 문자열로 복제하지 않고 선택 목록만 hash한다. */
data class IndustryMasterSyncPrepared(
    val snapshot: IndustryMasterSyncRunSnapshot,
    val pages: List<IndustryMasterSyncPageRecord>,
    val manifestDigest: String,
    val status: String,
    val unresolved: Int? = null,
    val deferred: Int? = null,
    val resolvedNames: Int? = null,
    val observations: List<IndustryRelationObservation> = emptyList(),
    val publicationState: IndustryMasterSyncPublicationState? = null,
)

/** 숫자/hex/고정 파서 버전의 구분자 목록으로 같은 원문·시도 선택을 재현하며 배열은 page 순서를 고정한다. */
internal fun List<IndustryMasterSyncPageRecord>.industryManifestDigest(): String {
    val manifest =
        sortedBy { it.pageNo }.joinToString("\n", prefix = "industry-master-v2\n") {
            "${it.pageNo}:${it.id}:${it.contentHash}:${it.processingJobId}:${it.parserContractVersion}"
        }
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(manifest.toByteArray(Charsets.UTF_8)))
}
