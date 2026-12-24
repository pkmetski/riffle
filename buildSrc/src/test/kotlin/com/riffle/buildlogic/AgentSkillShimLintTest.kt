package com.riffle.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Regression tests for the `checkAgentSkillShims` lint (#1500).
 *
 * Guards the shim/procedure split: a `.claude/skills/<name>/SKILL.md` must be
 * frontmatter + a pointer at `docs/agents/workflows/<name>.md`, and each workflow
 * doc must stay plain markdown with no frontmatter.
 */
class AgentSkillShimLintTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File

    @Before
    fun setUp() {
        root = tmp.root
    }

    private fun writeFile(relative: String, body: String): File {
        val f = root.resolve(relative)
        f.parentFile.mkdirs()
        f.writeText(body)
        return f
    }

    private fun writeShim(name: String, body: String) =
        writeFile(".claude/skills/$name/SKILL.md", body)

    private fun writeWorkflow(name: String, body: String = "# $name\n\nStep one.\n") =
        writeFile("docs/agents/workflows/$name.md", body)

    private fun validShimBody(name: String) =
        """
        ---
        name: $name
        description: Does the $name thing. Use when the user says "$name".
        ---

        # $name

        Follow docs/agents/workflows/$name.md exactly.
        """.trimIndent()

    private fun detect() = AgentSkillShimLint.findOffenders(root)

    @Test
    fun `a well-formed shim plus workflow doc passes`() {
        writeShim("finalize", validShimBody("finalize"))
        writeWorkflow("finalize")
        assertTrue(detect().isEmpty())
    }

    @Test
    fun `missing directories no-op`() {
        // Neither skills nor workflows dir exists.
        assertTrue(detect().isEmpty())
    }

    @Test
    fun `shim without frontmatter is flagged`() {
        writeShim("finalize", "# finalize\n\nFollow docs/agents/workflows/finalize.md exactly.\n")
        writeWorkflow("finalize")
        val offenders = detect()
        assertEquals(1, offenders.size)
        assertTrue(offenders.single().problem.contains("frontmatter"))
    }

    @Test
    fun `shim missing name is flagged`() {
        writeShim(
            "finalize",
            """
            ---
            description: no name here
            ---

            Follow docs/agents/workflows/finalize.md exactly.
            """.trimIndent(),
        )
        writeWorkflow("finalize")
        assertTrue(detect().any { it.problem.contains("`name:`") })
    }

    @Test
    fun `shim missing description is flagged`() {
        writeShim(
            "finalize",
            """
            ---
            name: finalize
            ---

            Follow docs/agents/workflows/finalize.md exactly.
            """.trimIndent(),
        )
        writeWorkflow("finalize")
        assertTrue(detect().any { it.problem.contains("`description:`") })
    }

    @Test
    fun `shim that does not point at its workflow doc is flagged`() {
        writeShim(
            "finalize",
            """
            ---
            name: finalize
            description: does the thing
            ---

            See some other document.
            """.trimIndent(),
        )
        writeWorkflow("finalize")
        assertTrue(detect().any { it.problem.contains("must point at") })
    }

    @Test
    fun `shim that re-inlines a procedure heading is flagged`() {
        writeShim(
            "finalize",
            """
            ---
            name: finalize
            description: does the thing
            ---

            Follow docs/agents/workflows/finalize.md exactly.

            ## 1. Rebase on main

            Do the rebase.
            """.trimIndent(),
        )
        writeWorkflow("finalize")
        assertTrue(detect().any { it.problem.contains("pointer, not a procedure") })
    }

    @Test
    fun `shim pointing at a non-existent workflow doc is flagged`() {
        writeShim("finalize", validShimBody("finalize"))
        // No workflow doc written.
        assertTrue(detect().any { it.problem.contains("does not exist") })
    }

    @Test
    fun `missing SKILL_md in a skill dir is flagged`() {
        root.resolve(".claude/skills/finalize").mkdirs()
        writeWorkflow("finalize")
        assertTrue(detect().any { it.problem.contains("missing SKILL.md") })
    }

    @Test
    fun `workflow doc with frontmatter is flagged`() {
        writeShim("finalize", validShimBody("finalize"))
        writeWorkflow("finalize", "---\nname: finalize\n---\n\n# finalize\n\nStep one.\n")
        assertTrue(detect().any { it.problem.contains("no YAML frontmatter") })
    }

    @Test
    fun `CRLF frontmatter is parsed correctly`() {
        writeShim("finalize", validShimBody("finalize").replace("\n", "\r\n"))
        writeWorkflow("finalize")
        assertTrue(detect().isEmpty())
    }
}
