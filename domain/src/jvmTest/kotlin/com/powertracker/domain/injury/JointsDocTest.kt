package com.powertracker.domain.injury

import com.powertracker.domain.library.BodyArea
import com.powertracker.domain.library.Library
import com.powertracker.domain.library.MuscleGroup
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * docs/library/joints.md lists, for every catalogue exercise, the joints [JointLoad] says it loads: the page the owner
 * reads to check the rule. It is generated; this test fails when it is stale and rewrites it with
 * `./gradlew :domain:jvmTest --tests '*JointsDocTest*' -Pjoints.update=true`.
 */
class JointsDocTest {
    @Test
    fun jointsDoc_isCurrent() {
        val file = File(checkNotNull(System.getProperty("joints.file")) { "joints.file is set by domain/build.gradle.kts" })
        val expected = render()
        if (System.getProperty("joints.update") == "true") {
            file.parentFile.mkdirs()
            file.writeText(expected)
        }
        assertEquals(expected, if (file.exists()) file.readText() else "", "${file.path} is stale: rerun with -Pjoints.update=true")
    }

    private fun title(area: BodyArea) = area.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }.replace("Hamstrings glutes", "Hamstrings and glutes")

    private fun render(): String = buildString {
        appendLine("# Which joints each exercise loads")
        appendLine()
        appendLine("Generated from `Library.all()` and `JointLoad` by `JointsDocTest`. Do not edit by hand: correct the rule in")
        appendLine("`domain/src/commonMain/kotlin/com/powertracker/domain/injury/JointLoad.kt`, then regenerate with")
        appendLine("`./gradlew :domain:jvmTest --tests '*JointsDocTest*' -Pjoints.update=true`.")
        appendLine()
        appendLine("When a body part is marked as injured, the app marks every exercise that has it in this table, holds its weight")
        appendLine("and offers none of them. **This is the designer's rule, not a sourced one and not medical advice.** An exercise")
        appendLine("without a mark is not thereby safe for an injury: check with a doctor or physiotherapist.")
        appendLine()
        appendLine("## How many exercises load each joint")
        appendLine()
        appendLine("| Joint | Exercises | Of 225 |".replace("225", Library.all().size.toString()))
        appendLine("|---|---|---|")
        for (j in Joint.entries) {
            val n = Library.all().count { j in JointLoad.of(it) }
            appendLine("| ${j.label} | $n | ${n * 100 / Library.all().size} % |")
        }
        appendLine()
        appendLine("## The rule")
        appendLine()
        appendLine("1. A main lift and every variation of it take the lift's joints:")
        appendLine()
        for ((lift, joints) in JointLoad.LIFTS) appendLine("   - ${lift.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }}: ${joints.names()}")
        appendLine()
        appendLine("2. Any other exercise starts from the muscles it lists:")
        appendLine()
        for (g in MuscleGroup.entries) appendLine("   - ${g.label}: ${JointLoad.MUSCLES.getValue(g).names()}")
        appendLine()
        appendLine("3. Then, by the kind of movement its name gives, in this order:")
        appendLine()
        for (p in JointLoad.PATTERNS) {
            val what = listOfNotNull(
                p.add.takeIf { it.isNotEmpty() }?.let { "adds ${it.names()}" },
                p.remove.takeIf { it.isNotEmpty() }?.let { "takes off ${it.names()}" },
            ).joinToString(", ")
            appendLine("   - ${p.why}: $what.")
        }
        appendLine()
        appendLine("4. Then these one-offs:")
        appendLine()
        for ((name, fix) in JointLoad.FIXES) {
            val what = listOfNotNull(
                fix.first.takeIf { it.isNotEmpty() }?.let { "adds ${it.names()}" },
                fix.second.takeIf { it.isNotEmpty() }?.let { "takes off ${it.names()}" },
            ).joinToString(", ")
            appendLine("   - $name: $what.")
        }
        for (area in BodyArea.entries) {
            appendLine()
            appendLine("## ${title(area)}")
            appendLine()
            appendLine("| Exercise | Muscles listed | Joints loaded |")
            appendLine("|---|---|---|")
            for (e in Library.all().filter { it.area == area }.sortedBy { Library.normalise(it.name) }) {
                appendLine("| ${e.name} | ${e.muscles.joinToString(", ")} | ${JointLoad.of(e).names()} |")
            }
        }
    }

    private fun Set<Joint>.names() = Joint.entries.filter { it in this }.joinToString(", ") { it.label.lowercase() }
}
