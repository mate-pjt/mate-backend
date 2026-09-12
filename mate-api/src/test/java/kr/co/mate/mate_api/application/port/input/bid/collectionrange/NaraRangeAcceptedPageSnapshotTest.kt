package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.JsonTest
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@JsonTest
class NaraRangeAcceptedPageSnapshotTest {
    @Autowired private lateinit var json: JsonMapper

    private val groups =
        NaraSourceOperation.entries.sortedBy { it.name }.flatMap { source ->
            listOf(NaraBidNoticeQueryType.CHANGED_AT, NaraBidNoticeQueryType.REGISTERED_AT).map { NaraCollectionCoverageGroup(source, it) }
        }
    private val start = Instant.parse("2026-09-08T15:00:00Z")
    private val plan = NaraCollectionCoveragePlan(1, start, start.plusSeconds(1800), 1000, groups.toSet())

    @Test fun `maximum six groups and sixty thousand fixed pages serialize below eight MiB`() {
        val snapshot =
            NaraRangeAcceptedPageSnapshot(
                Long.MAX_VALUE,
                plan,
                NaraCollectionRunOperationStatus.PARTIALLY_FAILED,
                groups.map { group ->
                    NaraRangeAcceptedPageGroupSnapshot(
                        group,
                        (1..10_000).map { page ->
                            NaraRangeAcceptedPage(page, Long.MAX_VALUE, 1000, NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED)
                        },
                    )
                },
            )
        val bytes = json.writeValueAsBytes(snapshot)
        assertThat(bytes.size).isLessThanOrEqualTo(8 * 1024 * 1024)
        val tree = json.readTree(bytes)
        assertThat(tree["runId"].asLong()).isEqualTo(Long.MAX_VALUE)
        assertThat(tree["groups"].sumOf { it["pages"].size() }).isEqualTo(60_000)
        assertThat(tree["groups"][5]["pages"][9999]["totalCount"].asLong()).isEqualTo(Long.MAX_VALUE)
        assertThat(String(bytes)).doesNotContain("requestKey", "payloadJson", "rowIdentities", "attemptId")
        println("accepted-page foundation max fixture bytes=${bytes.size}, pages=60000")
    }

    @Test fun `empty groups and all existing normalization states remain explicit without fake claim fields`() {
        val snapshot =
            NaraRangeAcceptedPageSnapshot(
                1,
                plan,
                NaraCollectionRunOperationStatus.RUNNING,
                listOf(
                    NaraRangeAcceptedPageGroupSnapshot(groups[0], emptyList()),
                    NaraRangeAcceptedPageGroupSnapshot(
                        groups[1],
                        NaraSourcePayloadJobStatus.entries.mapIndexed {
                            index,
                            status,
                            ->
                            NaraRangeAcceptedPage(index + 1, 12, 2, status)
                        },
                    ),
                ),
            )
        val tree = json.readTree(json.writeValueAsBytes(snapshot))
        assertThat(tree["groups"][0]["pages"].isArray).isTrue()
        assertThat(tree["groups"][0]["pages"].size()).isZero()
        val pages = tree["groups"][1]["pages"]
        assertThat((0 until pages.size()).map { pages[it]["normalizationStatus"].asText() })
            .containsExactlyElementsOf(NaraSourcePayloadJobStatus.entries.map { it.name })
        assertThat(tree.has("claim")).isFalse()
        assertThat(tree.has("generation")).isFalse()
        assertThat(tree.has("queryProof")).isFalse()
    }
}
