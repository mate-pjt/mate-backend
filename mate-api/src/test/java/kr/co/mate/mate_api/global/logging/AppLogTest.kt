package kr.co.mate.mate_api.global.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.MDC

class AppLogTest {
    // Pure event tests own a separate context; they do not alter application/default logging levels.
    private val context = LoggerContext().apply { mdcAdapter = MDC.getMDCAdapter() }
    private val logger = context.getLogger("kr.co.mate.synthetic.AppLogTest")
    private val captured =
        object : ListAppender<ILoggingEvent>() {
            override fun append(event: ILoggingEvent) {
                event.prepareForDeferredProcessing()
                super.append(event)
            }
        }
    private var originalMdc: Map<String, String>? = null

    @BeforeEach
    fun captureRealEvents() {
        originalMdc = MDC.getCopyOfContextMap()
        MDC.clear()
        captured.context = context
        captured.start()
        logger.addAppender(captured)
        logger.warn("synthetic-observer-ready")
        assertThat(captured.list.single().formattedMessage).isEqualTo("synthetic-observer-ready")
        captured.list.clear()
    }

    @AfterEach
    fun restoreObservation() {
        logger.detachAppender(captured)
        captured.stop()
        context.stop()
        MDC.clear()
        originalMdc?.let(MDC::setContextMap)
    }

    @Test
    fun businessException_knownCodes_keepFixedMessageAndActualSeverity() {
        val cases =
            listOf(
                GlobalErrorCode.INVALID_INPUT_VALUE to Level.WARN,
                GlobalErrorCode.FORBIDDEN to Level.WARN,
                GlobalErrorCode.RESOURCE_CONFLICT to Level.WARN,
                NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED to Level.WARN,
                GlobalErrorCode.INTERNAL_SERVER_ERROR to Level.ERROR,
                NaraApiErrorCode.API_SERVER_ERROR to Level.ERROR,
            )
        for ((code, level) in cases) {
            captured.list.clear()
            val exception = MateException(code, PRIVATE_TEXT)
            exception.initCause(IllegalStateException(PRIVATE_TEXT))
            AppLog.businessException(logger, code.code, code.message, code.httpStatus.value(), exception)
            val event = captured.list.single()
            assertThat(event.level).isEqualTo(level)
            assertThat(event.argumentArray.take(3)).containsExactly(code.code, code.httpStatus.value(), code.message)
            assertSafe(event)
            assertThat(event.formattedMessage).contains("[Business Exception]", "exceptionSummary=", code.message)
        }
    }

    @Test
    fun unhandledException_messageAccessorsAreNotRead_andActualErrorEventHasNoThrowable() {
        val exception = MessageTrapException().apply { initCause(MessageTrapException()) }
        val summary = observe(exception)
        assertThat(summary).contains("exception=${MessageTrapException::class.java.name}", "cause[1]=")
        assertThat(captured.list.single().level).isEqualTo(Level.ERROR)
        assertThat(
            captured.list
                .single()
                .argumentArray
                .first(),
        ).isEqualTo("C006")
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 4, 5])
    fun unhandledException_causeDepth_hasRootInclusiveFourNodeLimit(nodes: Int) {
        val exceptions = (0 until nodes).map { framed("external.Node$it") }
        exceptions.zipWithNext().forEach { (first, next) -> first.initCause(next) }
        val summary = observe(exceptions.first())
        assertThat(summary).contains("external.Node0#run:7")
        if (nodes >= 2) assertThat(summary).contains("cause[1]=", "external.Node1#run:7")
        if (nodes >= 4) assertThat(summary).contains("cause[3]=", "external.Node3#run:7")
        assertThat(summary.contains("cause[4]=")).isFalse()
        assertThat(summary.contains("external.Node4")).isFalse()
        assertThat(summary.contains("causeLimitReached=true")).isEqualTo(nodes == 5)
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2])
    @Timeout(2)
    fun unhandledException_identityCycle_terminatesWithoutReadingMessage(nodes: Int) {
        val root = LinkedException()
        val second = if (nodes == 1) root else LinkedException()
        root.next = second
        second.next = root
        val summary = observe(root)
        assertThat(summary).contains("causeCycle=true")
        assertThat(summary.contains("cause[1]=")).isEqualTo(nodes == 2)
        assertThat(summary.contains("cause[2]=")).isFalse()
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3, 4])
    fun unhandledException_topFrames_retainsOnlyFirstThree(count: Int) {
        val exception = RuntimeException(PRIVATE_TEXT)
        exception.stackTrace = Array(count) { frame("external.Frame$it") }
        val summary = observe(exception)
        if (count == 0) assertThat(summary).contains("top=[]")
        if (count >= 1) assertThat(summary).contains("external.Frame0#run:7")
        if (count >= 3) assertThat(summary).contains("external.Frame2#run:7")
        assertThat(summary.contains("external.Frame3")).isFalse()
        assertThat(summary).contains("application=unavailable")
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 2, 3, 63, 64])
    fun unhandledException_applicationLocation_hasIndependentScanBoundary(index: Int) {
        val exception = RuntimeException(PRIVATE_TEXT)
        exception.stackTrace = Array(65) { frame("external.Frame$it") }
        exception.stackTrace = exception.stackTrace.also { it[index] = frame("kr.co.mate.synthetic.Origin", "accept", 181) }
        val summary = observe(exception)
        when (index) {
            0, 2 -> assertThat(summary).contains("application=top[$index]", "kr.co.mate.synthetic.Origin#accept:181")
            3, 63 -> assertThat(summary).contains("application=kr.co.mate.synthetic.Origin#accept:181")
            64 -> {
                assertThat(summary).contains("application=unavailable")
                assertThat(summary.contains("kr.co.mate.synthetic.Origin")).isFalse()
            }
        }
    }

    @Test
    fun unhandledException_identifierBoundaries_rejectWholeInvalidMetadata() {
        val cases =
            listOf(
                Triple("C".repeat(159), "m".repeat(79), "${"C".repeat(159)}#${"m".repeat(79)}:7"),
                Triple("C".repeat(160), "m".repeat(80), "${"C".repeat(160)}#${"m".repeat(80)}:7"),
                Triple("C".repeat(161), "run", "unavailable#run:7"),
                Triple("external.Safe", "m".repeat(81), "external.Safe#unavailable:7"),
                Triple("", "", "unavailable#unavailable:7"),
                Triple("bad\nclass", "bad\rmethod", "unavailable#unavailable:7"),
                Triple("한글", "메서드", "unavailable#unavailable:7"),
                Triple("a_B.C\$D9", "m_1\$", "a_B.C\$D9#m_1\$:7"),
            )
        for ((className, method, expected) in cases) {
            captured.list.clear()
            val summary = observe(framed(className, method))
            assertThat(summary).contains("top=[$expected]")
            assertThat(summary.any { it == '\n' || it == '\r' }).isFalse()
        }
    }

    @Test
    fun unhandledException_constructorAndLineNumbers_preserveSafeDiagnosticMeaning() {
        for ((method, line, expectedLine) in listOf(Triple("<init>", -2, -1), Triple("<clinit>", -1, -1), Triple("run", 0, 0))) {
            captured.list.clear()
            assertThat(observe(framed("external.Safe", method, line))).contains("external.Safe#$method:$expectedLine")
        }
    }

    @Test
    fun unhandledException_fileModuleAndLoader_areNotDiagnosticFields() {
        val exception = RuntimeException(PRIVATE_TEXT)
        exception.stackTrace =
            arrayOf(StackTraceElement(PRIVATE_TEXT, PRIVATE_TEXT, PRIVATE_TEXT, "kr.co.mate.synthetic.Source", "run", PRIVATE_TEXT, 181))
        assertThat(observe(exception)).contains("kr.co.mate.synthetic.Source#run:181", "application=top[0]")
    }

    @Test
    fun unhandledException_summaryLength_isBoundedAndSignalsActualTruncation() {
        val nodes =
            List(4) {
                RuntimeException(PRIVATE_TEXT).apply {
                    stackTrace =
                        Array(4) { index ->
                            frame(if (index == 3) "kr.co.mate." + "A".repeat(149) else "C".repeat(160), "m".repeat(80))
                        }
                }
            }
        nodes.zipWithNext().forEach { (first, next) -> first.initCause(next) }
        val summary = observe(nodes.first())
        assertThat(summary.length).isEqualTo(4096)
        assertThat(summary).endsWith(" summaryTruncated=true")
        captured.list.clear()
        val short = observe(framed("external.Short"))
        assertThat(short.length).isLessThan(4096)
        assertThat(short.contains("summaryTruncated")).isFalse()
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2, 3])
    fun unhandledException_suppressedTypes_areBoundedWithoutTraversingTheirMetadata(count: Int) {
        val root = framed("external.Root")
        val suppressed = listOf(SuppressedTrapA(), SuppressedTrapB(), SuppressedTrapC())
        suppressed.take(count).forEach(root::addSuppressed)
        val summary = observe(root)
        val types =
            when (count) {
                0 -> ""
                1 -> SuppressedTrapA::class.java.name
                else -> "${SuppressedTrapA::class.java.name},${SuppressedTrapB::class.java.name}"
            }
        assertThat(summary).contains("suppressedTypes=[$types] suppressedOmitted=${if (count == 3) 1 else 0}")
        assertThat(summary.contains(SuppressedTrapC::class.java.name)).isFalse()
    }

    @Test
    fun unhandledException_metadataAccessorFailure_keepsSafeFallback() {
        val summary = observe(MetadataTrapException())
        assertThat(summary).isEqualTo("exception=${MetadataTrapException::class.java.name} metadataUnavailable=true")
    }

    @Test
    fun unhandledException_mdcPresentAndAbsent_areCapturedWithoutMutation() {
        MDC.put("traceId", "synthetic-trace-181")
        MDC.put("syntheticOther", "retained")
        val before = MDC.getCopyOfContextMap()
        observe(framed("external.Mdc"))
        MDC.clear()
        assertThat(captured.list.single().mdcPropertyMap).isEqualTo(before)
        captured.list.clear()
        observe(framed("external.Mdc"))
        assertThat(captured.list.single().mdcPropertyMap).doesNotContainKey("traceId")
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty()
    }

    private fun observe(exception: Exception): String {
        val before = MDC.getCopyOfContextMap()
        AppLog.unhandledException(logger, "C006", exception)
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(before)
        val event = captured.list.single()
        assertThat(event.loggerName).isEqualTo("kr.co.mate.synthetic.AppLogTest")
        assertSafe(event)
        return event.argumentArray.last() as String
    }

    private fun assertSafe(event: ILoggingEvent) {
        assertThat(event.throwableProxy).isNull()
        assertThat(event.argumentArray.any { it is Throwable }).isFalse()
        assertThat(event.formattedMessage.contains(PRIVATE_TEXT)).isFalse()
        assertThat(event.argumentArray.filterIsInstance<String>().any { it.contains(PRIVATE_TEXT) }).isFalse()
    }

    private fun framed(
        className: String,
        method: String = "run",
        line: Int = 7,
    ): RuntimeException = RuntimeException(PRIVATE_TEXT).apply { stackTrace = arrayOf(frame(className, method, line)) }

    private fun frame(
        className: String,
        method: String = "run",
        line: Int = 7,
    ) = StackTraceElement(className, method, PRIVATE_TEXT, line)

    private open class MessageTrapException : RuntimeException() {
        override val message: String get() = error(PRIVATE_TEXT)

        override fun getLocalizedMessage(): String = error(PRIVATE_TEXT)

        override fun toString(): String = error(PRIVATE_TEXT)
    }

    private class LinkedException : MessageTrapException() {
        var next: Throwable? = null
        override val cause: Throwable? get() = next
    }

    private open class MetadataTrapException : MessageTrapException() {
        override fun getStackTrace(): Array<StackTraceElement> = error(PRIVATE_TEXT)

        override val cause: Throwable get() = error(PRIVATE_TEXT)
    }

    private class SuppressedTrapA : MetadataTrapException()

    private class SuppressedTrapB : MetadataTrapException()

    private class SuppressedTrapC : MetadataTrapException()

    companion object {
        private const val PRIVATE_TEXT = "mat181-synthetic-exception-private"
    }
}
