package kr.co.mate.mate_api.domain.companydocument

import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CompanyDocumentUploadTest {
    @Test
    fun `PDF JPG JPEG PNG의 exact MIME과 1에서 10MB 경계를 허용한다`() {
        val formats =
            listOf(
                "document.pdf" to "application/pdf",
                "document.jpg" to "image/jpeg",
                "document.JPEG" to "image/jpeg",
                "document.png" to "image/png",
            )

        formats.forEach { (filename, contentType) ->
            val upload = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "  $filename  ", contentType, 1L, SHA256)
            assertThat(upload.originalFilename).isEqualTo(filename)
            assertThat(upload.contentType).isEqualTo(contentType)
        }
        assertThat(
            CompanyDocumentUpload
                .of(
                    "BUSINESS_REGISTRATION",
                    "max.pdf",
                    "application/pdf",
                    CompanyDocumentUpload.MAX_SIZE_BYTES,
                    SHA256,
                ).sizeBytes,
        ).isEqualTo(10L * 1024L * 1024L)
    }

    @Test
    fun `extension과 exact MIME 불일치 또는 미지원 문서 종류를 415로 거부한다`() {
        listOf(
            arrayOf("OTHER", "document.pdf", "application/pdf"),
            arrayOf("BUSINESS_REGISTRATION", "document.gif", "image/gif"),
            arrayOf("BUSINESS_REGISTRATION", "document.jpg", "image/jpg"),
            arrayOf("BUSINESS_REGISTRATION", "document.pdf", "Application/Pdf"),
        ).forEach { values ->
            assertThatThrownBy { CompanyDocumentUpload.of(values[0], values[1], values[2], 1L, SHA256) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.TYPE_NOT_ALLOWED)
                }
        }
    }

    @Test
    fun `0 byte와 uppercase 또는 잘못된 SHA-256, 경로형 파일명을 400으로 거부한다`() {
        listOf(
            { CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 0L, SHA256) },
            { CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1L, SHA256.uppercase()) },
            { CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1L, "a".repeat(63)) },
            { CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "../document.pdf", "application/pdf", 1L, SHA256) },
        ).forEach { action ->
            assertThatThrownBy { action() }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        }
    }

    @Test
    fun `10MB 초과는 413이고 문자열 출력에는 파일명과 checksum이 없다`() {
        assertThatThrownBy {
            CompanyDocumentUpload.of(
                "BUSINESS_REGISTRATION",
                "document.pdf",
                "application/pdf",
                CompanyDocumentUpload.MAX_SIZE_BYTES + 1,
                SHA256,
            )
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.TOO_LARGE)
        }

        val upload = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "secret.pdf", "application/pdf", 1L, SHA256)
        assertThat(upload.toString()).doesNotContain("secret.pdf", SHA256)
    }

    private companion object {
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
