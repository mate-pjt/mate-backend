package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** 수집 완료와 업종 관계 재계산이 같은 최종 업종 목록을 같은 SHA-256 값으로 식별하게 한다. */
@Component
class BidNoticeLicenseLimitFinalIndustryFingerprint {
    fun calculate(industries: List<BidNoticeLicenseLimitFinalIndustry>): String {
        industries.forEach(BidNoticeLicenseLimitFinalIndustry::validate)
        val canonical =
            industries.joinToString("\n") {
                listOf(
                    it.industryKey,
                    it.industryId?.toString().orEmpty(),
                    it.industryCode.orEmpty(),
                    it.industryName,
                    it.mappedToMaster.toString(),
                    it.referenceStatus.name,
                    it.sources
                        .map(BidNoticeIndustrySource::name)
                        .sorted()
                        .joinToString(","),
                ).joinToString("|")
            }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
