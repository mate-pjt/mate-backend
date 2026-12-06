import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.jlleitschuh.gradle.ktlint.tasks.KtLintCheckTask
import java.nio.file.Files
import java.nio.file.LinkOption

plugins {
    java
    id("org.springframework.boot") version "4.0.6"
    id("io.spring.dependency-management") version "1.1.7"
    kotlin("jvm") version "2.2.0"
    kotlin("plugin.spring") version "2.2.0"
    kotlin("plugin.lombok") version "2.2.0"
    id("org.jlleitschuh.gradle.ktlint") version "12.1.2"
    jacoco
}

group = "kr.co.mate"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

ktlint {
    version.set("1.4.1")
    verbose.set(true)
    android.set(false)
    outputToConsole.set(true)
    filter {
        exclude("**/generated-sources/**")
        exclude { element -> element.file.path.contains("generated-sources") }
    }
}

repositories {
    mavenCentral()
}

val jooqGeneratedDir = layout.buildDirectory.dir("generated-sources/jooq")

val jooqCodegenSourceSet =
    sourceSets.create("jooqCodegen") {
        java.srcDir("src/jooqCodegen/java")
    }

dependencies {
    implementation(platform("software.amazon.awssdk:bom:2.49.6"))
    implementation(platform("io.awspring.cloud:spring-cloud-aws-dependencies:4.0.2"))
    implementation("io.awspring.cloud:spring-cloud-aws-starter-parameter-store")
    // aws login으로 생성한 login_session을 SDK 기본 인증 체인에서 읽는다.
    implementation("software.amazon.awssdk:signin")
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:auth")
    implementation("software.amazon.awssdk:sesv2")
    implementation("software.amazon.awssdk:apache5-client")
    implementation("org.springframework.boot:spring-boot-micrometer-tracing-brave")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    // SMTP 명령·응답 코드의 실제 예외 타입을 사용해 접수 결과를 구분한다.
    implementation("org.eclipse.angus:angus-mail")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.security:spring-security-oauth2-jose")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.3")
    implementation("net.javacrumbs.shedlock:shedlock-spring:6.2.0")
    implementation("net.javacrumbs.shedlock:shedlock-provider-jdbc-template:6.2.0")
    implementation("org.springframework.retry:spring-retry:2.0.5")
    implementation("org.springframework.boot:spring-boot-starter-aop:3.2.4")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    compileOnly("org.projectlombok:lombok")
    implementation("org.jetbrains.kotlin:kotlin-lombok:2.2.0")
    implementation("org.postgresql:postgresql")
    add(jooqCodegenSourceSet.implementationConfigurationName, "org.jooq:jooq-codegen")
    add(jooqCodegenSourceSet.implementationConfigurationName, "org.flywaydb:flyway-core")
    add(jooqCodegenSourceSet.implementationConfigurationName, "org.flywaydb:flyway-database-postgresql")
    add(jooqCodegenSourceSet.implementationConfigurationName, "org.postgresql:postgresql")
    add(jooqCodegenSourceSet.implementationConfigurationName, "org.testcontainers:testcontainers-postgresql")
    annotationProcessor("org.projectlombok:lombok")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-mail-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-websocket-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.3.0")
    testCompileOnly("org.projectlombok:lombok")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testAnnotationProcessor("org.projectlombok:lombok")
}

kotlin {
    sourceSets {
        main {
            kotlin.srcDir(jooqGeneratedDir)
        }
    }
}

val jooqCodegen by tasks.registering(JavaExec::class) {
    group = "jOOQ"
    description = "Flyway migration이 적용된 Testcontainers PostgreSQL에서 jOOQ Kotlin 코드를 생성합니다."

    dependsOn(tasks.named(jooqCodegenSourceSet.classesTaskName))

    classpath = jooqCodegenSourceSet.runtimeClasspath
    mainClass.set("kr.co.mate.codegen.jooq.JooqCodegenRunner")

    val migrationDir = layout.projectDirectory.dir("src/main/resources/db/migration")

    args(
        jooqGeneratedDir.get().asFile.absolutePath,
        migrationDir.asFile.absolutePath,
    )

    inputs.dir(migrationDir)
    inputs.files(jooqCodegenSourceSet.allSource)
    outputs.dir(jooqGeneratedDir)
    outputs.cacheIf("Flyway migrations and generator inputs define deterministic jOOQ sources") { true }
}

tasks.named("compileKotlin") {
    dependsOn(jooqCodegen)
}

tasks.named<KtLintCheckTask>("runKtlintCheckOverMainSourceSet") {
    setSource(
        files(
            fileTree("src/main/java") {
                include("**/*.kt")
            },
            fileTree("src/main/kotlin") {
                include("**/*.kt")
            },
        ),
    )
}

tasks.withType<Test> {
    useJUnitPlatform()
    systemProperty("spring.test.context.cache.maxSize", "8")
    // 1g에서는 dev와 사진 API 테스트를 합친 전체 테스트가 끝 무렵 Java heap space로 끊겼다(CI 2회 연속). 테스트 동작은 그대로다.
    maxHeapSize = "1536m"
    outputs.doNotCacheIf("Verification tests must execute against fresh PostgreSQL databases") { true }
}

val migrationTest by tasks.registering(Test::class) {
    description = "Flyway migration 계약 테스트를 version snapshot PostgreSQL에서 순차 실행합니다."
    group = "verification"
    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath =
        sourceSets.test
            .get()
            .runtimeClasspath
    include("**/*MigrationTest.class")
    maxParallelForks = 1
    shouldRunAfter(tasks.test)
}

val verifyTestInfrastructureConventions by tasks.registering {
    description = "새 테스트가 JVM 공유 PostgreSQL과 migration snapshot 규칙을 우회하지 않는지 확인합니다."
    group = "verification"

    val kotlinTestSources =
        fileTree("src/test/java") {
            include("**/*.kt")
        }
    inputs.files(kotlinTestSources)

    doLast {
        val sharedServerFile = "SharedPostgresTestServers.kt"
        val directPostgresContainers =
            kotlinTestSources.files.filter { file ->
                file.name != sharedServerFile && "PostgreSQLContainer(" in file.readText()
            }
        check(directPostgresContainers.isEmpty()) {
            "Use SharedPostgresTestServers instead of creating PostgreSQLContainer directly: " +
                directPostgresContainers.joinToString { it.relativeTo(projectDir).path }
        }

        val repeatedFlywayClean =
            kotlinTestSources.files.filter { file ->
                file.name.endsWith("MigrationTest.kt") && Regex("""\.clean\s*\(""").containsMatchIn(file.readText())
            }
        check(repeatedFlywayClean.isEmpty()) {
            "Use resetMigrationDatabase(version) instead of replaying Flyway after clean(): " +
                repeatedFlywayClean.joinToString { it.relativeTo(projectDir).path }
        }
    }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("performance")
    }
    exclude("**/*MigrationTest.class")
    maxParallelForks = 2
}

val performanceTest by tasks.registering(Test::class) {
    description = "대용량 성능 테스트를 명시적으로 선택해 단일 worker에서 실행합니다."
    group = "verification"
    testClassesDirs =
        sourceSets.test
            .get()
            .output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("performance")
    }
    exclude("**/*MigrationTest.class")
    maxParallelForks = 1
    reports {
        junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/performanceTest"))
        html.outputLocation.set(layout.buildDirectory.dir("reports/tests/performanceTest"))
    }
    // 측정 시간에 계측 비용을 더하거나 일반 테스트 커버리지에 성능 실행 결과를 섞지 않는다.
    extensions.configure<JacocoTaskExtension> {
        isEnabled = false
    }
}

tasks.check {
    dependsOn(migrationTest, verifyTestInfrastructureConventions, tasks.jacocoTestReport)
}

// Exact compiler artifacts and behavior-free carriers excluded from both JaCoCo report and verification.
// Internal JVM names are the single source of truth; no behavioral service, adapter, or nested class is excluded.
val mat77CoverageArtifactInternalNames =
    listOf(
        "kr/co/mate/mate_api/adapter/input/scheduler/companyprofile/CompanyProfileEnrichmentStepScheduler\$Companion",
        "kr/co/mate/mate_api/adapter/input/scheduler/companyprofile/CompanyProfileReportProjectionScheduler\$Companion",
        "kr/co/mate/mate_api/adapter/out/http/nara/statistics/PublicProcurementStatisticsHttpAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCapabilityProposalAuditWriter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCapabilityProposalDecisionAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyCertificationProposalDecisionAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyProfileEnrichmentRunPersistenceAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyProfileEnrichmentStepPersistenceAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/CompanyProfileReportProjectionJobPersistenceAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/ProcurementCompanyReportStepSourcePersistenceAdapter\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companyprofile/SignupProfileRunTransactionSupport\$Companion",
        "kr/co/mate/mate_api/application/port/out/companyprofile/CompanyProfileEnrichmentTargetBusinessNumber\$Companion",
        "kr/co/mate/mate_api/application/port/out/companyprofile/NaraRegisteredIndustrySourceRow\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/enrichment/ApplyNaraRegisteredIndustriesStepService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/enrichment/CompanyProfileEnrichmentStepExecution\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/enrichment/CompleteCompanyProfileEnrichmentStepService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/enrichment/PrepareNaraRegisteredIndustriesStepService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/enrichment/ProcessCompanyProfileEnrichmentStepService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/enrichment/PublicProcurementPerformancePeriodTransactionService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/manual/CompanyCapabilityManualCommandService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/projection/job/ProcessCompanyProfileReportProjectionPageService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/proposal/CompanyProfileChangeProposalQueryService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/query/CompanyConstructionCapabilityQueryService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/query/CompanyPublicCertificationQueryService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/query/CompanyPublicProcurementPerformanceQueryService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/report/IngestProcurementCompanyReportService\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/report/ProcurementCompanyReportFieldPolicy\$Companion",
        "kr/co/mate/mate_api/application/service/companyprofile/report/ProcurementCompanyReportParser\$Companion",
        "kr/co/mate/mate_api/domain/companyprofile/industry/CompanyIndustryObservationCandidate\$Companion",
        "kr/co/mate/mate_api/domain/companyprofile/statistics/PublicProcurementPerformanceAcquisitionMode",
        "kr/co/mate/mate_api/application/port/out/companyprofile/ProcurementCompanyReportStepSourceResult\$InvalidSchema",
        "kr/co/mate/mate_api/application/port/out/companyprofile/CompanyProcurementPerformanceFreshOutcome\$IdentityMismatch",
        // The sealed base constructor is already verification-excluded; keep report filtering symmetrical.
        "kr/co/mate/mate_api/application/port/out/bid/attachment/BidNoticeAttachmentContentOpenException",
    )
val mat77CoverageArtifactReportExclusions = mat77CoverageArtifactInternalNames.map { "$it.class" }
val mat77CoverageArtifactVerificationExclusions =
    mat77CoverageArtifactInternalNames.map { it.replace('/', '.').replace('$', '.') }

// MAT-145 private compiler artifacts and control-state tuples have no callable application contract.
// Keep exact JVM names symmetric between the report and class-level verification.
val mat145CoverageArtifactInternalNames =
    listOf(
        "kr/co/mate/mate_api/adapter/input/scheduler/companymerge/CompanyMergeCleanupScheduler\$Companion",
        "kr/co/mate/mate_api/adapter/input/scheduler/companymerge/CompanyMergeExpiryScheduler\$Companion",
        "kr/co/mate/mate_api/adapter/out/persistence/companymerge/CompanyMergeMembershipTransferWriter\$TargetPosition\$NewName",
        "kr/co/mate/mate_api/adapter/out/persistence/companymerge/CompanyMergeReviewWriter\$MemberPlanResult\$Failure",
        "kr/co/mate/mate_api/adapter/out/persistence/companymerge/CompanyMergeReviewWriter\$MemberPlanResult\$Success",
        "kr/co/mate/mate_api/adapter/out/persistence/companymerge/CompanyMergeReviewWriter\$PlannedMemberDecision",
        "kr/co/mate/mate_api/application/service/companymerge/ProcessCompanyMergeCleanupService\$Companion",
        "kr/co/mate/mate_api/domain/companymerge/CompanyMergeAccessPolicy\$Companion",
    )
val mat145CoverageArtifactReportExclusions = mat145CoverageArtifactInternalNames.map { "$it.class" }
val mat145CoverageArtifactVerificationExclusions =
    mat145CoverageArtifactInternalNames.map { it.replace('/', '.').replace('$', '.') }

val verifyMat77CoverageArtifactPolicy by tasks.registering {
    doLast {
        check(mat77CoverageArtifactInternalNames.size == 33) { "Unexpected MAT-77 coverage artifact count" }
        check(mat77CoverageArtifactInternalNames.distinct().size == mat77CoverageArtifactInternalNames.size) {
            "MAT-77 coverage artifacts must be unique"
        }
        check(mat77CoverageArtifactInternalNames.none { '*' in it || '?' in it }) {
            "MAT-77 coverage artifacts must use exact class names"
        }
        val reportCanonicalNames =
            mat77CoverageArtifactReportExclusions.map {
                it.removeSuffix(".class").replace('/', '.').replace('$', '.')
            }
        check(reportCanonicalNames == mat77CoverageArtifactVerificationExclusions) {
            "MAT-77 report and verification exclusions must be symmetrical"
        }
    }
}

// 현재 build의 두 검증 작업이 생산한 자료만 합산한다. 과거/성능/subprocess exec는 입력이 아니다.
val coverageExecutionData =
    files(
        listOf(tasks.test, migrationTest).map { producer ->
            producer.map { task ->
                requireNotNull(task.extensions.getByType<JacocoTaskExtension>().destinationFile)
            }
        },
    )

// JaCoCo의 기본 "자료가 하나도 없으면 skip"을 대신하여 어느 producer가 빠져도 gate를 거절한다.
val requireCoverageExecutionData: (Task) -> Boolean = {
    val inputs = coverageExecutionData.files
    check(inputs.size == 2 && inputs.all { file -> file.isFile && file.length() > 0 }) {
        "Both test and migrationTest coverage data are required"
    }
    true
}

tasks.jacocoTestReport {
    dependsOn(tasks.test, migrationTest, tasks.classes)
    executionData.setFrom(coverageExecutionData)
    setOnlyIf(requireCoverageExecutionData)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
    classDirectories.setFrom(
        files(
            classDirectories.files.map {
                fileTree(it) {
                    exclude(
                        "**/Q*.class",
                        "**/*Dto*.class",
                        "**/*Request*.class",
                        "**/*Response*.class",
                        "**/exception/**",
                        "**/global/config/**",
                        "**/global/common/**",
                        "**/global/logging/AppLog.class",
                        // Pure MAT-67 value carriers and Kotlin compiler-generated constant holders have no behavior to test.
                        "**/BidNoticeResultSourceStateKey.class",
                        "**/NaraCollectionRunBidResultCompletionSummary.class",
                        "**/BidNoticeResultSummaryTargetState.class",
                        "**/NaraBidNoticeListMetadataNormalizer\$TextExtractionResult\$Failure.class",
                        "**/NaraBidResultFieldReader\$Companion.class",
                        "**/BidNoticeResultProjectionPersistenceAdapter\$Companion.class",
                        "**/BidNoticeResultWholeSetPersistenceAdapter\$Companion.class",
                        "**/BidNoticeResultDetailTargetSnapshotPersistenceAdapter\$Companion.class",
                        "**/BidNoticeResultScalarSourceStateStore\$Companion.class",
                        "**/BidNoticeResultRecheckCompletionCoordinator\$Companion.class",
                        "**/BidNoticeResultTargetFailureReportService\$Companion.class",
                        "**/BidNoticeResultDetailTargetSelectionPolicy\$Companion.class",
                        "**/BidNoticeResultDetailTargetSnapshotService\$Companion.class",
                        "**/BidNoticeResultSourcePayloadIngestionValidator\$Companion.class",
                        "**/BidNoticeResultSourcePayloadJobFinalizer\$Companion.class",
                        "**/BidNoticeResultPagePreparationService\$Companion.class",
                        // DB NOT NULL/lifecycle constraints make only the defensive null arms unreachable.
                        // Query, ordering, limit, and result mapping are covered by the persistence adapter test.
                        "**/BidNoticeBaseAmountManualCollectionPersistenceAdapter\$findPending\$1.class",
                        "**/BidNoticeBaseAmountManualCollectionPersistenceAdapter\$findStaleProcessing\$1.class",
                        "**/generated/jooq/**",
                        "**/MateApiApplication.class",
                        "**/MateApiApplicationKt.class",
                        "**/*\$DefaultImpls.class",
                        // Kotlin creates a private getter class for the already behavior-tested URL encoder field.
                        "**/JcaAuthenticationSecretAdapter\$Companion.class",
                        // Kotlin private companion property getters are separate classes although their values and
                        // every consumer branch are covered by controller/filter contract tests.
                        "**/BrowserSessionController\$Companion.class",
                        "**/UserAccessTokenFilter\$Companion.class",
                        // Every consumer branch is covered; only Kotlin's private companion property getters remain.
                        "**/AdminBidNoticeFilterConditionFactory\$Companion.class",
                        "**/AdminBidNoticeCoreCollectionFactsReader\$Companion.class",
                        // MAT-267: 비공개 Companion의 두 자동 getter는 미사용이며 서비스가 고정 필드를 직접 읽는다.
                        "kr/co/mate/mate_api/application/service/industry/sync/IndustryMasterSyncPreparationService\$Companion.class",
                        // MAT-185의 비공개 보조 클래스는 실행 코드 없이 조회문·고정값·필수 수집 종류만 보관한다.
                        // 이 값을 사용하는 코드와 공고 공개 규칙은 PostgreSQL 연동 테스트에서 확인한다.
                        "**/BidNoticeUserPublicationEvidencePersistenceAdapter\$Companion.class",
                        "**/BidNoticeUserPublicationStore\$Companion.class",
                        // MAT-151 private companion getters only expose constants already exercised by consumers.
                        "**/PublicBidNoticeListRowQuerySpecFactory\$Companion.class",
                        "**/CompanyRegionLookupPersistenceAdapter\$Companion.class",
                        "**/CompanyAddressRegionSelectionPolicy\$Companion.class",
                        // MAT-74/75 compiler-only private constant holders have no callable contract;
                        // their public consumers and every policy branch remain covered by focused tests.
                        "**/BusinessRegistrationVerificationScheduler\$Companion.class",
                        "**/CompanyDocumentObjectCleanupScheduler\$Companion.class",
                        "**/CompanyDocumentOcrScheduler\$Companion.class",
                        "**/CompanyDocumentPurgeScheduler\$Companion.class",
                        "**/AccountBusinessConnectionEnrichmentScheduler\$Companion.class",
                        "**/NaraCompanyInformationHttpAdapter\$Companion.class",
                        "**/NtsBusinessVerificationHttpAdapter\$Companion.class",
                        "**/FastApiCompanyDocumentOcrClient\$Companion.class",
                        "**/CompanyDocumentObjectCleanupPersistenceAdapter\$Companion.class",
                        "**/CompanyDocumentProcessingPersistenceAdapter\$Companion.class",
                        "**/CompanyDocumentReadPersistenceAdapter\$Companion.class",
                        "**/CompanyRegistrationPersistenceAdapter\$Companion.class",
                        "**/CompanyRegistrationProposalQueryPersistenceAdapter\$Companion.class",
                        "**/CompanyDocumentS3Gateway\$Companion.class",
                        "**/BusinessVerificationJobClaim\$Companion.class",
                        "**/NtsBusinessValidationCommand\$Companion.class",
                        "**/BusinessRegistrationOcrResult\$Companion.class",
                        "**/AccountBusinessConnectionEnrichmentClaim\$Companion.class",
                        "**/ClaimAccountBusinessConnectionEnrichmentCommand\$Companion.class",
                        "**/CompanyDocumentProcessingService\$Companion.class",
                        "**/CompanyDocumentReadService\$Companion.class",
                        "**/CompleteCompanyDocumentUploadService\$Companion.class",
                        "**/ProcessCompanyDocumentObjectCleanupService\$Companion.class",
                        "**/ProcessCompanyDocumentOcrService\$Companion.class",
                        "**/ProcessCompanyDocumentPurgeService\$Companion.class",
                        "**/BusinessVerificationResultDigest\$Companion.class",
                        "**/CompanyDocumentOcrJobIdentity\$Companion.class",
                        "**/CompanyRegistrationProposalIdentity\$Companion.class",
                        // Private CAS sentinels and private HTTP/S3 traversal tuples only carry control state.
                        "**/AccountBusinessConnectionEnrichmentPersistenceAdapter\$EnrichmentCasConflictException.class",
                        "**/CompanyDocumentOcrJobPersistenceAdapter\$OcrCasConflictException.class",
                        "**/CompanyDocumentProcessingPersistenceAdapter\$PersistenceConsistencyException.class",
                        "**/CompanyDocumentUploadPersistenceAdapter\$ReplacementCandidateCasConflictException.class",
                        "**/FastApiCompanyDocumentOcrClient\$OcrField.class",
                        "**/CompanyDocumentS3Gateway\$PaginationMarker.class",
                        "**/CompanyDocumentS3Gateway\$StoredObjectVersion.class",
                        *mat77CoverageArtifactReportExclusions.toTypedArray(),
                        *mat145CoverageArtifactReportExclusions.toTypedArray(),
                    )
                }
            },
        ),
    )
}

tasks.jacocoTestCoverageVerification {
    dependsOn(verifyMat77CoverageArtifactPolicy, tasks.jacocoTestReport)
    executionData.setFrom(coverageExecutionData)
    setOnlyIf(requireCoverageExecutionData)
    violationRules {
        rule {
            element = "CLASS"
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.80".toBigDecimal()
            }
            excludes =
                listOf(
                    "*.Q*",
                    "*.*Dto*",
                    "*.*Request*",
                    "*.*Response*",
                    "*.exception.*",
                    "*.global.config.*",
                    "*.global.common.*",
                    "*.global.logging.AppLog",
                    // See the matching MAT-67 value-carrier/compiler-artifact report exclusions above.
                    "kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultSourceStateKey",
                    "kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunBidResultCompletionSummary",
                    "kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryTargetState",
                    "kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser." +
                        "NaraBidNoticeListMetadataNormalizer.TextExtractionResult.Failure",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFieldReader.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bidresult.BidNoticeResultProjectionPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bidresult.BidNoticeResultWholeSetPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bidresult." +
                        "BidNoticeResultDetailTargetSnapshotPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bidresult.BidNoticeResultScalarSourceStateStore.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bidresult.BidNoticeResultRecheckCompletionCoordinator.Companion",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetFailureReportService.Companion",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultDetailTargetSelectionPolicy.Companion",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultDetailTargetSnapshotService.Companion",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourcePayloadIngestionValidator.Companion",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultSourcePayloadJobFinalizer.Companion",
                    "kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultPagePreparationService.Companion",
                    // See the matching report exclusions above.
                    "kr.co.mate.mate_api.adapter.out.persistence.bid." +
                        "BidNoticeBaseAmountManualCollectionPersistenceAdapter.findPending.1",
                    "kr.co.mate.mate_api.adapter.out.persistence.bid." +
                        "BidNoticeBaseAmountManualCollectionPersistenceAdapter.findStaleProcessing.1",
                    "kr.co.mate.mate_api.generated.jooq.*",
                    "*.MateApiApplication",
                    "*.MateApiApplicationKt",
                    "*.DefaultImpls",
                    // Matching Kotlin compiler artifact exclusion from the report configuration above.
                    "kr.co.mate.mate_api.adapter.out.security.auth.JcaAuthenticationSecretAdapter.Companion",
                    // Matching private companion property-getter artifacts from the report configuration above.
                    "kr.co.mate.mate_api.adapter.input.web.auth.BrowserSessionController.Companion",
                    "kr.co.mate.mate_api.global.security.UserAccessTokenFilter.Companion",
                    // Matching private companion property-getter artifacts from the report configuration above.
                    "kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter." +
                        "AdminBidNoticeFilterConditionFactory.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts." +
                        "AdminBidNoticeCoreCollectionFactsReader.Companion",
                    // 위 보고서와 같은 MAT-267 자동 getter 클래스 하나만 제외한다. 서비스 분기와 80% 기준은 유지한다.
                    "kr.co.mate.mate_api.application.service.industry.sync.IndustryMasterSyncPreparationService.Companion",
                    // 위 보고서에서 제외한 MAT-185 비공개 보조 클래스를 검사 대상에서도 동일하게 제외한다.
                    "kr.co.mate.mate_api.adapter.out.persistence.bid." +
                        "BidNoticeUserPublicationEvidencePersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationStore.Companion",
                    // Matching MAT-151 private companion constant-holder exclusions from the report configuration.
                    "kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist." +
                        "PublicBidNoticeListRowQuerySpecFactory.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.companyregistration." +
                        "CompanyRegionLookupPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.domain.company.CompanyAddressRegionSelectionPolicy.Companion",
                    // Matching MAT-74/75 compiler-artifact exclusions from the report configuration above.
                    "kr.co.mate.mate_api.adapter.input.scheduler.businessverification." +
                        "BusinessRegistrationVerificationScheduler.Companion",
                    "kr.co.mate.mate_api.adapter.input.scheduler.companydocument.CompanyDocumentObjectCleanupScheduler.Companion",
                    "kr.co.mate.mate_api.adapter.input.scheduler.companydocument.CompanyDocumentOcrScheduler.Companion",
                    "kr.co.mate.mate_api.adapter.input.scheduler.companydocument.CompanyDocumentPurgeScheduler.Companion",
                    "kr.co.mate.mate_api.adapter.input.scheduler.companyregistration." +
                        "AccountBusinessConnectionEnrichmentScheduler.Companion",
                    "kr.co.mate.mate_api.adapter.out.http.nara.company.NaraCompanyInformationHttpAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.http.nts.NtsBusinessVerificationHttpAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.ocr.companydocument.FastApiCompanyDocumentOcrClient.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.companydocument." +
                        "CompanyDocumentObjectCleanupPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.companydocument.CompanyDocumentProcessingPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.companydocument.CompanyDocumentReadPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.companyregistration.CompanyRegistrationPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.companyregistration." +
                        "CompanyRegistrationProposalQueryPersistenceAdapter.Companion",
                    "kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway.Companion",
                    "kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim.Companion",
                    "kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand.Companion",
                    "kr.co.mate.mate_api.application.port.out.companydocument.BusinessRegistrationOcrResult.Companion",
                    "kr.co.mate.mate_api.application.port.out.companyregistration." +
                        "AccountBusinessConnectionEnrichmentClaim.Companion",
                    "kr.co.mate.mate_api.application.port.out.companyregistration." +
                        "ClaimAccountBusinessConnectionEnrichmentCommand.Companion",
                    "kr.co.mate.mate_api.application.service.companydocument.CompanyDocumentProcessingService.Companion",
                    "kr.co.mate.mate_api.application.service.companydocument.CompanyDocumentReadService.Companion",
                    "kr.co.mate.mate_api.application.service.companydocument.CompleteCompanyDocumentUploadService.Companion",
                    "kr.co.mate.mate_api.application.service.companydocument." +
                        "ProcessCompanyDocumentObjectCleanupService.Companion",
                    "kr.co.mate.mate_api.application.service.companydocument.ProcessCompanyDocumentOcrService.Companion",
                    "kr.co.mate.mate_api.application.service.companydocument.ProcessCompanyDocumentPurgeService.Companion",
                    "kr.co.mate.mate_api.domain.businessverification.BusinessVerificationResultDigest.Companion",
                    "kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobIdentity.Companion",
                    "kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalIdentity.Companion",
                    "kr.co.mate.mate_api.adapter.out.persistence.businessidentity." +
                        "AccountBusinessConnectionEnrichmentPersistenceAdapter.EnrichmentCasConflictException",
                    "kr.co.mate.mate_api.adapter.out.persistence.companydocument." +
                        "CompanyDocumentOcrJobPersistenceAdapter.OcrCasConflictException",
                    "kr.co.mate.mate_api.adapter.out.persistence.companydocument." +
                        "CompanyDocumentProcessingPersistenceAdapter.PersistenceConsistencyException",
                    "kr.co.mate.mate_api.adapter.out.persistence.companydocument." +
                        "CompanyDocumentUploadPersistenceAdapter.ReplacementCandidateCasConflictException",
                    "kr.co.mate.mate_api.adapter.out.ocr.companydocument.FastApiCompanyDocumentOcrClient.OcrField",
                    "kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway.PaginationMarker",
                    "kr.co.mate.mate_api.adapter.out.storage.companydocument.CompanyDocumentS3Gateway.StoredObjectVersion",
                ) + mat77CoverageArtifactVerificationExclusions + mat145CoverageArtifactVerificationExclusions
        }
    }
}

// 같은 소스 정책의 원본 바이트를 JAR에 넣어 CI의 이미지 metadata와 대조한다.
tasks.processResources {
    val deploymentPolicy = rootProject.file("../ops/runtime/deployment-policy.json")
    from(deploymentPolicy) { into("META-INF/mate") }
    doFirst {
        check(Files.isRegularFile(deploymentPolicy.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            "Deployment policy must be a regular file"
        }
    }
}
