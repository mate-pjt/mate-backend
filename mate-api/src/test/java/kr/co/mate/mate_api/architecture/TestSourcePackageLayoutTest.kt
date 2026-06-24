package kr.co.mate.mate_api.architecture

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.streams.asSequence

class TestSourcePackageLayoutTest {
    @Test
    @DisplayName("test source에는 legacy domain bid layer package가 존재하지 않는다")
    fun testSource_legacyDomainBidLayerPackages_doNotExist() {
        val forbiddenSegments =
            listOf(
                "domain/bid/controller",
                "domain/bid/dto",
                "domain/bid/repository",
                "domain/bid/scheduler",
                "domain/bid/service",
                "domain/bid/usecase",
            )
        val forbiddenPackages =
            listOf(
                "kr.co.mate.mate_api.domain.bid.controller",
                "kr.co.mate.mate_api.domain.bid.dto",
                "kr.co.mate.mate_api.domain.bid.repository",
                "kr.co.mate.mate_api.domain.bid.scheduler",
                "kr.co.mate.mate_api.domain.bid.service",
                "kr.co.mate.mate_api.domain.bid.usecase",
            )

        val violatingPaths =
            kotlinTestFiles().filter { file ->
                forbiddenSegments.any { segment ->
                    file.normalizedPath().contains(
                        segment,
                    )
                }
            }
        val violatingPackages =
            kotlinTestFiles().filter { file ->
                forbiddenPackages.any { packageName ->
                    file.packageDeclaration() ==
                        packageName
                }
            }

        assertThat(violatingPaths).isEmpty()
        assertThat(violatingPackages).isEmpty()
    }

    @Test
    @DisplayName("test source에는 legacy global client nara package가 존재하지 않는다")
    fun testSource_legacyGlobalClientNaraPackage_doesNotExist() {
        val violatingPaths =
            kotlinTestFiles()
                .filter { file -> file.normalizedPath().contains("global/client/nara") }
        val violatingPackages =
            kotlinTestFiles()
                .filter { file -> file.packageDeclaration().startsWith("kr.co.mate.mate_api.global.client.nara") }

        assertThat(violatingPaths).isEmpty()
        assertThat(violatingPackages).isEmpty()
    }

    @Test
    @DisplayName("domain/bid test source에는 entity 또는 vo package만 존재한다")
    fun domainBidTestSource_containsOnlyEntityOrVoPackages() {
        val domainBidRoot = testSourceRoot.resolve("kr/co/mate/mate_api/domain/bid")
        if (!domainBidRoot.exists()) {
            return
        }

        val violatingFiles =
            kotlinTestFiles(domainBidRoot)
                .filterNot { file ->
                    val path = file.normalizedPath()
                    path.contains("domain/bid/entity/") || path.contains("domain/bid/vo/")
                }
        val violatingPackages =
            kotlinTestFiles(domainBidRoot)
                .filterNot { file ->
                    val packageName = file.packageDeclaration()
                    packageName.startsWith("kr.co.mate.mate_api.domain.bid.entity") ||
                        packageName.startsWith("kr.co.mate.mate_api.domain.bid.vo")
                }

        assertThat(violatingFiles).isEmpty()
        assertThat(violatingPackages).isEmpty()
    }

    @Test
    @DisplayName("production/test source에는 legacy bid Money 참조가 존재하지 않는다")
    fun source_legacyBidMoneyReferences_doNotExist() {
        val forbiddenContents =
            listOf(
                "domain.bid.vo.Money",
                "domain.bid.vo.wons",
                "import kr.co.mate.mate_api.domain.bid.vo",
                "package kr.co.mate.mate_api.domain.bid.vo",
            )

        val violatingFiles =
            kotlinSourceFiles()
                .filterNot { file -> file.fileName.toString() == "TestSourcePackageLayoutTest.kt" }
                .filter { file -> forbiddenContents.any { forbidden -> file.readText().contains(forbidden) } }

        assertThat(violatingFiles).isEmpty()
    }

    @Test
    @DisplayName("production/test source에는 domain/bid/vo path가 존재하지 않는다")
    fun source_domainBidVoPath_doesNotExist() {
        val violatingFiles =
            kotlinSourceFiles()
                .filter { file -> file.normalizedPath().contains("domain/bid/vo") }
        val violatingDirectories =
            listOf(
                Path.of("src/main/java/kr/co/mate/mate_api/domain/bid/vo"),
                Path.of("src/test/java/kr/co/mate/mate_api/domain/bid/vo"),
            ).filter { path -> path.exists() }

        assertThat(violatingFiles).isEmpty()
        assertThat(violatingDirectories).isEmpty()
    }

    private fun kotlinTestFiles(root: Path = testSourceRoot): List<Path> = kotlinFiles(root)

    private fun kotlinSourceFiles(): List<Path> =
        listOf(
            Path.of("src/main/java"),
            Path.of("src/test/java"),
        ).flatMap { root -> kotlinFiles(root) }

    private fun kotlinFiles(root: Path): List<Path> {
        if (!root.exists()) {
            return emptyList()
        }

        return Files
            .walk(root)
            .use { stream ->
                stream
                    .asSequence()
                    .filter { path -> path.isRegularFile() }
                    .filter { path -> path.toString().endsWith(".kt") }
                    .toList()
            }
    }

    private fun Path.packageDeclaration(): String =
        readText()
            .lineSequence()
            .firstOrNull { line -> line.trim().startsWith("package ") }
            ?.trim()
            ?.removePrefix("package ")
            .orEmpty()

    private fun Path.normalizedPath(): String = toString().replace('\\', '/')

    private companion object {
        private val testSourceRoot = Path.of("src/test/java")
    }
}
