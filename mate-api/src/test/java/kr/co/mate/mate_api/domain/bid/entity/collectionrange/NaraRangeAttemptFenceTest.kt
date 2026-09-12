package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAcceptedTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptFence
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptFenceFacts
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureCause
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyRejection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSubmissionFenceFacts
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalReport
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class NaraRangeAttemptFenceTest {
    private val now = Instant.parse("2026-09-09T01:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val window = NaraCoverageInterval(now.minusSeconds(3600), now.minusSeconds(1800))
    private val report =
        NaraRangeTerminalReport(
            1,
            group,
            window,
            2,
            "terminal-1",
            NaraRangeTerminalType.FAILED,
            NaraRangeFailureCause.SOURCE_FINAL_FAILURE,
            "SOURCE_FAILED",
        )
    private val facts =
        NaraRangeAttemptFenceFacts(
            1,
            group,
            window,
            2,
            10,
            8,
            true,
            now.plusSeconds(60),
            now.plusSeconds(600),
            finalFailureCause = NaraRangeFailureCause.SOURCE_FINAL_FAILURE,
        )

    private fun decision(
        selected: NaraRangeAttemptFenceFacts = facts,
        at: Instant = now,
        proposed: NaraRangeTerminalReport = report,
    ) = NaraRangeAttemptFence.evaluateTerminal(proposed, null, selected, at)

    @Test fun `valid first final failure receives backend confirmation timestamp`() {
        assertThat(decision()).isEqualTo(NaraRangeTerminalDecision.AcceptNew(NaraRangeAcceptedTerminal(report, now)))
    }

    @Test fun `exact accepted report remains duplicate after lease deadline generation and reset changes`() {
        val existing = NaraRangeAcceptedTerminal(report, now)
        val later = facts.copy(currentAttemptGeneration = 9, currentOverlappingResetSequence = 50, acceptingResults = false)
        assertThat(NaraRangeAttemptFence.evaluateTerminal(report, existing, later, now.plusSeconds(86400)))
            .isEqualTo(NaraRangeTerminalDecision.Duplicate(existing))
    }

    @Test fun `changed or opposite terminal cannot overwrite first accepted report even after expiration`() {
        val existing = NaraRangeAcceptedTerminal(report, now)
        val conflicting =
            listOf(
                report.copy(errorCode = "DIFFERENT_FAILURE"),
                report.copy(reportKey = "different"),
                report.copy(type = NaraRangeTerminalType.VERIFIED_SUCCESS, failureCause = null, errorCode = null),
            )
        conflicting.forEach {
            assertThat(NaraRangeAttemptFence.evaluateTerminal(it, existing, facts, now.plusSeconds(86400)))
                .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.TERMINAL_CONFLICT))
        }
        assertThat(existing.confirmedAt).isEqualTo(now)
    }

    @Test fun `old generation cannot append success or failure or renew lease`() {
        assertThat(decision(facts.copy(currentAttemptGeneration = 3)))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.STALE_GENERATION))
        val success = report.copy(type = NaraRangeTerminalType.VERIFIED_SUCCESS, failureCause = null, errorCode = null)
        assertThat(decision(facts.copy(currentAttemptGeneration = 3, verifiedCertificateId = "proof"), proposed = success))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.STALE_GENERATION))
        assertThat(NaraRangeAttemptFence.renewLease(facts, 1, now.plusSeconds(120), now))
            .isEqualTo(NaraRangeLeaseDecision.Rejected(NaraRangePolicyRejection.STALE_GENERATION))
    }

    @Test fun `reset after claim rejects late success and failure but earlier nonoverlapping reset does not`() {
        val reset = facts.copy(currentOverlappingResetSequence = 11)
        assertThat(decision(reset)).isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.RESET_SINCE_CLAIM))
        val success = report.copy(type = NaraRangeTerminalType.VERIFIED_SUCCESS, failureCause = null, errorCode = null)
        assertThat(decision(reset.copy(verifiedCertificateId = "proof"), proposed = success))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.RESET_SINCE_CLAIM))
        assertThat(decision(facts.copy(currentOverlappingResetSequence = 10))).isInstanceOf(NaraRangeTerminalDecision.AcceptNew::class.java)
    }

    @Test fun `lease and absolute processing deadlines reject first writes at exact boundary`() {
        assertThat(
            decision(at = facts.leaseExpiresAt),
        ).isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.LEASE_EXPIRED))
        assertThat(decision(facts.copy(leaseExpiresAt = now.plusSeconds(1200)), facts.processingDeadlineAt))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.PROCESSING_DEADLINE_EXCEEDED))
        assertThat(decision(facts.copy(acceptingResults = false)))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.ATTEMPT_NOT_ACTIVE))
    }

    @Test fun `renewal cannot extend absolute deadline or shorten existing lease`() {
        assertThat(NaraRangeAttemptFence.renewLease(facts, 2, now.plusSeconds(3600), now))
            .isEqualTo(NaraRangeLeaseDecision.Renew(facts.processingDeadlineAt))
        assertThat(NaraRangeAttemptFence.renewLease(facts, 2, now.plusSeconds(30), now))
            .isEqualTo(NaraRangeLeaseDecision.Renew(facts.leaseExpiresAt))
        assertThat(NaraRangeAttemptFence.renewLease(facts, 2, now.plusSeconds(120), facts.leaseExpiresAt))
            .isEqualTo(NaraRangeLeaseDecision.Rejected(NaraRangePolicyRejection.LEASE_EXPIRED))
        assertThat(facts.processingDeadlineAt).isEqualTo(now.plusSeconds(600))
    }

    @Test fun `submission budget differs from lease and source failure counter`() {
        val submission = NaraRangeSubmissionFenceFacts(now.plusSeconds(300), 2, 3)
        assertThat(NaraRangeAttemptFence.checkSubmission(submission, now)).isNull()
        assertThat(NaraRangeAttemptFence.checkSubmission(submission.copy(usedSubmissionAttempts = 3), now))
            .isEqualTo(NaraRangePolicyRejection.SUBMISSION_ATTEMPTS_EXHAUSTED)
        assertThat(NaraRangeAttemptFence.checkSubmission(submission, submission.submissionDeadlineAt))
            .isEqualTo(NaraRangePolicyRejection.SUBMISSION_DEADLINE_EXCEEDED)
        assertThat(NaraRangeAttemptFence.checkSubmission(submission.copy(usedSubmissionAttempts = -1), now))
            .isEqualTo(NaraRangePolicyRejection.INVALID_INPUT)
    }

    @Test fun `resume rejects overlapping active attempt without implicit force cancellation`() {
        assertThat(NaraRangeAttemptFence.checkResume(true)).isEqualTo(NaraRangePolicyRejection.ACTIVE_ATTEMPT_EXISTS)
        assertThat(NaraRangeAttemptFence.checkResume(false)).isNull()
    }

    @Test fun `processing pending or polling exhaustion is not a source or final normalization failure`() {
        assertThat(decision(facts.copy(finalFailureCause = null)))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
        assertThat(decision(facts.copy(finalFailureCause = NaraRangeFailureCause.NORMALIZATION_FINAL_FAILURE)))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
        assertThat(
            decision(
                facts.copy(finalFailureCause = NaraRangeFailureCause.NORMALIZATION_FINAL_FAILURE),
                proposed = report.copy(failureCause = NaraRangeFailureCause.NORMALIZATION_FINAL_FAILURE),
            ),
        ).isInstanceOf(NaraRangeTerminalDecision.AcceptNew::class.java)
    }

    @Test fun `success requires actual matching certificate facts and cannot certify future window`() {
        val success = report.copy(type = NaraRangeTerminalType.VERIFIED_SUCCESS, failureCause = null, errorCode = null)
        assertThat(decision(proposed = success)).isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
        assertThat(decision(facts.copy(verifiedCertificateId = "proof"), proposed = success))
            .isEqualTo(NaraRangeTerminalDecision.AcceptNew(NaraRangeAcceptedTerminal(success, now)))
        val future = NaraCoverageInterval(now, now.plusSeconds(1800))
        assertThat(decision(facts.copy(window = future, verifiedCertificateId = "proof"), proposed = success.copy(window = future)))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
    }

    @Test fun `report cannot substitute another server reservation or carry raw error text`() {
        assertThat(
            decision(proposed = report.copy(attemptId = 2)),
        ).isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
        assertThat(decision(proposed = report.copy(window = NaraCoverageInterval(window.start, now))))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
        assertThat(decision(proposed = report.copy(errorCode = "raw response with secret")))
            .isEqualTo(NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT))
    }
}
