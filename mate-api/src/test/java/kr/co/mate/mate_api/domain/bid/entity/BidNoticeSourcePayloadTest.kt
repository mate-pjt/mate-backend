package kr.co.mate.mate_api.domain.bid.entity

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class BidNoticeSourcePayloadTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("필수 값으로 생성하면 초기 상태는 RECEIVED이고 처리 정보는 비어 있다")
        @Test
        fun constructor_requiredFields_initializesReceivedState() {
            val payload = createPayload()

            assertThat(payload.source).isEqualTo("NARA")
            assertThat(payload.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
            assertThat(payload.collectionMode).isEqualTo(SourceCollectionMode.INCREMENTAL)
            assertThat(payload.requestKey).isEqualTo("NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:page=1")
            assertThat(payload.requestParams).isEqualTo(requestParams)
            assertThat(payload.payloadJson).isEqualTo(payloadJson)
            assertThat(payload.fetchedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 2, 30))
            assertThat(payload.status).isEqualTo(SourcePayloadStatus.RECEIVED)
            assertThat(payload.processedAt).isNull()
            assertThat(payload.errorMessage).isNull()
        }

        @DisplayName("itemCount를 생략하면 기본값 0이 적용된다")
        @Test
        fun constructor_itemCountOmitted_defaultsToZero() {
            val payload = createPayload()

            assertThat(payload.itemCount).isZero()
        }

        @DisplayName("itemCount를 명시하면 해당 값이 보존된다")
        @Test
        fun constructor_itemCountProvided_preservesValue() {
            val payload = createPayload(itemCount = 37)

            assertThat(payload.itemCount).isEqualTo(37)
        }

        @DisplayName("collectionMode가 BACKFILL이면 해당 값이 보존된다")
        @Test
        fun constructor_backfillCollectionMode_preservesValue() {
            val payload = createPayload(collectionMode = SourceCollectionMode.BACKFILL)

            assertThat(payload.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
        }

        @DisplayName("itemCount를 0으로 명시하면 0이 보존된다")
        @Test
        fun constructor_itemCountZero_preservesZero() {
            val payload = createPayload(itemCount = 0)

            assertThat(payload.itemCount).isZero()
        }

        @DisplayName("itemCount가 음수이면 생성할 수 없다")
        @Test
        fun constructor_negativeItemCount_throwsMateException() {
            val exception =
                assertThrows<MateException> {
                    createPayload(itemCount = -1)
                }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            assertThat(exception.message).isEqualTo("itemCount must be zero or positive.")
        }

        @DisplayName("itemCount 음수 검증은 IllegalArgumentException을 던지지 않는다")
        @Test
        fun constructor_negativeItemCount_doesNotThrowIllegalArgumentException() {
            assertThatThrownBy {
                createPayload(itemCount = -1)
            }.isNotInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    @DisplayName("처리 성공")
    inner class MarkProcessed {
        @DisplayName("markProcessed 호출 시 상태와 처리 시각이 Clock 기준으로 설정된다")
        @Test
        fun markProcessed_receivedPayload_setsProcessedStateAndTime() {
            val payload = createPayload()

            payload.markProcessed(FIXED_CLOCK)

            assertThat(payload.status).isEqualTo(SourcePayloadStatus.PROCESSED)
            assertThat(payload.processedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 3, 45))
            assertThat(payload.errorMessage).isNull()
        }

        @DisplayName("markProcessed를 다시 호출하면 처리 시각이 최신 Clock 기준으로 갱신된다")
        @Test
        fun markProcessed_processedPayload_updatesProcessedAtFromLatestClock() {
            val payload = createPayload()
            payload.markProcessed(FIXED_CLOCK)

            payload.markProcessed(SECOND_FIXED_CLOCK)

            assertThat(payload.status).isEqualTo(SourcePayloadStatus.PROCESSED)
            assertThat(payload.processedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 5, 10))
            assertThat(payload.errorMessage).isNull()
        }

        @DisplayName("실패 상태에서 markProcessed를 호출하면 기존 오류 메시지가 제거된다")
        @Test
        fun markProcessed_failedPayload_clearsErrorMessage() {
            val payload = createPayload()
            payload.markFailed("파싱 실패")

            payload.markProcessed(FIXED_CLOCK)

            assertThat(payload.status).isEqualTo(SourcePayloadStatus.PROCESSED)
            assertThat(payload.processedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 3, 45))
            assertThat(payload.errorMessage).isNull()
        }
    }

    @Nested
    @DisplayName("처리 실패")
    inner class MarkFailed {
        @DisplayName("markFailed 호출 시 상태가 FAILED가 되고 오류 메시지가 저장된다")
        @Test
        fun markFailed_withMessage_setsFailedStateAndMessage() {
            val payload = createPayload()

            payload.markFailed("나라장터 payload 파싱 실패")

            assertThat(payload.status).isEqualTo(SourcePayloadStatus.FAILED)
            assertThat(payload.errorMessage).isEqualTo("나라장터 payload 파싱 실패")
            assertThat(payload.processedAt).isNull()
        }

        @DisplayName("빈 오류 메시지를 전달하면 빈 문자열로 저장된다")
        @Test
        fun markFailed_emptyMessage_preservesEmptyMessage() {
            val payload = createPayload()

            payload.markFailed("")

            assertThat(payload.status).isEqualTo(SourcePayloadStatus.FAILED)
            assertThat(payload.errorMessage).isEmpty()
        }

        @DisplayName("성공 처리된 payload에 markFailed를 호출하면 실패 상태와 오류 메시지가 반영된다")
        @Test
        fun markFailed_processedPayload_setsFailedStateAndMessage() {
            val payload = createPayload()
            payload.markProcessed(FIXED_CLOCK)

            payload.markFailed("후속 정규화 실패")

            assertThat(payload.status).isEqualTo(SourcePayloadStatus.FAILED)
            assertThat(payload.errorMessage).isEqualTo("후속 정규화 실패")
            assertThat(payload.processedAt).isEqualTo(LocalDateTime.of(2026, 5, 19, 3, 45))
        }

        @DisplayName("1000자 오류 메시지는 그대로 저장된다")
        @Test
        fun markFailed_messageAtLimit_preservesMessage() {
            val payload = createPayload()
            val message = "가".repeat(ERROR_MESSAGE_MAX_LENGTH)

            payload.markFailed(message)

            assertThat(payload.errorMessage).hasSize(ERROR_MESSAGE_MAX_LENGTH)
            assertThat(payload.errorMessage).isEqualTo(message)
        }

        @DisplayName("1001자 오류 메시지는 1000자로 잘린다")
        @Test
        fun markFailed_messageOverLimit_truncatesMessage() {
            val payload = createPayload()
            val message = "나".repeat(ERROR_MESSAGE_MAX_LENGTH + 1)

            payload.markFailed(message)

            assertThat(payload.errorMessage).hasSize(ERROR_MESSAGE_MAX_LENGTH)
            assertThat(payload.errorMessage).isEqualTo("나".repeat(ERROR_MESSAGE_MAX_LENGTH))
        }
    }

    @Nested
    @DisplayName("Enum 계약")
    inner class EnumContract {
        @DisplayName("나라장터 공사 공고 목록 operation 계약값이 존재한다")
        @Test
        fun naraSourceOperation_contractValue_exists() {
            assertThat(NaraSourceOperation.valueOf("GET_BID_PBLANC_LIST_INFO_CNSTWK"))
                .isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
        }

        @DisplayName("source payload status 계약값 3종이 존재한다")
        @Test
        fun sourcePayloadStatus_contractValues_exist() {
            assertThat(SourcePayloadStatus.entries)
                .containsExactly(
                    SourcePayloadStatus.RECEIVED,
                    SourcePayloadStatus.PROCESSED,
                    SourcePayloadStatus.FAILED,
                )
        }

        @DisplayName("source collection mode 필수 계약값이 존재한다")
        @Test
        fun sourceCollectionMode_contractValues_exist() {
            assertThat(SourceCollectionMode.entries)
                .contains(
                    SourceCollectionMode.BACKFILL,
                    SourceCollectionMode.INCREMENTAL,
                )
        }
    }

    private fun createPayload(
        itemCount: Int = 0,
        collectionMode: SourceCollectionMode = SourceCollectionMode.INCREMENTAL,
    ): BidNoticeSourcePayload =
        BidNoticeSourcePayload(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = collectionMode,
            requestKey = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260519:page=1",
            requestParams = requestParams,
            payloadJson = payloadJson,
            fetchedAt = LocalDateTime.of(2026, 5, 19, 2, 30),
            itemCount = itemCount,
        )

    companion object {
        private const val ERROR_MESSAGE_MAX_LENGTH = 1000
        private val ZONE_SEOUL = ZoneId.of("Asia/Seoul")
        private val FIXED_CLOCK =
            Clock.fixed(
                LocalDate.of(2026, 5, 19).atTime(3, 45).toInstant(ZoneOffset.ofHours(9)),
                ZONE_SEOUL,
            )
        private val SECOND_FIXED_CLOCK =
            Clock.fixed(
                LocalDate.of(2026, 5, 19).atTime(5, 10).toInstant(ZoneOffset.ofHours(9)),
                ZONE_SEOUL,
            )
        private val objectMapper = ObjectMapper()
        private val requestParams: JsonNode =
            objectMapper.readTree(
                """
                {
                  "inqryDiv": "1",
                  "pageNo": 1,
                  "numOfRows": 100
                }
                """.trimIndent(),
            )
        private val payloadJson: JsonNode =
            objectMapper.readTree(
                """
                {
                  "response": {
                    "header": {
                      "resultCode": "00"
                    },
                    "body": {
                      "items": {
                        "item": []
                      }
                    }
                  }
                }
                """.trimIndent(),
            )
    }
}
