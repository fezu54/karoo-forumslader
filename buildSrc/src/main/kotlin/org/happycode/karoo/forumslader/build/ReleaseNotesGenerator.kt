package org.happycode.karoo.forumslader.build

data class ReleaseCommit(
    val subject: String,
    val body: String = ""
)

object ReleaseCommitClassifier {
    private val RELEASE_SUBJECT_REGEX = Regex("""^(feat|fix|refactor)(\(.*\))?!?:""")
    private val BREAKING_BODY_REGEX = Regex("""^BREAKING[- ]CHANGE:""", RegexOption.MULTILINE)
    private const val BREAKING_SUBJECT_MARKER = "[BREAKING]"
    private const val SKIP_CI_MARKER = "skip ci"

    fun isReleaseTriggering(commit: ReleaseCommit): Boolean {
        val trimmedSubject = commit.subject.trim()
        return RELEASE_SUBJECT_REGEX.containsMatchIn(trimmedSubject) ||
            trimmedSubject.contains(BREAKING_SUBJECT_MARKER) ||
            BREAKING_BODY_REGEX.containsMatchIn(commit.body)
    }

    fun isSkipped(commit: ReleaseCommit): Boolean =
        commit.subject.contains(SKIP_CI_MARKER, ignoreCase = true)
}

object ReleaseNotesGenerator {
    const val COMMIT_DELIMITER = "|||COMMIT|||"
    const val BODY_DELIMITER = "|||BODY|||"
    const val GIT_LOG_PRETTY_FORMAT = "--pretty=format:|||COMMIT|||%s|||BODY|||%b"
    private const val INITIAL_TAG = "v0.0.0"

    fun gitLogArgs(previousTag: String?): List<String> {
        val resolvedTag = previousTag?.trim()?.takeIf { it.isNotEmpty() } ?: INITIAL_TAG
        return when (resolvedTag) {
            INITIAL_TAG -> listOf("git", "log", GIT_LOG_PRETTY_FORMAT)
            else -> listOf("git", "log", "$resolvedTag..HEAD", GIT_LOG_PRETTY_FORMAT)
        }
    }

    fun parseGitLog(rawGitLog: String): List<ReleaseCommit> = rawGitLog
        .split(COMMIT_DELIMITER)
        .drop(1)
        .mapNotNull { entry -> parseCommitEntry(entry) }

    fun generate(commits: List<ReleaseCommit>): String {
        val (releaseCommits, otherCommits) = commits
            .filterNot(ReleaseCommitClassifier::isSkipped)
            .partition(ReleaseCommitClassifier::isReleaseTriggering)

        return buildString {
            appendLf("## What's new")
            appendLf()
            releaseCommits.forEachIndexed { index, commit ->
                appendReleaseCommit(commit)
                if (index < releaseCommits.lastIndex || otherCommits.isNotEmpty()) {
                    appendLf()
                }
            }
            otherCommits.forEach { commit ->
                appendLf("* **${commit.subject.trim()}**")
            }
        }
    }

    private fun parseCommitEntry(entry: String): ReleaseCommit? {
        if (!entry.contains(BODY_DELIMITER)) return null
        val (subjectRaw, bodyRaw) = entry.split(BODY_DELIMITER, limit = 2)
        val subject = subjectRaw.trim()
        if (subject.isEmpty()) return null
        return ReleaseCommit(subject = subject, body = bodyRaw.trim())
    }

    private fun StringBuilder.appendReleaseCommit(commit: ReleaseCommit) {
        appendLf("* **${commit.subject.trim()}**")
        val trimmedBody = commit.body.trim()
        if (trimmedBody.isEmpty()) return
        trimmedBody.lines().forEach { line ->
            if (line.isBlank()) {
                appendLf("  >")
            } else {
                appendLf("  > ${line.trimEnd()}")
            }
        }
    }

    private fun StringBuilder.appendLf(line: String = "") {
        append(line).append('\n')
    }
}
