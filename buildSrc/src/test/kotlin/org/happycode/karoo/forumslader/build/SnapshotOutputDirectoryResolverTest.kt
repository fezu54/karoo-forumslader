package org.happycode.karoo.forumslader.build

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import java.io.File

class SnapshotOutputDirectoryResolverTest : ShouldSpec({

    val rootDir = File("/repo")
    val buildDir = File("/repo/app/build")

    should("resolve build outputs directory when running regular unit test tasks") {
        // given
        val taskNames = listOf(":buildSrc:test", ":app:checkCoverageBaseline")

        // when
        val isGenerating = SnapshotOutputDirectoryResolver.isGeneratingFieldScreenshots(taskNames)
        val outputDir = SnapshotOutputDirectoryResolver.resolve(
            taskNames = taskNames,
            rootDir = rootDir,
            buildDir = buildDir
        )

        // then
        isGenerating.shouldBeFalse()
        outputDir shouldBe File(buildDir, "outputs/data-field-snapshots")
    }

    should("resolve docs data fields directory when running unqualified generateFieldScreenshots task") {
        // given
        val taskNames = listOf("generateFieldScreenshots")

        // when
        val isGenerating = SnapshotOutputDirectoryResolver.isGeneratingFieldScreenshots(taskNames)
        val outputDir = SnapshotOutputDirectoryResolver.resolve(
            taskNames = taskNames,
            rootDir = rootDir,
            buildDir = buildDir
        )

        // then
        isGenerating.shouldBeTrue()
        outputDir shouldBe File(rootDir, "docs/images/data-fields")
    }

    should("resolve docs data fields directory when running qualified app generateFieldScreenshots task") {
        // given
        val taskNames = listOf(":app:generateFieldScreenshots")

        // when
        val isGenerating = SnapshotOutputDirectoryResolver.isGeneratingFieldScreenshots(taskNames)
        val outputDir = SnapshotOutputDirectoryResolver.resolve(
            taskNames = taskNames,
            rootDir = rootDir,
            buildDir = buildDir
        )

        // then
        isGenerating.shouldBeTrue()
        outputDir shouldBe File(rootDir, "docs/images/data-fields")
    }

    should("resolve build outputs directory when task name only shares a suffix with generateFieldScreenshots") {
        // given
        val taskNames = listOf("verifygenerateFieldScreenshots")

        // when
        val isGenerating = SnapshotOutputDirectoryResolver.isGeneratingFieldScreenshots(taskNames)
        val outputDir = SnapshotOutputDirectoryResolver.resolve(
            taskNames = taskNames,
            rootDir = rootDir,
            buildDir = buildDir
        )

        // then
        isGenerating.shouldBeFalse()
        outputDir shouldBe File(buildDir, "outputs/data-field-snapshots")
    }
})
