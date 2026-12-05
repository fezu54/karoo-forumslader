package org.happycode.karoo.forumslader.presentation

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File

class DataFieldSnapshotOutputConfigTest : ShouldSpec({

    should("direct snapshot output to build directory instead of docs when running regular unit tests") {
        // given
        val projectRoot = File(requireNotNull(System.getProperty("project.rootDir")) {
            "System property project.rootDir must be configured in testOptions"
        }).canonicalFile
        val docsSnapshotsDir = File(projectRoot, "docs/images/data-fields").canonicalFile
        val expectedBuildSnapshotsDir = File(projectRoot, "app/build/outputs/data-field-snapshots").canonicalFile

        // when
        val configuredDir = System.getProperty(DataFieldSnapshotGeneratorTest.SNAPSHOT_OUTPUT_DIR_PROPERTY)
        val resolvedDir = configuredDir?.let { File(it).canonicalFile }

        // then
        resolvedDir.shouldNotBeNull()
        resolvedDir shouldBe expectedBuildSnapshotsDir
        resolvedDir.toPath().startsWith(docsSnapshotsDir.toPath()).shouldBeFalse()
    }

    should("use configured snapshot output directory when snapshot output property is provided") {
        // given
        val configuredPath = "/tmp/custom-snapshots"
        val fallbackTempDir = File("/tmp/fallback")

        // when
        val resolvedDir = DataFieldSnapshotGeneratorTest.resolveSnapshotOutputDir(
            configuredDir = configuredPath,
            tempDir = fallbackTempDir
        )

        // then
        resolvedDir shouldBe File(configuredPath)
    }

    should("fall back to temporary directory when snapshot output property is missing or blank") {
        // given
        val fallbackTempDir = File("/tmp/fallback")

        // when
        val resolvedFromNull = DataFieldSnapshotGeneratorTest.resolveSnapshotOutputDir(
            configuredDir = null,
            tempDir = fallbackTempDir
        )
        val resolvedFromBlank = DataFieldSnapshotGeneratorTest.resolveSnapshotOutputDir(
            configuredDir = "   ",
            tempDir = fallbackTempDir
        )

        // then
        val expectedDir = File(fallbackTempDir, DataFieldSnapshotGeneratorTest.DEFAULT_SNAPSHOT_SUBDIR)
        resolvedFromNull shouldBe expectedDir
        resolvedFromBlank shouldBe expectedDir
    }
})
