package org.happycode.karoo.forumslader.build

import java.io.File

object SnapshotOutputDirectoryResolver {
    const val GENERATE_TASK_NAME = "generateFieldScreenshots"
    const val DOCS_SNAPSHOTS_RELATIVE_PATH = "docs/images/data-fields"
    const val BUILD_SNAPSHOTS_RELATIVE_PATH = "outputs/data-field-snapshots"

    fun isGeneratingFieldScreenshots(taskNames: List<String>): Boolean =
        taskNames.any { task ->
            task == GENERATE_TASK_NAME || task.endsWith(":$GENERATE_TASK_NAME")
        }

    fun resolve(
        taskNames: List<String>,
        rootDir: File,
        buildDir: File
    ): File = when {
        isGeneratingFieldScreenshots(taskNames) -> File(rootDir, DOCS_SNAPSHOTS_RELATIVE_PATH)
        else -> File(buildDir, BUILD_SNAPSHOTS_RELATIVE_PATH)
    }
}
