package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import java.time.OffsetDateTime

/** 나라장터 공고 종류와 정정 정보를 Mate의 현재 공고 메타데이터로 정규화한다. */
internal object NaraBidNoticeChangeMetadataNormalizer {
    /**
     * 공식 공고 종류를 상태로 바꾸고 변경·취소 공고에만 사용자 표시용 정정 정보를 남긴다.
     *
     * `changedAtText`는 값 존재 여부만 판단한다. 시각 값은 앞 단계에서 엄격하게 검증된
     * `sourceVersionAt`을 재사용하여 등록일시 fallback을 정정 시각으로 오인하지 않는다.
     */
    fun normalize(
        noticeKindName: String?,
        changedAtText: String?,
        changeReasonText: String?,
        sourceVersionAt: OffsetDateTime,
    ): Result {
        val status =
            when (noticeKindName) {
                "등록공고" -> BidNoticeStatus.NORMAL
                "변경공고" -> BidNoticeStatus.MODIFIED
                "취소공고" -> BidNoticeStatus.CANCELLED
                "재공고" -> BidNoticeStatus.REBID
                else ->
                    return Result.Failure(
                        errorCode = NaraBidNoticeListParseErrorCode.INVALID_NOTICE_KIND,
                        errorField = NOTICE_KIND_NAME_FIELD,
                        errorMessage = "공고 종류 ntceKindNm이 공식 값이 아닙니다.",
                    )
            }

        val normalizedChangeReason = changeReasonText?.takeUnless(String::isBlank)
        val changeReasonLength = normalizedChangeReason?.codePointCount(0, normalizedChangeReason.length)
        if (changeReasonLength != null && changeReasonLength > MAX_CHANGE_REASON_LENGTH) {
            return Result.Failure(
                errorCode = NaraBidNoticeListParseErrorCode.INVALID_CHANGE_REASON,
                errorField = CHANGE_REASON_FIELD,
                errorMessage = "공고 정정 사유가 허용 길이를 초과합니다. maxLength=$MAX_CHANGE_REASON_LENGTH",
            )
        }

        val hasChangeMetadata = status == BidNoticeStatus.MODIFIED || status == BidNoticeStatus.CANCELLED
        return Result.Success(
            status = status,
            noticeChangedAt = sourceVersionAt.takeIf { hasChangeMetadata && !changedAtText.isNullOrBlank() },
            changeReason = normalizedChangeReason.takeIf { hasChangeMetadata },
        )
    }

    /** 나라장터 정정 메타데이터가 정상적으로 정규화됐거나 item 오류로 분류된 결과다. */
    sealed interface Result {
        data class Success(
            val status: BidNoticeStatus,
            val noticeChangedAt: OffsetDateTime?,
            val changeReason: String?,
        ) : Result

        data class Failure(
            val errorCode: NaraBidNoticeListParseErrorCode,
            val errorField: String,
            val errorMessage: String,
        ) : Result
    }

    private const val NOTICE_KIND_NAME_FIELD = "ntceKindNm"
    private const val CHANGE_REASON_FIELD = "chgNtceRsn"
    private const val MAX_CHANGE_REASON_LENGTH = 4000
}
