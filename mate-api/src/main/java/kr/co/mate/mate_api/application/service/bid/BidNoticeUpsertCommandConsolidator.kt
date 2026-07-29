package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand

/** 같은 페이지의 공고를 원본 버전 순으로 정리하고 비결정적 중복을 거부한다. */
fun List<BidNoticeUpsertCommand>.consolidateBySourceVersion(): List<BidNoticeUpsertCommand> =
    groupBy { it.key }
        .map { (key, sameKeyCommands) ->
            val latestSourceVersion = sameKeyCommands.maxOf { it.sourceVersionAt }
            val latestCommands =
                sameKeyCommands
                    .filter { it.sourceVersionAt.isEqual(latestSourceVersion) }
                    .distinct()
            if (latestCommands.size != 1) {
                throw BidNoticeSourceVersionConflictException(
                    "같은 원본 버전의 공고 내용이 서로 다릅니다. " +
                        "bidNtceNo=${key.bidNtceNo}, bidNtceOrd=${key.bidNtceOrd}, " +
                        "sourceVersionAt=$latestSourceVersion",
                )
            }
            latestCommands.single()
        }.sortedWith(compareBy({ it.bidNtceNo }, { it.bidNtceOrd }))

/** 같은 공고·버전에 서로 다른 정규화 결과가 있어 결정적으로 저장할 수 없을 때 발생한다. */
class BidNoticeSourceVersionConflictException(
    message: String,
) : RuntimeException(message)
