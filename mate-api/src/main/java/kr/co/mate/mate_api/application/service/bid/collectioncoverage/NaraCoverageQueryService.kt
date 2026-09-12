package kr.co.mate.mate_api.application.service.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageDateSummary
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageDayResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageEvidenceResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryContext
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageRangeResult
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.global.config.properties.NaraCollectionCoverageProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** 단일 서버 시각으로 DB snapshot을 얻은 뒤 transaction 밖에서 구간과 응답을 조립한다. */
@Service
class NaraCoverageQueryService(
    private val port: NaraCoverageQueryPort,
    private val properties: NaraCollectionCoverageProperties,
    private val clock: Clock,
) : NaraCoverageQueryUseCase {
    override fun getRange(query: NaraCoverageQuery): NaraCoverageRangeResult {
        val context = context(query)
        // 표시 날짜 전체를 한 번 읽고 날짜별 계산만 메모리에서 수행한다.
        val projector = projector(query, context)
        val days =
            query.startDate.datesUntil(query.endDate.plusDays(1)).toList().map {
                NaraCoverageDateSummary(it, projector.summarize(dayWindow(it)))
            }
        return NaraCoverageRangeResult(context, days)
    }

    override fun getDay(query: NaraCoverageQuery): NaraCoverageDayResult {
        if (!query.startDate.equals(query.endDate)) throw MateException(NaraCollectionCoverageErrorCode.INVALID_QUERY)
        // 하루 입력을 확인한 뒤 서버 시각을 고정하고 세 종류의 실제 행을 함께 읽는다.
        val context = context(query)
        val projector = projector(query, context)
        val day = dayWindow(query.startDate)
        // 근거 참조 상한 검사가 끝난 뒤에만 응답용 증거 ID 목록을 조립한다.
        val slots =
            (0 until 48).map {
                projector.slot(NaraCoverageInterval(day.start.plusSeconds(it * 1800L), day.start.plusSeconds((it + 1) * 1800L)))
            }
        val evidence =
            projector.evidence.map {
                NaraCoverageEvidenceResult(it.evidenceId, it.runId, it.group, it.interval, it.verifiedAt, it.pageCount, it.totalCount)
            }
        return NaraCoverageDayResult(context, query.startDate, evidence, slots)
    }

    /** 증거·기간 계산 시각을 한 번 고정한다. 실행 상태는 이후 일관된 DB snapshot의 값이며 과거 복원이 아니다. */
    private fun context(query: NaraCoverageQuery) =
        NaraCoverageQueryContext(
            clock.instant(),
            query.startDate,
            query.endDate,
            query.expectedGroups,
            properties.operationalStart != null,
            properties.graceSeconds,
        )

    /** 전체 범위의 세 가지 행 묶음을 읽는다. 쿼리별 상한 초과는 여기서 응답 생성 전에 전파된다. */
    private fun projector(
        query: NaraCoverageQuery,
        context: NaraCoverageQueryContext,
    ): NaraCoverageQueryProjector {
        val interval = NaraCoverageInterval(dayWindow(query.startDate).start, dayWindow(query.endDate).endExclusive)
        return NaraCoverageQueryProjector(context, port.read(interval, query.expectedGroups, context.asOf), properties.operationalStart)
    }

    /** 서울 날짜의 자정을 UTC instant로 옮기고 다음 날짜 자정을 제외 경계로 사용한다. */
    private fun dayWindow(date: LocalDate) =
        NaraCoverageInterval(date.atStartOfDay(SEOUL).toInstant(), date.plusDays(1).atStartOfDay(SEOUL).toInstant())

    companion object {
        private val SEOUL = ZoneId.of("Asia/Seoul")
    }
}
