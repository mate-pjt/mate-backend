package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentQueryPort
import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.stream.Stream

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticeAttachmentPersistenceAdapterTest {
    @Autowired
    private lateinit var persistencePort: BidNoticeAttachmentPersistencePort

    @Autowired
    private lateinit var queryPort: BidNoticeAttachmentQueryPort

    @Autowired
    private lateinit var noticePort: BidNoticePersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM bid_notice_attachments")
        jdbcTemplate.update("DELETE FROM bid_notice_user_publications")
        jdbcTemplate.update("DELETE FROM bid_notice_user_publication_requirements")
        jdbcTemplate.update("DELETE FROM bid_notices")
    }

    @Test
    @DisplayName("첨부파일은 입력 순서와 무관하게 원문 슬롯 순서로 저장·조회한다")
    fun replaceAll_unsortedItems_returnsStableSlotOrder() {
        val noticeId = insertNotice("ORDERED")

        persistencePort.replaceAll(
            listOf(
                replacement(
                    "ORDERED",
                    item(10, "열.pdf"),
                    item(1, "하나.pdf"),
                    item(5, "다섯.xlsx"),
                ),
            ),
        )

        val result = requireNotNull(queryPort.findByBidNoticeId(noticeId))
        assertThat(result.attachments.map { it.fileOrder }).containsExactly(1, 5, 10)
        assertThat(result.attachments.map { it.fileName }).containsExactly("하나.pdf", "다섯.xlsx", "열.pdf")
        assertThat(result.attachments.map { it.attachmentId }).doesNotHaveDuplicates()
    }

    @Test
    @DisplayName("전체 교체는 이전 행을 soft-delete하고 새 목록만 활성화한다")
    fun replaceAll_existingAttachments_softDeletesOldSet() {
        val noticeId = insertNotice("REPLACE")
        persistencePort.replaceAll(listOf(replacement("REPLACE", item(1, "old-1.pdf"), item(2, "old-2.pdf"))))
        val oldIds = requireNotNull(queryPort.findByBidNoticeId(noticeId)).attachments.map { it.attachmentId }

        persistencePort.replaceAll(listOf(replacement("REPLACE", item(2, "new-2.pdf"))))

        val active = requireNotNull(queryPort.findByBidNoticeId(noticeId)).attachments
        assertThat(active.map { it.fileName }).containsExactly("new-2.pdf")
        assertThat(active.single().attachmentId).isNotIn(oldIds)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_attachments WHERE id IN (?, ?) AND deleted_at IS NOT NULL",
                Int::class.java,
                oldIds[0],
                oldIds[1],
            ),
        ).isEqualTo(2)
    }

    @Test
    @DisplayName("빈 목록 교체는 해당 공고 첨부파일만 모두 비활성화한다")
    fun replaceAll_emptySet_deletesTargetOnly() {
        val targetId = insertNotice("EMPTY")
        val otherId = insertNotice("OTHER")
        persistencePort.replaceAll(
            listOf(
                replacement("EMPTY", item(1, "target.pdf")),
                replacement("OTHER", item(1, "other.pdf")),
            ),
        )

        persistencePort.replaceAll(listOf(replacement("EMPTY")))

        assertThat(requireNotNull(queryPort.findByBidNoticeId(targetId)).attachments).isEmpty()
        assertThat(requireNotNull(queryPort.findByBidNoticeId(otherId)).attachments.map { it.fileName })
            .containsExactly("other.pdf")
    }

    @Test
    @DisplayName("교체 대상 중 없는 공고가 있으면 유효한 공고의 기존 첨부파일도 보존한다")
    fun replaceAll_oneMissingNotice_rejectsAtomicallyBeforeDeletion() {
        val noticeId = insertNotice("PRESERVE")
        persistencePort.replaceAll(listOf(replacement("PRESERVE", item(1, "preserved.pdf"))))

        assertThatThrownBy {
            persistencePort.replaceAll(
                listOf(
                    replacement("PRESERVE", item(1, "changed.pdf")),
                    replacement("MISSING", item(1, "missing.pdf")),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).attachments.map { it.fileName })
            .containsExactly("preserved.pdf")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidCommands")
    @DisplayName("잘못된 교체 command는 DB 변경 전에 거부한다")
    fun replaceAll_invalidCommand_rejectsBeforeWrite(case: InvalidCommandCase) {
        val noticeId = insertNotice("INVALID")
        persistencePort.replaceAll(listOf(replacement("INVALID", item(1, "preserved.pdf"))))

        assertThatThrownBy { persistencePort.replaceAll(listOf(case.command)) }
            .isInstanceOf(MateException::class.java)

        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).attachments.map { it.fileName })
            .containsExactly("preserved.pdf")
    }

    @Test
    @DisplayName("같은 공고 key가 한 batch에 중복되면 기존 첨부파일을 보존한다")
    fun replaceAll_duplicateNoticeKey_rejectsBeforeWrite() {
        val noticeId = insertNotice("DUPLICATE")
        persistencePort.replaceAll(listOf(replacement("DUPLICATE", item(1, "preserved.pdf"))))

        assertThatThrownBy {
            persistencePort.replaceAll(
                listOf(
                    replacement("DUPLICATE", item(1, "first.pdf")),
                    replacement("DUPLICATE", item(2, "second.pdf")),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(requireNotNull(queryPort.findByBidNoticeId(noticeId)).attachments.map { it.fileName })
            .containsExactly("preserved.pdf")
    }

    @Test
    @DisplayName("본문 메타데이터는 활성 소유 관계가 정확할 때만 반환한다")
    fun findContent_ownerAndActiveState_returnsOnlyExactMatch() {
        val ownerId = insertNotice("OWNER")
        val otherId = insertNotice("NONOWNER")
        persistencePort.replaceAll(listOf(replacement("OWNER", item(1, "owned.pdf"))))
        val attachmentId = requireNotNull(queryPort.findByBidNoticeId(ownerId)).attachments.single().attachmentId

        val found = requireNotNull(queryPort.findContent(ownerId, attachmentId))
        assertThat(found.bidNoticeId).isEqualTo(ownerId)
        assertThat(found.attachmentId).isEqualTo(attachmentId)
        assertThat(found.bidNtceNo).isEqualTo("OWNER")
        assertThat(found.fileName).isEqualTo("owned.pdf")
        assertThat(queryPort.findContent(otherId, attachmentId)).isNull()

        jdbcTemplate.update("UPDATE bid_notice_attachments SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", attachmentId)
        assertThat(queryPort.findContent(ownerId, attachmentId)).isNull()
    }

    @Test
    @DisplayName("삭제된 공고는 목록과 본문 조회에서 존재하지 않는 것으로 취급한다")
    fun query_softDeletedNotice_returnsNull() {
        val noticeId = insertNotice("DELETED")
        persistencePort.replaceAll(listOf(replacement("DELETED", item(1, "file.pdf"))))
        val attachmentId = requireNotNull(queryPort.findByBidNoticeId(noticeId)).attachments.single().attachmentId
        jdbcTemplate.update("UPDATE bid_notices SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", noticeId)

        assertThat(queryPort.findByBidNoticeId(noticeId)).isNull()
        assertThat(queryPort.findContent(noticeId, attachmentId)).isNull()
    }

    private fun insertNotice(bidNtceNo: String): Long {
        noticePort.upsertAll(
            listOf(
                BidNoticeUpsertCommand(
                    bidNtceNo = bidNtceNo,
                    bidNtceOrd = "00",
                    sourceVersionAt = OffsetDateTime.parse("2026-08-01T09:00:00+09:00"),
                    noticeName = "notice-$bidNtceNo",
                ),
            ),
        )
        return requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM bid_notices WHERE bid_ntce_no = ? AND bid_ntce_ord = '00'",
                Long::class.java,
                bidNtceNo,
            ),
        )
    }

    private fun replacement(
        bidNtceNo: String,
        vararg items: BidNoticeAttachmentReplaceCommand.Item,
    ) = BidNoticeAttachmentReplaceCommand(BidNoticeSourceKey(bidNtceNo, "00"), items.toList())

    private fun item(
        order: Int,
        name: String,
        url: String = "https://www.g2b.go.kr/file/$order",
    ) = BidNoticeAttachmentReplaceCommand.Item(order, name, url)

    data class InvalidCommandCase(
        val label: String,
        val command: BidNoticeAttachmentReplaceCommand,
    ) {
        override fun toString(): String = label
    }

    companion object {
        @JvmStatic
        fun invalidCommands(): Stream<InvalidCommandCase> {
            fun replacement(vararg items: BidNoticeAttachmentReplaceCommand.Item) =
                BidNoticeAttachmentReplaceCommand(BidNoticeSourceKey("INVALID", "00"), items.toList())

            fun item(
                order: Int,
                name: String = "file.pdf",
                url: String = "https://www.g2b.go.kr/file",
            ) = BidNoticeAttachmentReplaceCommand.Item(order, name, url)

            return Stream.of(
                InvalidCommandCase("순서 0", replacement(item(0))),
                InvalidCommandCase("순서 11", replacement(item(11))),
                InvalidCommandCase("중복 순서", replacement(item(1), item(1, "duplicate.pdf"))),
                InvalidCommandCase("11개", replacement(*(1..11).map { item(it) }.toTypedArray())),
                InvalidCommandCase("빈 파일명", replacement(item(1, "   "))),
                InvalidCommandCase("파일명 401자", replacement(item(1, "가".repeat(401)))),
                InvalidCommandCase("빈 URL", replacement(item(1, url = "   "))),
            )
        }
    }
}
