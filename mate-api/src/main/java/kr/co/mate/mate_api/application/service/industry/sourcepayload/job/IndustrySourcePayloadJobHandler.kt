package kr.co.mate.mate_api.application.service.industry.sourcepayload.job

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

/** 공통 worker의 업종 해석/완료 연결이다. 안전 예외만 공통 실패 로깅 경계에 전달한다. */
@Component
class IndustrySourcePayloadJobHandler(
    private val raws: IndustrySourcePayloadPort,
    private val links: IndustrySourcePayloadJobLinkPort,
    private val parser: NaraIndustryMasterPayloadParser,
    private val finalizer: IndustrySourcePayloadJobFinalizer,
) : NaraSourcePayloadJobHandler {
    override val payloadType = NaraSourcePayloadType.INDUSTRY_MASTER

    override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult =
        safely {
            val link = links.findByJobId(claim.jobId) ?: invalid()
            val raw = raws.findById(link.sourcePayloadId) ?: invalid()
            if (raw.processingJobId != claim.jobId || claim.payloadType != payloadType) invalid()
            // 이관된 미처리 원문을 새 파서로 몰래 해석하지 않는다. 안전한 최종 실패 뒤 명시 복구만 새 버전을 부여한다.
            if (link.parserContractVersion != VERSION) throw NaraSourcePayloadJobPermanentException("INDUSTRY_PARSER_VERSION_UNSUPPORTED")
            IndustrySourcePayloadPreparedResult(
                raw.id,
                raw.fetchedAt,
                raw.itemCount,
                link.parserContractVersion,
                parser.parse(raw.payloadJson),
            )
        }

    override fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean =
        safely {
            finalizer.finalize(claim, preparedResult as? IndustrySourcePayloadPreparedResult ?: invalid())
        }

    /** 업무 오류 코드·재시도 정보와 영구 실패 분류는 유지하고 원문 상세·cause를 공통 로그로 전달하지 않는다. */
    private fun <T> safely(action: () -> T): T =
        try {
            action()
        } catch (exception: MateException) {
            // 처리권 거절은 같은 코드로 식별하게 하되 원문을 담을 수 있는 상세와 원인 예외는 끊는다.
            throw exception.retryAfterSeconds
                ?.let { MateException(exception.errorCode, it) }
                ?: MateException(exception.errorCode)
        } catch (_: DataIntegrityViolationException) {
            throw NaraSourcePayloadJobPermanentException("INDUSTRY_DATA_INTEGRITY_FAILURE")
        } catch (_: NaraSourcePayloadJobPermanentException) {
            throw NaraSourcePayloadJobPermanentException("INDUSTRY_PROCESSING_PERMANENT_FAILURE")
        } catch (_: RuntimeException) {
            throw IllegalStateException("INDUSTRY_PROCESSING_TECHNICAL_FAILURE")
        }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private companion object {
        const val VERSION = "industry-master-v2"
    }
}
