package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailurePort
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID

class IndustryMasterSyncCompletionIntegrationTest : IndustryMasterSyncIntegrationFixture() {
    @Autowired private lateinit var failurePort: IndustrySourcePayloadFailurePort

    @Test fun fullDictionaryResolvesPartialPageAndEmptyItemDoesNotEraseAnotherItemsObservation() {
        val run = runs.register(registration(rows = 1)).syncRunId
        val first = process(page(run, total = 2, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":""}]"""))
        val evidence =
            process(
                page(
                    run,
                    number = 2,
                    total = 2,
                    rows = 1,
                    items = """[{"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[9^M260A^^M260B^]"}]""",
                ),
            )
        val before = query.get(evidence)
        assertThat(before.status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(before.failedItemCount).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        val applied = completeRun(run)
        assertThat(applied.runStatus).isEqualTo("APPLIED")
        assertThat(applied.relationPublicationStatus).isEqualTo("COMMITTED")
        assertThat(applied.runRevision).isEqualTo(16)
        assertThat(applied.resolvedNameCount).isEqualTo(2)
        assertThat(applied.finalUnresolvedItemCount).isZero()
        assertThat(applied.finalDeferredRelationItemCount).isZero()
        assertThat(applied.addedRelationCount).isEqualTo(1)
        assertThat(applied.partiallyProcessedPayloadCount).isEqualTo(1)
        assertThat(applied.processedPayloadCount).isEqualTo(1)
        assertThat(query.get(evidence).status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(query.get(evidence).relationPublicationStatus).isEqualTo("COMMITTED")
        assertThat(query.failures(evidence, before.processingJobId, null, 50).items).hasSize(2)
        assertThat(jdbc.queryForObject("SELECT source_payload_id FROM industry_inclusion_relations", Long::class.java)).isEqualTo(evidence)
        assertThat(
            jdbc.queryForObject("SELECT included_industry_name FROM industry_inclusion_relations", String::class.java),
        ).isEqualTo("B")
        assertThat(
            count("SELECT count(*) FROM industry_source_payloads WHERE published_processing_job_id=current_processing_job_id"),
        ).isEqualTo(2)
        assertCode(
            "I010",
        ) { reprocess.reprocess(IndustrySourcePayloadReprocessCommand(evidence, UUID.randomUUID(), before.processingJobId)) }
        assertThat(completion.complete(IndustryMasterSyncCompletionCommand(run, 0))).isEqualTo(applied)
        assertThat(query.get(first).succeededItemCount).isEqualTo(1)
    }

    @Test fun fullDiffPreservesUnchangedRowsAndReplacesMeaningWithoutRewritingOldEvidence() {
        val first = processedRun(setItems("B", "C"), 3)
        completeRun(first)
        val old = activeRows()
        val second = processedRun(setItems("B", "D"), 3)
        val applied = completeRun(second)
        assertThat(applied.addedRelationCount).isEqualTo(1)
        assertThat(applied.updatedRelationCount).isZero()
        assertThat(applied.deactivatedRelationCount).isEqualTo(1)
        val current = activeRows()
        assertThat(current["M260B"]).isEqualTo(old["M260B"])
        assertThat(current.keys).containsExactlyInAnyOrder("M260B", "M260D")
        assertThat(
            count("SELECT count(*) FROM industry_inclusion_relations WHERE id=? AND deleted_at IS NOT NULL", old.getValue("M260C")),
        ).isEqualTo(1)
        val third = processedRun(setItems("B", "D", firstName = "Explicit B"), 3)
        val changed = completeRun(third)
        assertThat(changed.updatedRelationCount).isEqualTo(1)
        assertThat(changed.deactivatedRelationCount).isZero()
        assertThat(changed.addedRelationCount).isZero()
        assertThat(activeRows()["M260B"]).isNotEqualTo(old["M260B"])
        assertThat(
            jdbc.queryForObject(
                "SELECT included_industry_name FROM industry_inclusion_relations WHERE id=?",
                String::class.java,
                old.getValue("M260B"),
            ),
        ).isEqualTo("B")
        assertThat(
            jdbc.queryForObject(
                "SELECT included_industry_name FROM industry_inclusion_relations WHERE id=?",
                String::class.java,
                activeRows().getValue("M260B"),
            ),
        ).isEqualTo("Explicit B")
        assertThat(completion.complete(IndustryMasterSyncCompletionCommand(first, 0)).runStatus).isEqualTo("APPLIED")
    }

    @Test fun provedRemovalAllowsNewRowOnReappearanceAndNeverUndeletesOldRow() {
        val first = processedRun(setItems("B", "C"), 3)
        completeRun(first)
        val old = activeRows()
        val empty = processedRun("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]""", 1)
        assertThat(completeRun(empty).deactivatedRelationCount).isEqualTo(2)
        val again = processedRun(setItems("B", "C"), 3)
        assertThat(completeRun(again).addedRelationCount).isEqualTo(2)
        assertThat(activeRows().values).doesNotContainAnyElementsOf(old.values)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations WHERE deleted_at IS NOT NULL")).isEqualTo(2)
    }

    @Test fun unknownLatestDeletionDefersOnlyThatPairAndPreservesIndependentRelation() {
        val first = processedRun(setItems("B", "C"), 3)
        completeRun(first)
        jdbc.update(
            "UPDATE industry_inclusion_relations SET deleted_at=now(),deactivated_by_sync_run_id=NULL WHERE included_industry_code='M260B'",
        )
        val next = processedRun(setItems("B", "C"), 3)
        val blocked = completeRun(next)
        assertThat(blocked.runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(blocked.finalDeferredRelationItemCount).isEqualTo(1)
        assertThat(blocked.acceptedRelationPairCount).isEqualTo(1)
        assertThat(blocked.addedRelationCount).isZero()
        assertThat(activeRows().keys).containsExactly("M260C")
        assertThat(
            count("SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=? AND published_processing_job_id IS NOT NULL", next),
        ).isEqualTo(1)
    }

    @Test fun missingAndPendingPagesStayIncompleteWithoutInventedFinalCounts() {
        val run = runs.register(registration(rows = 1)).syncRunId
        val initial = completeRun(run)
        assertThat(initial.runStatus).isEqualTo("INCOMPLETE")
        assertThat(initial.finalUnresolvedItemCount).isNull()
        val receipt = ingest.ingest(page(run, total = 2, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        assertThat(completeRun(run).pendingPayloadCount).isEqualTo(1)
        coordinator.process(receipt.processingJobId)
        assertThat(completeRun(run).missingPageCount).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }

    @Test fun zeroTotalCannotEraseExistingWholeSet() {
        completeRun(processedRun(setItems("B", "C"), 3))
        val old = activeRows()
        val run = processedRun("[]", 0)
        val result = completeRun(run)
        assertThat(result.runStatus).isEqualTo("BLOCKED")
        assertThat(result.finalUnresolvedItemCount).isZero()
        assertThat(result.deactivatedRelationCount).isNull()
        assertThat(activeRows()).isEqualTo(old)
    }

    @Test fun shortPageAndDuplicateBasicCodesCannotPublish() {
        val short = runs.register(registration(rows = 2)).syncRunId
        process(page(short, total = 3, rows = 2, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        process(page(short, number = 2, total = 3, rows = 2, items = """[{"indstrytyCd":"M260B","indstrytyNm":"B"}]"""))
        assertThat(completeRun(short).runStatus).isEqualTo("BLOCKED")
        val duplicate = runs.register(registration(rows = 1)).syncRunId
        val items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""
        process(page(duplicate, total = 2, rows = 1, items = items))
        process(page(duplicate, number = 2, total = 2, rows = 1, items = items))
        val result = completeRun(duplicate)
        assertThat(result.runStatus).isEqualTo("BLOCKED")
        assertThat(result.finalUnresolvedItemCount).isEqualTo(2)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }

    @Test fun overfullPageWithRelationErrorsKeepsHonestBlockedEvidenceWithoutPublication() {
        completeRun(processedRun(setItems("B", "C"), 3))
        val oldRelations = jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")
        val run = runs.register(registration(rows = 2)).syncRunId
        val raw =
            process(
                page(
                    run,
                    total = 1,
                    rows = 2,
                    items =
                        """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260X^]"},
                            {"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[1^M260B^B^M260Y^]"}]""",
                ),
            )
        val worker = query.get(raw)
        val workerFailures = query.failures(raw, worker.processingJobId, null, 50)

        val blocked = completeRun(run)

        assertThat(blocked.runStatus).isEqualTo("BLOCKED")
        assertThat(blocked.relationPublicationStatus).isEqualTo("BLOCKED")
        assertThat(blocked.totalCount).isEqualTo(1)
        assertThat(blocked.finalUnresolvedItemCount).isEqualTo(2)
        assertThat(blocked.finalDeferredRelationItemCount).isEqualTo(2)
        assertThat(blocked.acceptedRelationPairCount).isNull()
        assertThat(listOf(blocked.addedRelationCount, blocked.updatedRelationCount, blocked.deactivatedRelationCount)).containsOnlyNulls()
        val finalFailures = query.failures(raw, worker.processingJobId, null, 50, blocked.runRevision)
        assertThat(finalFailures.items.map { it.itemIndex }).containsExactly(0, 1)
        assertThat(query.failures(raw, worker.processingJobId, null, 50)).isEqualTo(workerFailures)
        assertThat(query.get(raw).status).isEqualTo(worker.status)
        assertThat(runs.get(run)).isEqualTo(blocked)
        assertThat(completeRun(run)).isEqualTo(blocked)
        assertThat(query.failures(raw, worker.processingJobId, null, 50, blocked.runRevision)).isEqualTo(finalFailures)
        assertThat(jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")).isEqualTo(oldRelations)
        assertThat(
            count("SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=? AND published_processing_job_id IS NOT NULL", run),
        ).isZero()
    }

    @Test fun dbOrOtherRunsNamesCannotFillCurrentRunAndReprocessInvalidatesBlockedResult() {
        process(command("""[{"indstrytyCd":"M260B","indstrytyNm":"B"}]"""))
        val run = processedRun("""[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^]"}]""", 1)
        val blocked = completeRun(run)
        assertThat(blocked.runStatus).isEqualTo("BLOCKED")
        assertThat(blocked.finalDeferredRelationItemCount).isEqualTo(1)
        val rawId = jdbc.queryForObject("SELECT id FROM industry_source_payloads WHERE sync_run_id=?", Long::class.java, run)!!
        val old = query.get(rawId)
        reprocess.reprocess(IndustrySourcePayloadReprocessCommand(rawId, UUID.randomUUID(), old.processingJobId))
        val changed = runs.get(run)
        assertThat(changed.runStatus).isEqualTo("INCOMPLETE")
        assertThat(changed.finalDeferredRelationItemCount).isNull()
        assertThat(changed.resolvedNameCount).isNull()
        assertCode("I011") { completion.complete(IndustryMasterSyncCompletionCommand(run, blocked.runRevision)) }
        assertThat(completeRun(run).runStatus).isEqualTo("INCOMPLETE")
    }

    @Test fun staleBasicEvidenceKeepsWorkerPartialAndAllowsFinalNameResolution() {
        process(
            command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]""", fetchedAt = java.time.OffsetDateTime.parse("2040-01-01T00:00:00Z")),
        )
        val run = runs.register(registration(rows = 1)).syncRunId
        val id =
            process(
                page(run, total = 2, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^]"}]"""),
            )
        process(page(run, number = 2, total = 2, rows = 1, items = """[{"indstrytyCd":"M260B","indstrytyNm":"B"}]"""))
        assertThat(query.get(id).status).isEqualTo("PARTIALLY_PROCESSED")
        val result = completeRun(run)
        assertThat(result.runStatus).isEqualTo("APPLIED")
        assertThat(result.failedPayloadCount).isZero()
        assertThat(result.finalUnresolvedItemCount).isZero()
        assertThat(result.finalDeferredRelationItemCount).isZero()
        assertThat(result.resolvedNameCount).isEqualTo(1)
    }

    @Test fun sourceDeletionBlocksPublication() {
        val run = processedRun(setItems("B", "C"), 3)
        jdbc.update("UPDATE industries SET deleted_at=now() WHERE code='M260A'")
        assertThat(completeRun(run).runStatus).isEqualTo("BLOCKED")
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }

    @Test fun inactiveSourceAndMissingIncludedMasterKeepExplicitRelationEvidence() {
        val run =
            processedRun(
                """[{"indstrytyCd":"M260A","indstrytyNm":"A","indstrytyUseYn":"N",
            "inclsnLcns":"[1^M260A^A^OUTSIDE^원문 이름]"}]""",
                1,
            )
        jdbc.update("UPDATE industries SET is_active=false WHERE code='M260A'")
        assertThat(completeRun(run).runStatus).isEqualTo("APPLIED")
        assertThat(count("SELECT count(*) FROM industries WHERE code='OUTSIDE'")).isZero()
        assertThat(
            jdbc.queryForObject("SELECT included_industry_name FROM industry_inclusion_relations", String::class.java),
        ).isEqualTo("원문 이름")
    }

    @Test fun batchHeaderFailureKeepsSafeBlockedStateAndDoesNotInventSuccess() {
        val run = runs.register(registration(rows = 1)).syncRunId
        val request = page(run, total = 1, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]""")
        val id = process(request.copy(payloadJson = mapper.readTree(request.payloadJson.toString().replace("\"00\"", "\"99\""))))
        assertThat(query.get(id).status).isEqualTo("FAILED")
        val blocked = completeRun(run)
        assertThat(blocked.runStatus).isEqualTo("BLOCKED")
        assertThat(blocked.finalUnresolvedItemCount).isEqualTo(1)
        assertThat(query.failures(id, query.get(id).processingJobId, null, 50).items).isEmpty()
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }

    @Test fun concurrentBaselineAndStaleRevisionFailWithoutChangingLiveRelations() {
        val first = processedRun(setItems("B", "C"), 3)
        val stale = processedRun(setItems("B", "D"), 3)
        assertCode("I011") { completion.complete(IndustryMasterSyncCompletionCommand(first, 0)) }
        completeRun(first)
        val old = activeRows()
        assertCode("I012") { completeRun(stale) }
        assertThat(activeRows()).isEqualTo(old)
        assertThat(runs.get(stale).runStatus).isEqualTo("INCOMPLETE")
    }

    @Test fun relationWriteFailureRollsBackClosuresRunAndEveryPublishedPointer() {
        completeRun(processedRun(setItems("B", "C"), 3))
        val old = activeRows()
        val next = processedRun(setItems("B", "D"), 3)
        jdbc.execute(
            """CREATE FUNCTION reject_sync_relation_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN RAISE EXCEPTION 'SYNTHETIC_PUBLICATION_FAILURE'; END $$""",
        )
        jdbc.execute(
            """CREATE TRIGGER reject_sync_relation_fixture BEFORE INSERT ON industry_inclusion_relations
            FOR EACH ROW EXECUTE FUNCTION reject_sync_relation_fixture()""",
        )
        try {
            assertThatThrownBy { completeRun(next) }.isInstanceOf(org.springframework.dao.TransientDataAccessResourceException::class.java)
            assertThat(activeRows()).isEqualTo(old)
            assertThat(runs.get(next).runStatus).isEqualTo("INCOMPLETE")
            assertThat(runs.get(next).addedRelationCount).isNull()
            assertThat(
                count(
                    "SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=? AND published_processing_job_id IS NOT NULL",
                    next,
                ),
            ).isZero()
        } finally {
            jdbc.execute("DROP TRIGGER reject_sync_relation_fixture ON industry_inclusion_relations")
            jdbc.execute("DROP FUNCTION reject_sync_relation_fixture()")
        }
        assertThat(completeRun(next).runStatus).isEqualTo("APPLIED")
    }

    @Test fun duplicatePairAcrossPagesKeepsEarliestActualPageAsEvidence() {
        val run = runs.register(registration(rows = 1)).syncRunId
        val first =
            process(
                page(
                    run,
                    total = 2,
                    rows = 1,
                    items = """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[3^M260A^A^M260B^B]"}]""",
                ),
            )
        process(
            page(
                run,
                number = 2,
                total = 2,
                rows = 1,
                items = """[{"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[1^M260A^A^M260B^B]"}]""",
            ),
        )
        assertThat(completeRun(run).addedRelationCount).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT source_payload_id FROM industry_inclusion_relations", Long::class.java)).isEqualTo(first)
        assertThat(jdbc.queryForObject("SELECT sequence_no FROM industry_inclusion_relations", Int::class.java)).isEqualTo(3)
    }

    @Test fun crossItemConflictingNamesDeferBothPositionsWithoutPublishingPartialSet() {
        val run =
            processedRun(
                """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B]"},
            {"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[2^M260A^다른 이름^M260B^B]"}]""",
                2,
            )
        val blocked = completeRun(run)
        assertThat(blocked.runStatus).isEqualTo("BLOCKED")
        assertThat(blocked.finalDeferredRelationItemCount).isEqualTo(2)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }

    @Test fun partialPreservesAbsentAndDeferredPairsReplacesNamesAndNextFullCleansUp() {
        completeRun(processedRun(setItems("B", "C"), 3))
        val old = activeRows()
        val run = runs.register(registration(rows = 1)).syncRunId
        val request =
            page(
                run,
                total = 1,
                rows = 1,
                items =
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[7^M260A^A^M260B^Changed],[8^M260A^A^M260X^]"}]""",
            )
        val raw = process(request)
        val worker = query.get(raw)
        val workerFailures = query.failures(raw, worker.processingJobId, null, 50)
        val workerRow = jdbc.queryForMap("SELECT * FROM nara_source_payload_processing_jobs WHERE id=?", worker.processingJobId)
        val workerLink =
            jdbc.queryForMap("SELECT * FROM industry_source_payload_job_links WHERE processing_job_id=?", worker.processingJobId)
        val workerFailureRows =
            jdbc.queryForList(
                "SELECT * FROM industry_source_payload_item_failures WHERE processing_job_id=? ORDER BY id",
                worker.processingJobId,
            )
        val partial = completeRun(run)
        assertThat(partial.runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(partial.relationPublicationStatus).isEqualTo("PARTIALLY_COMMITTED")
        assertThat(partial.acceptedRelationPairCount).isEqualTo(1)
        assertThat(partial.finalDeferredRelationItemCount).isEqualTo(1)
        assertThat(partial.finalUnresolvedItemCount).isZero()
        assertThat(partial.updatedRelationCount).isEqualTo(1)
        assertThat(partial.addedRelationCount).isZero()
        assertThat(partial.deactivatedRelationCount).isZero()
        assertThat(activeRows()["M260C"]).isEqualTo(old["M260C"])
        assertThat(activeRows()["M260B"]).isNotEqualTo(old["M260B"])
        assertThat(query.get(raw).status).isEqualTo(worker.status)
        assertThat(query.failures(raw, worker.processingJobId, null, 50)).isEqualTo(workerFailures)
        assertThat(jdbc.queryForMap("SELECT * FROM nara_source_payload_processing_jobs WHERE id=?", worker.processingJobId))
            .isEqualTo(workerRow)
        assertThat(jdbc.queryForMap("SELECT * FROM industry_source_payload_job_links WHERE processing_job_id=?", worker.processingJobId))
            .isEqualTo(workerLink)
        assertThat(
            jdbc.queryForList(
                "SELECT * FROM industry_source_payload_item_failures WHERE processing_job_id=? AND validation_revision IS NULL ORDER BY id",
                worker.processingJobId,
            ),
        ).isEqualTo(workerFailureRows)
        val final = query.failures(raw, worker.processingJobId, null, 50, partial.runRevision)
        assertThat(final.items).hasSize(1)
        assertThat(final.items.single().errorCode).isEqualTo("MISSING_RELATION_NAME")
        assertThat(final.items.single().groupIndex).isEqualTo(2)
        assertThat(workerFailures.items).hasSize(1)
        val defaultWorkerFailures = failurePort.find(raw, worker.processingJobId, null, 50)
        assertThat(defaultWorkerFailures.map { it.failureId })
            .containsExactly(workerFailures.items.single().failureId)
            .doesNotContain(final.items.single().failureId)
        assertThat(runs.get(run)).isEqualTo(partial)
        assertThat(completion.complete(IndustryMasterSyncCompletionCommand(run, 0))).isEqualTo(partial)
        assertThat(ingest.ingest(request).relationPublicationStatus).isEqualTo("PARTIALLY_COMMITTED")
        assertCode("I010") { reprocess.reprocess(IndustrySourcePayloadReprocessCommand(raw, UUID.randomUUID(), worker.processingJobId)) }
        val next = runs.register(registration(rows = 1))
        assertThat(next.previousAppliedRunId).isEqualTo(run)
        process(page(next.syncRunId, total = 1, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        val full = completeRun(next.syncRunId)
        assertThat(full.runStatus).isEqualTo("APPLIED")
        assertThat(full.acceptedRelationPairCount).isZero()
        assertThat(full.deactivatedRelationCount).isEqualTo(2)
        assertThat(activeRows()).isEmpty()
        val finalRelationRows = jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")
        assertThat(completion.complete(IndustryMasterSyncCompletionCommand(run, 0))).isEqualTo(partial)
        assertThat(jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")).isEqualTo(finalRelationRows)
        assertThat(activeRows()).isEmpty()
    }

    @Test fun complete_damagedBoundaryOnOnePage_publishesOtherPageAndKeepsUnlocatedFailure() {
        val run = runs.register(registration(rows = 1)).syncRunId
        val broken =
            process(
                page(
                    run,
                    total = 2,
                    rows = 1,
                    items =
                        """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260X^X],broken"}]""",
                ),
            )
        val healthy =
            process(
                page(
                    run,
                    number = 2,
                    total = 2,
                    rows = 1,
                    items = """[{"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[9^M260B^B^M260C^C]"}]""",
                ),
            )
        val worker = query.get(broken)
        val workerFailures = query.failures(broken, worker.processingJobId, null, 50)
        val result = completeRun(run)

        assertThat(result.runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(result.acceptedRelationPairCount).isEqualTo(1)
        assertThat(result.finalDeferredRelationItemCount).isEqualTo(1)
        assertThat(result.finalUnresolvedItemCount).isZero()
        assertThat(result.processedPayloadCount).isEqualTo(1)
        assertThat(result.partiallyProcessedPayloadCount).isEqualTo(1)
        assertThat(result.addedRelationCount).isEqualTo(1)
        assertThat(result.deactivatedRelationCount).isZero()
        assertThat(activeRows().keys).containsExactly("M260C")
        assertThat(jdbc.queryForObject("SELECT source_payload_id FROM industry_inclusion_relations", Long::class.java)).isEqualTo(healthy)
        val failure = query.failures(broken, worker.processingJobId, null, 50, result.runRevision).items.single()
        assertThat(failure.itemIndex).isZero()
        assertThat(failure.groupIndex).isNull()
        assertThat(failure.scope).isEqualTo("RELATION")
        assertThat(failure.errorCode).isEqualTo("INVALID_INCLUDED_LICENSE_RELATION")
        assertThat(failure.errorField).isEqualTo("inclsnLcns")
        assertThat(failure.failureId).isNotEqualTo(workerFailures.items.single().failureId)
        assertThat(query.failures(broken, worker.processingJobId, null, 50)).isEqualTo(workerFailures)
    }

    @Test fun unchangedAcceptedPairCanPublishPartialWithoutChangingAnyLiveRow() {
        completeRun(processedRun(setItems("B", "C"), 3))
        val old = activeRows()
        val run =
            processedRun(
                """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B],[2^M260A^A^M260X^]"}]""",
                1,
            )
        val result = completeRun(run)
        assertThat(result.runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(result.acceptedRelationPairCount).isEqualTo(1)
        assertThat(listOf(result.addedRelationCount, result.updatedRelationCount, result.deactivatedRelationCount)).containsOnly(0)
        assertThat(activeRows()).isEqualTo(old)
    }

    @Test fun allProcessedCrossPageConflictRecordsEveryActualPositionAndPublishesIndependentPair() {
        val run = runs.register(registration(rows = 1)).syncRunId
        val first =
            process(
                page(
                    run,
                    total = 2,
                    rows = 1,
                    items =
                        """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[9^M260A^A^M260B^B],[8^M260A^A^M260B^B],[7^M260A^A^M260C^C]"}]""",
                ),
            )
        val second =
            process(
                page(
                    run,
                    number = 2,
                    total = 2,
                    rows = 1,
                    items =
                        """[{"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[1^M260A^Changed^M260B^B]"}]""",
                ),
            )
        val result = completeRun(run)
        assertThat(result.runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(result.processedPayloadCount).isEqualTo(2)
        assertThat(result.partiallyProcessedPayloadCount).isZero()
        assertThat(result.acceptedRelationPairCount).isEqualTo(1)
        assertThat(result.finalDeferredRelationItemCount).isEqualTo(2)
        assertThat(activeRows().keys).containsExactly("M260C")
        val firstJob = query.get(first).processingJobId
        assertThat(query.failures(first, firstJob, null, 50).items).isEmpty()
        val page1 = query.failures(first, firstJob, null, 1, result.runRevision)
        assertThat(page1.items.single().groupIndex).isEqualTo(1)
        assertThat(page1.nextCursor).isEqualTo(page1.items.single().failureId)
        val page2 = query.failures(first, firstJob, page1.nextCursor, 1, result.runRevision)
        assertThat(page2.items.single().groupIndex).isEqualTo(2)
        assertThat(page2.nextCursor).isNull()
        assertThat(page2.items.single().failureId).isGreaterThan(page1.items.single().failureId)
        assertThat(query.failures(second, query.get(second).processingJobId, null, 50, result.runRevision).items.map { it.errorCode })
            .containsExactly("RELATION_PAIR_NAME_CONFLICT")
    }

    @Test fun failedPairCannotBeRecoveredByHealthyDuplicateOnAnotherPage() {
        val run = runs.register(registration(rows = 1)).syncRunId
        process(
            page(
                run,
                total = 2,
                rows = 1,
                items =
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[0^M260A^A^M260B^B],[3^M260A^A^M260C^C]"}]""",
            ),
        )
        val second =
            process(
                page(
                    run,
                    number = 2,
                    total = 2,
                    rows = 1,
                    items =
                        """[{"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[1^M260A^A^M260B^B]"}]""",
                ),
            )
        val result = completeRun(run)
        assertThat(result.runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(result.acceptedRelationPairCount).isEqualTo(1)
        assertThat(result.finalDeferredRelationItemCount).isEqualTo(2)
        assertThat(activeRows().keys).containsExactly("M260C")
        assertThat(query.failures(second, query.get(second).processingJobId, null, 50, result.runRevision).items.map { it.errorCode })
            .containsExactly("RELATION_PAIR_DEFERRED")
    }

    @Test fun blockedRevisionReplayAndNewAttemptKeepSeparateImmutableValidationEvidence() {
        val run =
            processedRun(
                """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260X^]"}]""",
                1,
            )
        val raw = jdbc.queryForObject("SELECT id FROM industry_source_payloads WHERE sync_run_id=?", Long::class.java, run)!!
        val oldJob = query.get(raw).processingJobId
        val blocked = completeRun(run)
        assertThat(blocked.acceptedRelationPairCount).isZero()
        val previous = query.failures(raw, oldJob, null, 50, blocked.runRevision)
        val history = count("SELECT count(*) FROM industry_source_payload_item_failures")
        assertThat(completeRun(run)).isEqualTo(blocked)
        assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures")).isEqualTo(history)
        assertCode("I011") { query.failures(raw, oldJob, null, 50, blocked.runRevision + 1) }
        assertCode("I008") { query.failures(raw, Long.MAX_VALUE, null, 50, blocked.runRevision) }
        assertCode("I007") { query.failures(Long.MAX_VALUE, oldJob, null, 50, blocked.runRevision) }
        assertCode("I004") { query.failures(raw, oldJob, null, 50, -1) }
        val retry = reprocess.reprocess(IndustrySourcePayloadReprocessCommand(raw, UUID.randomUUID(), oldJob))
        assertThat(runs.get(run).acceptedRelationPairCount).isNull()
        assertCode("I011") { query.failures(raw, oldJob, null, 50, blocked.runRevision) }
        coordinator.process(retry.processingJobId)
        val refreshed = completeRun(run)
        assertThat(refreshed.runRevision).isGreaterThan(blocked.runRevision)
        assertThat(refreshed.acceptedRelationPairCount).isZero()
        val current = query.failures(raw, retry.processingJobId, null, 50, refreshed.runRevision)
        assertThat(current.items.single().failureId).isNotEqualTo(previous.items.single().failureId)
        assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures WHERE validation_revision IS NOT NULL")).isEqualTo(2)
        assertCode("I011") { query.failures(raw, oldJob, null, 50, refreshed.runRevision) }
    }

    @Test fun successfulReprocessKeyStillReplaysAfterPartialPublication() {
        val run =
            processedRun(
                """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B],[2^M260A^A^M260X^]"}]""",
                1,
            )
        val raw = jdbc.queryForObject("SELECT id FROM industry_source_payloads WHERE sync_run_id=?", Long::class.java, run)!!
        val command = IndustrySourcePayloadReprocessCommand(raw, UUID.randomUUID(), query.get(raw).processingJobId)
        val retry = reprocess.reprocess(command)
        coordinator.process(retry.processingJobId)
        assertThat(query.get(raw).status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(completeRun(run).runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(reprocess.reprocess(command)).isEqualTo(retry.copy(duplicate = true, status = "PARTIALLY_PROCESSED"))
    }

    @Test fun failuresRunAndPublishedPointerErrorsRollbackEveryPublicationEffect() {
        completeRun(processedRun(setItems("B", "C"), 3))
        val old = activeRows()
        val oldRelationRows = jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")
        listOf(
            "industry_source_payload_item_failures" to "INSERT",
            "industry_master_sync_runs" to "UPDATE",
            "industry_source_payloads" to "UPDATE",
        ).forEach { (table, event) ->
            val run =
                processedRun(
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^Changed],[2^M260A^A^M260X^]"}]""",
                    1,
                )
            val before = count("SELECT count(*) FROM industry_source_payload_item_failures")
            val predicate =
                when (table) {
                    "industry_source_payload_item_failures" -> "NEW.validation_revision IS NOT NULL"
                    "industry_master_sync_runs" -> "NEW.status='PARTIALLY_APPLIED'"
                    else -> "NEW.published_processing_job_id IS NOT NULL"
                }
            jdbc.execute(
                """CREATE FUNCTION reject_partial_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'SYNTHETIC_PARTIAL_FAILURE'; END $$""",
            )
            jdbc.execute(
                """CREATE TRIGGER reject_partial_fixture BEFORE $event ON $table
                FOR EACH ROW WHEN ($predicate) EXECUTE FUNCTION reject_partial_fixture()""",
            )
            try {
                assertThatThrownBy { completeRun(run) }.isInstanceOf(org.springframework.dao.DataAccessException::class.java)
                assertThat(activeRows()).isEqualTo(old)
                assertThat(jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")).isEqualTo(oldRelationRows)
                assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures")).isEqualTo(before)
                assertThat(runs.get(run).runStatus).isEqualTo("INCOMPLETE")
                assertThat(runs.get(run).acceptedRelationPairCount).isNull()
                assertThat(
                    count(
                        "SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=? AND published_processing_job_id IS NOT NULL",
                        run,
                    ),
                ).isZero()
            } finally {
                jdbc.execute("DROP TRIGGER reject_partial_fixture ON $table")
                jdbc.execute("DROP FUNCTION reject_partial_fixture()")
            }
        }
    }

    private fun activeRows(): Map<String, Long> =
        jdbc
            .queryForList(
                "SELECT id,included_industry_code FROM industry_inclusion_relations " +
                    "WHERE deleted_at IS NULL ORDER BY included_industry_code",
            ).associate { it["included_industry_code"] as String to (it["id"] as Number).toLong() }

    private fun setItems(
        first: String,
        second: String,
        firstName: String = first,
    ) = """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[7^M260A^A^M260$first^$firstName],[9^M260A^A^M260$second^$second]"},
            {"indstrytyCd":"M260$first","indstrytyNm":"$first"},{"indstrytyCd":"M260$second","indstrytyNm":"$second"}]"""
}
