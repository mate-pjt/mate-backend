package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.attachment.command.BidNoticeAttachmentReplaceCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReplacement
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException

/** 공고 본문과 sibling replacement가 같은 공고 key 집합인지 쓰기 전에 검증한다. */
object BidNoticeListReplacementConsistency {
    /** 준비된 세 command family가 중복 없이 정확히 같은 key를 소유하는지 검증한다. */
    fun validatePrepared(result: BidNoticeListSourcePayloadPreparedResult.Page) {
        val upsertKeys = uniqueKeys(result.upsertCommands.map { it.key }, "공고")
        val attachmentKeys = uniqueKeys(result.attachmentReplacements.map { it.noticeKey }, "첨부파일")
        val capabilityKeys = uniqueKeys(result.constructionCapabilityLimitReplacements.map { it.noticeKey }, "시공능력 제한")
        if (attachmentKeys != upsertKeys || capabilityKeys != upsertKeys) {
            permanent("준비된 공고와 sibling 교체 대상 key가 일치하지 않습니다. sourcePayloadId=${result.sourcePayloadId}")
        }
    }

    /** DB가 실제 insert/update한 key에 해당하는 command만 각 sibling 교체 대상으로 선택한다. */
    fun selectApplied(
        result: BidNoticeListSourcePayloadPreparedResult.Page,
        appliedKeys: Set<BidNoticeSourceKey>,
    ): AppliedReplacements {
        val commands = result.upsertCommands.filter { it.key in appliedKeys }
        val attachments = result.attachmentReplacements.filter { it.noticeKey in appliedKeys }
        val capabilityLimits = result.constructionCapabilityLimitReplacements.filter { it.noticeKey in appliedKeys }
        if (commands.size != appliedKeys.size || attachments.size != appliedKeys.size || capabilityLimits.size != appliedKeys.size) {
            permanent(
                "공고 DB 반영 key와 sibling 교체 대상 건수가 일치하지 않습니다. " +
                    "sourcePayloadId=${result.sourcePayloadId}, appliedKeyCount=${appliedKeys.size}",
            )
        }
        return AppliedReplacements(commands, attachments, capabilityLimits)
    }

    private fun uniqueKeys(
        keys: List<BidNoticeSourceKey>,
        label: String,
    ): Set<BidNoticeSourceKey> {
        val unique = keys.toSet()
        if (unique.size != keys.size) permanent("준비된 $label 대상에 중복 공고 key가 있습니다.")
        return unique
    }

    private fun permanent(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)
}

/** DB가 실제 반영한 공고에 대응하는 후속 교체 command 묶음이다. */
data class AppliedReplacements(
    val upsertCommands: List<BidNoticeUpsertCommand>,
    val attachments: List<BidNoticeAttachmentReplaceCommand>,
    val constructionCapabilityLimits: List<BidNoticeConstructionCapabilityLimitReplacement>,
)
