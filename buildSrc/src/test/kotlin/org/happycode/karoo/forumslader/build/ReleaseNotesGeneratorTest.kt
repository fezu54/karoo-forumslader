package org.happycode.karoo.forumslader.build

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class ReleaseNotesGeneratorTest : ShouldSpec({

    should("classify feat fix refactor and breaking commits as release triggering") {
        // given
        val releaseCommits = listOf(
            ReleaseCommit(subject = "feat: add speed sensor support"),
            ReleaseCommit(subject = "feat(telemetry): emit native Karoo speed (#168)"),
            ReleaseCommit(subject = "fix(ble): disable automatic MTU request (#156)"),
            ReleaseCommit(subject = "refactor(domain)!: simplify range estimator"),
            ReleaseCommit(subject = "chore: [BREAKING] drop legacy v4 parser"),
            ReleaseCommit(
                subject = "chore: update public api",
                body = "Some explanation\n\nBREAKING CHANGE: removed legacy stream"
            ),
            ReleaseCommit(
                subject = "chore: update public api",
                body = "BREAKING-CHANGE: renamed preference key"
            )
        )

        // when / then
        releaseCommits.forEach { commit ->
            ReleaseCommitClassifier.isReleaseTriggering(commit).shouldBeTrue()
        }
    }

    should("classify non release conventional commit types as non release triggering") {
        // given
        val nonReleaseCommits = listOf(
            ReleaseCommit(
                subject = "build(deps): bump io.mockk:mockk from 1.14.12 to 1.14.13 (#163)",
                body = "Bumps mockk from 1.14.12 to 1.14.13.\n\nSigned-off-by: dependabot[bot]"
            ),
            ReleaseCommit(subject = "ci: cache gradle dependencies"),
            ReleaseCommit(subject = "chore(agent): update guidelines (#155)"),
            ReleaseCommit(subject = "docs: document public extension streams"),
            ReleaseCommit(subject = "perf: cache gradient lookup table"),
            ReleaseCommit(subject = "style: format gradle build scripts"),
            ReleaseCommit(subject = "test: add parser edge case coverage"),
            ReleaseCommit(subject = "revert: undo temporary logging")
        )

        // when / then
        nonReleaseCommits.forEach { commit ->
            ReleaseCommitClassifier.isReleaseTriggering(commit).shouldBeFalse()
        }
    }

    should("include full body only for release triggering commits and list them before title only commits") {
        // given
        val commits = listOf(
            ReleaseCommit(
                subject = "build(deps): bump org.jetbrains.kotlin.plugin.compose from 2.4.21 to 2.5.0 (#162)",
                body = """
                    Bumps the android-and-kotlin group with 1 update.
                    <details>
                    <summary>Release notes</summary>
                    <ul><li>KT-87460 Flaky tests</li></ul>
                    </details>
                """.trimIndent()
            ),
            ReleaseCommit(
                subject = "feat(telemetry): emit native Karoo speed sensor data (#168)",
                body = "Hub-dynamo speed is more accurate under tree cover.\nGating emission behind an opt-in setting."
            ),
            ReleaseCommit(
                subject = "chore(agent): require why-only commit bodies (#157)",
                body = "Updated agent instructions."
            ),
            ReleaseCommit(
                subject = "fix(ble): disable automatic MTU request on connect (#156)",
                body = "Prevents connection drops on Karoo 3."
            ),
            ReleaseCommit(
                subject = "ci: optimize workflow caching",
                body = "Internal CI tweak."
            )
        )

        // when
        val notes = ReleaseNotesGenerator.generate(commits)

        // then
        notes shouldBe """
            ## What's new

            * **feat(telemetry): emit native Karoo speed sensor data (#168)**
              > Hub-dynamo speed is more accurate under tree cover.
              > Gating emission behind an opt-in setting.

            * **fix(ble): disable automatic MTU request on connect (#156)**
              > Prevents connection drops on Karoo 3.

            * **build(deps): bump org.jetbrains.kotlin.plugin.compose from 2.4.21 to 2.5.0 (#162)**
            * **chore(agent): require why-only commit bodies (#157)**
            * **ci: optimize workflow caching**

        """.trimIndent()
    }

    should("exclude skip ci commits case insensitively when generating release notes") {
        // given
        val commits = listOf(
            ReleaseCommit(subject = "chore: update coverage baseline [skip ci]"),
            ReleaseCommit(subject = "fix: minor tweak [SKIP CI]", body = "Should not appear"),
            ReleaseCommit(subject = "feat(ui): show battery health card", body = "Displays state of health.")
        )

        // when
        val notes = ReleaseNotesGenerator.generate(commits)

        // then
        ReleaseCommitClassifier.isSkipped(commits[0]).shouldBeTrue()
        ReleaseCommitClassifier.isSkipped(commits[1]).shouldBeTrue()
        ReleaseCommitClassifier.isSkipped(commits[2]).shouldBeFalse()
        notes shouldNotContain "coverage baseline"
        notes shouldNotContain "minor tweak"
        notes shouldContain "* **feat(ui): show battery health card**"
        notes shouldContain "  > Displays state of health."
    }

    should("format release commit without body and preserve paragraph breaks without trailing spaces") {
        // given
        val commits = listOf(
            ReleaseCommit(
                subject = "feat(range): improve climb prediction",
                body = "First paragraph.\n\nSecond paragraph."
            ),
            ReleaseCommit(
                subject = "fix(parser): guard empty FL6 frame",
                body = ""
            )
        )

        // when
        val notes = ReleaseNotesGenerator.generate(commits)

        // then
        notes shouldBe """
            ## What's new

            * **feat(range): improve climb prediction**
              > First paragraph.
              >
              > Second paragraph.

            * **fix(parser): guard empty FL6 frame**

        """.trimIndent()
    }

    should("parse delimited git log output into release commits") {
        // given
        val rawGitLog = """
            |||COMMIT|||feat(telemetry): emit native Karoo speed|||BODY|||Line 1
            Line 2

            |||COMMIT|||build(deps): bump mockk|||BODY|||
            |||COMMIT|||fix(ble): reconnect faster|||BODY|||  Handles timeout cleanly.
        """.trimIndent()

        // when
        val parsed = ReleaseNotesGenerator.parseGitLog(rawGitLog)

        // then
        parsed shouldBe listOf(
            ReleaseCommit(
                subject = "feat(telemetry): emit native Karoo speed",
                body = "Line 1\nLine 2"
            ),
            ReleaseCommit(
                subject = "build(deps): bump mockk",
                body = ""
            ),
            ReleaseCommit(
                subject = "fix(ble): reconnect faster",
                body = "Handles timeout cleanly."
            )
        )
    }

    should("build git log arguments for initial and tagged releases") {
        // given / when
        val nullTagArgs = ReleaseNotesGenerator.gitLogArgs(null)
        val blankTagArgs = ReleaseNotesGenerator.gitLogArgs("   ")
        val initialTagArgs = ReleaseNotesGenerator.gitLogArgs("v0.0.0")
        val existingTagArgs = ReleaseNotesGenerator.gitLogArgs("v3.12.0")

        // then
        val expectedInitial = listOf("git", "log", ReleaseNotesGenerator.GIT_LOG_PRETTY_FORMAT)
        nullTagArgs shouldBe expectedInitial
        blankTagArgs shouldBe expectedInitial
        initialTagArgs shouldBe expectedInitial
        existingTagArgs shouldBe listOf("git", "log", "v3.12.0..HEAD", ReleaseNotesGenerator.GIT_LOG_PRETTY_FORMAT)
    }

    should("produce store friendly manifest release notes when passed through ReleaseNotesFormatter") {
        // given
        val generatedMarkdown = ReleaseNotesGenerator.generate(
            listOf(
                ReleaseCommit(
                    subject = "build(deps): bump no.nordicsemi.android:dfu from 2.11.0 to 2.12.1 (#166)",
                    body = "Bumps no.nordicsemi.android:dfu from 2.11.0 to 2.12.1.\nSigned-off-by: dependabot[bot]"
                ),
                ReleaseCommit(
                    subject = "feat(telemetry): emit native Karoo speed sensor data (#168)",
                    body = "Hub-dynamo speed is more accurate than GPS under tree cover."
                )
            )
        )

        // when
        val storeNotes = ReleaseNotesFormatter.format(generatedMarkdown)

        // then
        storeNotes shouldBe """
            * feat(telemetry): emit native Karoo speed sensor data (#168)
              Hub-dynamo speed is more accurate than GPS under tree cover.
            * build(deps): bump no.nordicsemi.android:dfu from 2.11.0 to 2.12.1 (#166)
        """.trimIndent()
    }
})
