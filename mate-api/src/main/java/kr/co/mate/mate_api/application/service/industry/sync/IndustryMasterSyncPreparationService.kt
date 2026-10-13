package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailureItem
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPageRecord
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationState
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunSnapshot
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseErrorCode
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationSetPolicy
import kr.co.mate.mate_api.domain.industry.IndustryMasterSyncCompletenessPolicy
import kr.co.mate.mate_api.domain.industry.IndustryRelationDeferralReason
import kr.co.mate.mate_api.domain.industry.IndustryRelationItemPosition
import kr.co.mate.mate_api.domain.industry.IndustryRelationObservation
import kr.co.mate.mate_api.domain.industry.IndustryRelationSetChange
import kr.co.mate.mate_api.domain.industry.IndustrySyncPageEvidence
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.util.HexFormat

/** 원문 해석·이름 보완·pair 격리를 쓰기 TX 밖에서 준비하며 최종 잠금 뒤 동일 선택과 live 상태인지 대조한다. */
@Service
class IndustryMasterSyncPreparationService(
    private val runs: IndustryMasterSyncRunPort,
    private val publication: IndustryMasterSyncPublicationPort,
    private val parser: NaraIndustryMasterPayloadParser,
    private val pageContract: IndustryMasterSyncPageContract,
) {
    /**
     * 현재 회차의 기본/페이지 완결성을 먼저 검산한 뒤 정상 관계와 최종 오류를 함께 만든다.
     * @param snapshot 요청한 변경 번호에서 읽은 회차와 현재 집계
     * @return 고정 manifest·관측·최종 오류·관계 차이. 미완결은 INCOMPLETE이며 최종 집계는 null이다.
     * @throws MateException 조회 사이 선택/지원 버전/hash 변경은 I011이다.
     * 고정 페이지 형식은 I004, 귀속·총수 불일치는 I006으로 거절한다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun prepare(snapshot: IndustryMasterSyncRunSnapshot): IndustryMasterSyncPrepared {
        val run = snapshot.run
        val pages = runs.pages(run.id)
        if (pages.size != snapshot.sourcePayloadCount || pages.any { it.parserContractVersion !in SUPPORTED_WORKER_VERSIONS }) conflict()
        val digest = pages.industryManifestDigest()
        if (run.totalCount == null || pages.size != run.expectedPageCount || pages.any { it.status in PENDING }) {
            return IndustryMasterSyncPrepared(snapshot, pages, digest, "INCOMPLETE")
        }
        // 귀속·원문 hash를 먼저 확인한다. 표시 날짜는 회차 identity나 관계 이름의 근거가 아니다.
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
        val completeness =
            IndustryMasterSyncCompletenessPolicy.evaluate(
                run.totalCount,
                run.numOfRows,
                pages.map { page ->
                    val result = initial.getValue(page.id)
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
        // 전체 기본 정보가 검산된 경우에만 같은 회차 이름을 보완 근거로 사용한다.
        val parsed =
            if (completeness.status == "READY") {
                val names = initial.values.flatMap { it.parsedItems }.associate { it.code to it.name }
                pages.associate { it.id to parser.parse(it.payloadJson, names) }
            } else {
                initial
            }
        val failures =
            pages.associate { page ->
                page.id to
                    parsed
                        .getValue(page.id)
                        .itemFailures
                        .filter { it.scope == "RELATION" }
                        .map {
                            IndustrySourcePayloadFailureItem(it.itemIndex, it.groupIndex, it.scope, it.errorCode.name, it.errorField)
                        }.toMutableList()
            }
        val deferredItems = failures.flatMap { (raw, items) -> items.map { IndustryRelationItemPosition(raw, it.itemIndex) } }.toSet()
        val deferredPairs =
            parsed.values
                .flatMap { it.itemFailures }
                .mapNotNull { it.relationPair }
                .toSet()
        val resolved = parsed.values.flatMap { it.parsedItems }.fold(0) { sum, item -> Math.addExact(sum, item.resolvedNameCount) }
        val observations =
            pages.flatMap { page ->
                parsed.getValue(page.id).parsedItems.flatMap { item ->
                    item.relationObservations.map { observation ->
                        val relation = observation.relation
                        IndustryRelationObservation(
                            relation.sourceIndustryCode,
                            relation.sourceIndustryName,
                            relation.includedIndustryCode,
                            relation.includedIndustryName,
                            page.id,
                            page.pageNo,
                            item.itemIndex,
                            observation.groupIndex,
                            relation.sequenceNo,
                        )
                    }
                }
            }
        if (completeness.status != "READY") {
            return IndustryMasterSyncPrepared(
                snapshot,
                pages,
                digest,
                "BLOCKED",
                completeness.unresolvedItemCount ?: 0,
                deferredItems.size,
                resolved,
                observations,
                failures = failures,
            )
        }
        // 완결된 회차에 한해 live와 비교한다. 정상 pair만 채택하고 부분 게시에서는 부재 삭제를 만들지 않는다.
        val state = publication.inspect(observations, run.previousAppliedRunId, false)
        val change =
            IndustryInclusionRelationSetPolicy.compare(
                observations,
                state.active,
                state.unavailableSources,
                state.unverifiedDeletedPairs,
                deferredPairs,
                deferredItems,
            )
        change.deferrals.forEach { deferral ->
            val observation = deferral.observation
            val code =
                when (deferral.reason) {
                    IndustryRelationDeferralReason.RELATION_PAIR_NAME_CONFLICT ->
                        NaraIndustryMasterParseErrorCode.RELATION_PAIR_NAME_CONFLICT
                    IndustryRelationDeferralReason.RELATION_PAIR_DEFERRED -> NaraIndustryMasterParseErrorCode.RELATION_PAIR_DEFERRED
                    IndustryRelationDeferralReason.SOURCE_INDUSTRY_UNAVAILABLE ->
                        NaraIndustryMasterParseErrorCode.SOURCE_INDUSTRY_UNAVAILABLE
                    IndustryRelationDeferralReason.UNVERIFIED_RELATION_DELETION ->
                        NaraIndustryMasterParseErrorCode.UNVERIFIED_RELATION_DELETION
                }
            failures.getValue(observation.sourcePayloadId) +=
                IndustrySourcePayloadFailureItem(
                    observation.itemIndex,
                    observation.groupIndex,
                    "RELATION",
                    code.name,
                    "inclsnLcns",
                )
        }
        val uniqueFailures = failures.mapValues { it.value.distinct() }
        val deferred = uniqueFailures.flatMap { (raw, items) -> items.map { IndustryRelationItemPosition(raw, it.itemIndex) } }.toSet().size
        return IndustryMasterSyncPrepared(
            snapshot,
            pages,
            digest,
            if (change.blocked) "BLOCKED" else "READY",
            completeness.unresolvedItemCount ?: 0,
            deferred,
            resolved,
            observations,
            state,
            uniqueFailures,
            change,
        )
    }

    private fun conflict(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_SYNC_REVISION_CONFLICT)

    private companion object {
        val SUPPORTED_WORKER_VERSIONS = setOf("industry-master-v2", "industry-master-v3")
        val PENDING = setOf("RECEIVED", "PROCESSING", "RETRY_WAIT")
    }
}

/** 최종 검산 실패는 worker 이력과 분리해 현재 revision에 추가한다. 미검산/기본 차단은 acceptedPairCount가 null이다. */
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
    val failures: Map<Long, List<IndustrySourcePayloadFailureItem>> = emptyMap(),
    val change: IndustryRelationSetChange? = null,
)

/** v3 검산 버전과 각 page의 worker 버전을 함께 hash한다. 원문이나 이름은 manifest에 복제하지 않는다. */
internal fun List<IndustryMasterSyncPageRecord>.industryManifestDigest(): String {
    val manifest =
        sortedBy { it.pageNo }.joinToString("\n", prefix = "industry-master-v3\n") {
            "${it.pageNo}:${it.id}:${it.contentHash}:${it.processingJobId}:${it.parserContractVersion}"
        }
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(manifest.toByteArray(Charsets.UTF_8)))
}
