package kr.co.mate.mate_api.adapter.out.nara

import kr.co.mate.mate_api.adapter.out.nara.dto.NaraApiResponse
import kr.co.mate.mate_api.adapter.out.nara.dto.NaraBidBaseAmountDto
import kr.co.mate.mate_api.adapter.out.nara.dto.NaraBidNoticeDto
import kr.co.mate.mate_api.adapter.out.nara.dto.NaraBidRegionDto
import kr.co.mate.mate_api.adapter.out.nara.enums.NaraApiResultCode
import kr.co.mate.mate_api.application.port.out.nara.NaraBidBaseAmount
import kr.co.mate.mate_api.application.port.out.nara.NaraBidNotice
import kr.co.mate.mate_api.application.port.out.nara.NaraBidRegion
import kr.co.mate.mate_api.application.port.out.nara.NaraMarketPort
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatusCode
import org.springframework.retry.annotation.Backoff
import org.springframework.retry.annotation.Retryable
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI

@Component
class NaraMarketClient(
    private val restClient: RestClient,
    private val properties: NaraMarketProperties,
) : NaraMarketPort {
    companion object {
        private val log = LoggerFactory.getLogger(NaraMarketClient::class.java)

        private const val PATH_BID_NOTICE_LIST = "/getBidPblancListInfoCnstwk"
        private const val PATH_BID_BASE_AMOUNT = "/getBidPblancListInfoCnstwkBsisAmount"
        private const val PATH_BID_REGION = "/getBidPblancListInfoPrtcptPsblRgn"

        private const val PARAM_SERVICE_KEY = "serviceKey"
        private const val PARAM_INQRY_DIV = "inqryDiv"
        private const val PARAM_INQRY_BGN_DT = "inqryBgnDt"
        private const val PARAM_INQRY_END_DT = "inqryEndDt"
        private const val PARAM_PAGE_NO = "pageNo"
        private const val PARAM_NUM_OF_ROWS = "numOfRows"
        private const val PARAM_TYPE = "type"
        private const val PARAM_BID_NTCE_NO = "bidNtceNo"

        private const val VALUE_TYPE_JSON = "json"
        private const val VALUE_INQRY_DIV_NEW = "1"
    }

    @Retryable(
        retryFor = [ResourceAccessException::class, RestClientResponseException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.nara.retry-delay:2000}"),
    )
    override fun getBidNotices(
        inqryDiv: String,
        inqryBgnDt: String,
        inqryEndDt: String,
        pageNo: Int,
    ): List<NaraBidNotice> {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.baseUrl + PATH_BID_NOTICE_LIST)
                .queryParam(PARAM_SERVICE_KEY, properties.serviceKey)
                .queryParam(PARAM_INQRY_DIV, inqryDiv)
                .queryParam(PARAM_INQRY_BGN_DT, inqryBgnDt)
                .queryParam(PARAM_INQRY_END_DT, inqryEndDt)
                .queryParam(PARAM_PAGE_NO, pageNo)
                .queryParam(PARAM_NUM_OF_ROWS, properties.pageSize)
                .queryParam(PARAM_TYPE, VALUE_TYPE_JSON)
                .build(true)
                .toUri()

        return fetch(uri, object : ParameterizedTypeReference<NaraApiResponse<NaraBidNoticeDto>>() {})
            .map { it.toPortModel() }
    }

    @Retryable(
        retryFor = [ResourceAccessException::class, RestClientResponseException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.nara.retry-delay:2000}"),
    )
    override fun getBaseAmounts(bidNtceNo: String): List<NaraBidBaseAmount> {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.baseUrl + PATH_BID_BASE_AMOUNT)
                .queryParam(PARAM_SERVICE_KEY, properties.serviceKey)
                .queryParam(PARAM_INQRY_DIV, VALUE_INQRY_DIV_NEW)
                .queryParam(PARAM_BID_NTCE_NO, bidNtceNo)
                .queryParam(PARAM_PAGE_NO, 1)
                .queryParam(PARAM_NUM_OF_ROWS, 10)
                .queryParam(PARAM_TYPE, VALUE_TYPE_JSON)
                .build(true)
                .toUri()

        return fetch(uri, object : ParameterizedTypeReference<NaraApiResponse<NaraBidBaseAmountDto>>() {})
            .map { it.toPortModel() }
    }

    @Retryable(
        retryFor = [ResourceAccessException::class, RestClientResponseException::class],
        maxAttempts = 3,
        backoff = Backoff(delayExpression = "\${mate.api.nara.retry-delay:2000}"),
    )
    override fun getParticipationRegions(bidNtceNo: String): List<NaraBidRegion> {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.baseUrl + PATH_BID_REGION)
                .queryParam(PARAM_SERVICE_KEY, properties.serviceKey)
                .queryParam(PARAM_INQRY_DIV, VALUE_INQRY_DIV_NEW)
                .queryParam(PARAM_BID_NTCE_NO, bidNtceNo)
                .queryParam(PARAM_PAGE_NO, 1)
                .queryParam(PARAM_NUM_OF_ROWS, 100)
                .queryParam(PARAM_TYPE, VALUE_TYPE_JSON)
                .build(true)
                .toUri()

        return fetch(uri, object : ParameterizedTypeReference<NaraApiResponse<NaraBidRegionDto>>() {})
            .map { it.toPortModel() }
    }

    private fun <T> fetch(
        uri: URI,
        responseType: ParameterizedTypeReference<NaraApiResponse<T>>,
    ): List<T> =
        try {
            val response =
                restClient
                    .get()
                    .uri(uri)
                    .retrieve()
                    .body(responseType)

            validateAndExtractItems(response)
        } catch (e: RestClientResponseException) {
            handleHttpError(e.statusCode, uri, e)
            throw e
        } catch (e: ResourceAccessException) {
            AppLog.warn(log, "NARA_API_NETWORK_ERROR", "네트워크/타임아웃 에러. 재시도 수행 예정", e)
            throw e
        } catch (e: MateException) {
            throw e
        } catch (e: Exception) {
            AppLog.error(log, "NARA_API_UNKNOWN_ERROR", "알 수 없는 에러 발생", e)
            throw MateException(NaraApiErrorCode.API_SERVER_ERROR, "알 수 없는 에러: ${e.message}")
        }

    private fun <T> validateAndExtractItems(response: NaraApiResponse<T>?): List<T> {
        if (response?.response == null) {
            throw MateException(NaraApiErrorCode.API_SERVER_ERROR, "API 응답이 비어있습니다.")
        }

        val header = response.response.header
        if (header != null) {
            val resultCode = NaraApiResultCode.from(header.resultCode)
            try {
                resultCode.validate(header.resultMsg)
            } catch (e: MateException) {
                AppLog.error(log, "NARA_API_ERROR_RESPONSE", "나라장터 API 오류 반환: ${e.message}")
                throw e
            }
        }

        return response.response.body?.items ?: emptyList()
    }

    private fun handleHttpError(
        status: HttpStatusCode,
        uri: URI,
        e: Exception,
    ) {
        if (status.is4xxClientError) {
            if (status.value() == 429) {
                AppLog.warn(log, "NARA_API_RATE_LIMIT_429", "429 Too Many Requests 발생", e)
            } else {
                AppLog.error(log, "NARA_API_CLIENT_ERROR", "클라이언트 요청 에러 (4xx)", e)
                throw MateException(NaraApiErrorCode.API_BAD_REQUEST, "잘못된 API 요청 (상태코드: ${status.value()})")
            }
        } else if (status.is5xxServerError) {
            AppLog.warn(log, "NARA_API_SERVER_ERROR_5XX", "서버 에러 (5xx), 재시도 예정", e)
        }
    }

    private fun NaraBidNoticeDto.toPortModel(): NaraBidNotice =
        NaraBidNotice(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidNtceNm = bidNtceNm,
            chgDt = chgDt,
            rgstDt = rgstDt,
            ntceKindNm = ntceKindNm,
            bidMethdNm = bidMethdNm,
            cntrctCnclsMthdNm = cntrctCnclsMthdNm,
            bidBeginDt = bidBeginDt,
            bidClseDt = bidClseDt,
            opengDt = opengDt,
            ntceInsttNm = ntceInsttNm,
            dminsttNm = dminsttNm,
            asignBdgtAmt = asignBdgtAmt,
            presmptPrce = presmptPrce,
            sucsfbidLwltRate = sucsfbidLwltRate,
            bidPrtcptLmtYn = bidPrtcptLmtYn,
            ntceDscrptYn = ntceDscrptYn,
            rgnDutyJntcontrctYn = rgnDutyJntcontrctYn,
            pqEvalYn = pqEvalYn,
            arsltCmptYn = arsltCmptYn,
            mtltyAdvcPsblYn = mtltyAdvcPsblYn,
            dtlsBidYn = dtlsBidYn,
            cmmnSpldmdMethdCd = cmmnSpldmdMethdCd,
            ntceSpecDocUrl1 = ntceSpecDocUrl1,
            ntceSpecFileNm1 = ntceSpecFileNm1,
        )

    private fun NaraBidBaseAmountDto.toPortModel(): NaraBidBaseAmount =
        NaraBidBaseAmount(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bsisAmt = bsisAmt,
            pureCnstwkCost = pureCnstwkCost,
        )

    private fun NaraBidRegionDto.toPortModel(): NaraBidRegion =
        NaraBidRegion(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            prtcptPsblRgnNm = prtcptPsblRgnNm,
            prtcptPsblRgnCd = prtcptPsblRgnCd,
        )
}
