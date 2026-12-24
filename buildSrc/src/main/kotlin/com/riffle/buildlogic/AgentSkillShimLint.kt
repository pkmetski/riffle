package com.riffle.buildlogic

import java.io.File

/**
 * Pure detector backing the `checkAgentSkillShims` gradle task (#1500).
 *
 * The repo-specific workflows keep two layers honest:
 *  - `docs/agents/workflows/<name>.md` — the agent-agnostic procedure (plain
 *    markdown, no frontmatter), the single source of truth any agent follows.
 *  - `.claude/skills/<name>/SKILL.md` — a thin Claude Code shim: YAML frontmatter
 *    (`name` + `description`) plus a one-line pointer at the workflow doc.
 *
 * The lint fails when the layers drift: a shim without frontmatter, a frontmatter
 * `name` that disagrees with the skill directory (Claude Code resolves `/invocation`
 * by directory name), a shim that stops pointing at its workflow doc, a shim that
 * re-inlines a procedure (a `##` heading), a pointer at a workflow doc that does
 * not exist, or a workflow doc that grows frontmatter.
 *
 * Only the known workflow skills in [WORKFLOW_NAMES] are held to the shim contract,
 * so a future self-contained repo-specific skill (not a workflow) is left alone.
 */
object AgentSkillShimLint {

    const val SKILLS_DIR = ".claude/skills"
    const val WORKFLOWS_DIR = "docs/agents/workflows"

    /** Skill directories that must be frontmatter+pointer shims at a workflow doc. */
    val WORKFLOW_NAMES: Set<String> = setOf(
        "finalize",
        "work-on",
        "next-multi-platform",
        "all-multi-platform",
        "address-panel-detection-issues",
        "check-storyteller-bundles",
        "dependabot-merge",
        "release",
    )

    data class Offender(val path: String, val problem: String) {
        fun render(): String = "$path — $problem"
    }

    private val PROCEDURE_HEADING = Regex("""^#{2,6}\s""")
    private val BLOCK_SCALAR_INDICATORS = setOf(">", "|", ">-", "|-", ">+", "|+")

    fun findOffenders(
        projectRoot: File,
        workflowNames: Set<String> = WORKFLOW_NAMES,
    ): List<Offender> {
        val offenders = mutableListOf<Offender>()
        checkShims(projectRoot, workflowNames, offenders)
        checkWorkflowDocs(projectRoot, offenders)
        return offenders
    }

    private fun checkShims(
        projectRoot: File,
        workflowNames: Set<String>,
        offenders: MutableList<Offender>,
    ) {
        val skillsDir = projectRoot.resolve(SKILLS_DIR)
        if (!skillsDir.isDirectory) return

        skillsDir.listFiles { f -> f.isDirectory && f.name in workflowNames }
            ?.sortedBy { it.name }
            ?.forEach { dir -> checkShim(projectRoot, dir, offenders) }
    }

    private fun checkShim(projectRoot: File, dir: File, offenders: MutableList<Offender>) {
        val name = dir.name
        val skillFile = dir.resolve("SKILL.md")
        if (!skillFile.isFile) {
            offenders += Offender(dir.relativeTo(projectRoot).invariantSeparatorsPath, "missing SKILL.md")
            return
        }
        val rel = skillFile.relativeTo(projectRoot).invariantSeparatorsPath
        val parsed = parseFrontmatter(skillFile.readText())
        if (parsed == null) {
            offenders += Offender(rel, "missing YAML frontmatter (--- … ---)")
            return
        }
        val (frontmatter, body) = parsed

        val declaredName = frontmatterValue(frontmatter, "name")
        when {
            declaredName == null -> offenders += Offender(rel, "frontmatter missing `name:`")
            declaredName != name ->
                offenders += Offender(rel, "frontmatter `name: $declaredName` must equal the skill directory name `$name`")
        }
        if (frontmatterValue(frontmatter, "description") == null) {
            offenders += Offender(rel, "frontmatter missing `description:`")
        }

        val pointer = "$WORKFLOWS_DIR/$name.md"
        if (!body.contains(pointer)) {
            offenders += Offender(rel, "body must point at `$pointer`")
        }
        if (bodyHasProcedureHeading(body)) {
            offenders += Offender(
                rel,
                "shim must stay a pointer, not a procedure (found a `##`+ heading); the steps belong in `$pointer`",
            )
        }
        if (!projectRoot.resolve(pointer).isFile) {
            offenders += Offender(rel, "points at `$pointer`, which does not exist")
        }
    }

    private fun checkWorkflowDocs(projectRoot: File, offenders: MutableList<Offender>) {
        val workflowsDir = projectRoot.resolve(WORKFLOWS_DIR)
        if (!workflowsDir.isDirectory) return

        workflowsDir.listFiles { f -> f.isFile && f.extension == "md" }
            ?.sortedBy { it.name }
            ?.forEach { doc ->
                val rel = doc.relativeTo(projectRoot).invariantSeparatorsPath
                if (startsWithFrontmatter(doc.readText())) {
                    offenders += Offender(
                        rel,
                        "workflow procedure must be plain markdown with no YAML frontmatter",
                    )
                }
            }
    }

    private fun bodyHasProcedureHeading(body: String): Boolean {
        var inFence = false
        for (raw in body.lineSequence()) {
            if (raw.trimStart().startsWith("```")) {
                inFence = !inFence
                continue
            }
            if (!inFence && PROCEDURE_HEADING.containsMatchIn(raw)) return true
        }
        return false
    }

    private fun parseFrontmatter(text: String): Pair<String, String>? {
        val lines = text.replace("\r\n", "\n").split("\n")
        if (lines.isEmpty() || lines[0] != "---") return null
        val closing = (1 until lines.size).firstOrNull { lines[it] == "---" } ?: return null
        val frontmatter = lines.subList(1, closing).joinToString("\n")
        val body = lines.subList(closing + 1, lines.size).joinToString("\n")
        return frontmatter to body
    }

    private fun startsWithFrontmatter(text: String): Boolean {
        val lines = text.replace("\r\n", "\n").split("\n")
        return lines.isNotEmpty() && lines[0] == "---"
    }

    private fun frontmatterValue(frontmatter: String, key: String): String? {
        val fmLines = frontmatter.lineSequence().toList()
        val idx = fmLines.indexOfFirst { it.trim().startsWith("$key:") }
        if (idx < 0) return null
        val value = fmLines[idx].trim().substringAfter("$key:").trim()
        if (value.isEmpty()) return null
        if (value in BLOCK_SCALAR_INDICATORS) {
            // YAML block scalar: the real text is on the following indented lines.
            return fmLines.drop(idx + 1).firstOrNull { it.isNotBlank() }?.trim()
        }
        return value
    }
}
