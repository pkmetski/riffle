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
 * The lint fails when the layers drift: a shim without frontmatter, a shim that
 * stops pointing at its workflow doc, a shim that re-inlines a procedure (a `##`
 * heading), a pointer at a workflow doc that does not exist, or a workflow doc
 * that grows frontmatter.
 */
object AgentSkillShimLint {

    const val SKILLS_DIR = ".claude/skills"
    const val WORKFLOWS_DIR = "docs/agents/workflows"

    data class Offender(val path: String, val problem: String) {
        fun render(): String = "$path — $problem"
    }

    private val PROCEDURE_HEADING = Regex("""^#{2,6}\s""")

    fun findOffenders(projectRoot: File): List<Offender> {
        val offenders = mutableListOf<Offender>()
        checkShims(projectRoot, offenders)
        checkWorkflowDocs(projectRoot, offenders)
        return offenders
    }

    private fun checkShims(projectRoot: File, offenders: MutableList<Offender>) {
        val skillsDir = projectRoot.resolve(SKILLS_DIR)
        if (!skillsDir.isDirectory) return

        skillsDir.listFiles { f -> f.isDirectory }
            ?.sortedBy { it.name }
            ?.forEach { dir ->
                val skillFile = dir.resolve("SKILL.md")
                val dirRel = dir.relativeTo(projectRoot).invariantSeparatorsPath
                if (!skillFile.isFile) {
                    offenders += Offender(dirRel, "missing SKILL.md")
                    return@forEach
                }
                val rel = skillFile.relativeTo(projectRoot).invariantSeparatorsPath
                val parsed = parseFrontmatter(skillFile.readText())
                if (parsed == null) {
                    offenders += Offender(rel, "missing YAML frontmatter (--- … ---)")
                    return@forEach
                }
                val (frontmatter, body) = parsed
                val name = frontmatterValue(frontmatter, "name")
                if (name == null) offenders += Offender(rel, "frontmatter missing `name:`")
                if (frontmatterValue(frontmatter, "description") == null) {
                    offenders += Offender(rel, "frontmatter missing `description:`")
                }

                val workflowName = name ?: dir.name
                val pointer = "$WORKFLOWS_DIR/$workflowName.md"
                if (!body.contains(pointer)) {
                    offenders += Offender(rel, "body must point at `$pointer`")
                }
                if (body.lineSequence().any { PROCEDURE_HEADING.containsMatchIn(it) }) {
                    offenders += Offender(
                        rel,
                        "shim must stay a pointer, not a procedure (found a `##`+ heading); " +
                            "the steps belong in `$pointer`",
                    )
                }
                if (!projectRoot.resolve(pointer).isFile) {
                    offenders += Offender(rel, "points at `$pointer`, which does not exist")
                }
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

    private fun parseFrontmatter(text: String): Pair<String, String>? {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.startsWith("---\n")) return null
        val end = normalized.indexOf("\n---", startIndex = 4)
        if (end < 0) return null
        val frontmatter = normalized.substring(4, end)
        val body = normalized.substring(end + 4)
        return frontmatter to body
    }

    private fun startsWithFrontmatter(text: String): Boolean =
        text.replace("\r\n", "\n").startsWith("---\n")

    private fun frontmatterValue(frontmatter: String, key: String): String? =
        frontmatter.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key:") }
            ?.substringAfter("$key:")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}
