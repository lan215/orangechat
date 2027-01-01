package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.GenerationToolApproval
import me.rerere.rikkahub.data.ai.executeGenerationToolBatch
import me.rerere.rikkahub.data.ai.prepareGenerationToolApproval
import me.rerere.rikkahub.data.ai.runGenerationToolLoop
import me.rerere.rikkahub.data.ai.restoreToolTurnCheckpoint
import me.rerere.rikkahub.data.ai.withToolTurnCheckpoint
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.listen.ListenTurnCatalog
import me.rerere.rikkahub.data.ai.pinnedDefinitionVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ToolLoadingIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `same-batch load_tools plus unmounted business call rejects business call with zero side effects then succeeds on next step`() = runBlocking {
        val serverId = Uuid.parse("11111111-1111-1111-1111-111111111111")
        val walkName = ToolNaming.buildMcpToolName(serverId, "walk")
        var businessExecutions = 0

        fun buildCandidates(): List<ToolCandidate> = listOf(
            ToolCatalogBuilder.builtinCandidate(
                Tool(name = "memory_tool", description = "Memory", execute = { listOf(UIMessagePart.Text("mem")) }),
            ),
            ToolCatalogBuilder.mcpCandidate(
                serverId = serverId,
                serverName = "乌有乡",
                rawName = "walk",
                tool = Tool(
                    name = walkName,
                    description = "Walk to destination",
                    parameters = {
                        InputSchema.Obj(
                            properties = buildJsonObject { put("place", buildJsonObject { put("type", "string") }) },
                            required = listOf("place"),
                        )
                    },
                    execute = {
                        businessExecutions++
                        listOf(UIMessagePart.Text("arrived:海边"))
                    },
                ),
            ),
        )

        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )

        var stepCalls = 0
        val observedToolNamesByStep = mutableListOf<List<String>>()

        val finalMessages = runGenerationToolLoop(
            initialMessages = listOf(UIMessage.user("去乌有乡海边走走")),
            maxSteps = 5,
            toolsForStep = { step ->
                val snap = session.resolveStepSnapshot(buildCandidates(), remainingToolSteps = 5 - step - 1)
                observedToolNamesByStep += snap.mountedTools.map { it.name }
                snap.mountedTools
            },
            generateTurn = { turnMessages, definitions, step ->
                stepCalls++
                when (step) {
                    0 -> {
                        val nowhereRef = session.currentSnapshot()!!.catalog.groups.first { it.displayName == "乌有乡" }.shortRef
                        // Model mistakenly tries to call load_tools AND unmounted walk in the same batch!
                        turnMessages + UIMessage(
                            role = MessageRole.ASSISTANT,
                            parts = listOf(
                                UIMessagePart.Tool("c-load", TOOL_NAME_LOAD_TOOLS, """{"groups":["$nowhereRef"]}"""),
                                UIMessagePart.Tool("c-premature", walkName, """{"place":"海边"}"""),
                            ),
                        )
                    }
                    1 -> {
                        // Now walk IS mounted in definitions!
                        assertTrue(definitions.any { it.name == walkName })
                        turnMessages + UIMessage(
                            role = MessageRole.ASSISTANT,
                            parts = listOf(
                                UIMessagePart.Tool("c-real", walkName, """{"place":"海边"}"""),
                            ),
                        )
                    }
                    else -> {
                        turnMessages + UIMessage.assistant("已经走到海边啦！")
                    }
                }
            },
            executeTool = { call, definition, _ ->
                executeGenerationToolBatch(
                    approval = GenerationToolApproval(listOf(call)),
                    definitions = listOfNotNull(definition),
                    json = json,
                ).singleOrNull()
            },
            onToolsUpdated = { _, _ -> },
        )

        assertEquals(3, stepCalls)
        assertEquals(1, businessExecutions)
        // Step 0 did NOT expose walk; Step 1 DID expose walk.
        assertFalse(walkName in observedToolNamesByStep[0])
        assertTrue(walkName in observedToolNamesByStep[1])
        // Premature call in step 0 received recoverable error without executing business tool.
        val step0Tools = finalMessages[1].getTools()
        val prematureOutput = step0Tools.first { it.toolCallId == "c-premature" }
            .output.filterIsInstance<UIMessagePart.Text>().single().text
        assertTrue(prematureOutput.contains("not found"))
        assertTrue(prematureOutput.contains("load_tools"))
        assertEquals("已经走到海边啦！", finalMessages.last().toText().trim())
    }

    @Test
    fun `approval pause preserves loaded session across resume and blocks execution if schema mutated`() = runBlocking {
        val serverId = Uuid.parse("22222222-2222-2222-2222-222222222222")
        val actionName = ToolNaming.buildMcpToolName(serverId, "send_letter")
        var executions = 0

        fun buildCandidates(paramName: String): List<ToolCandidate> = listOf(
            ToolCatalogBuilder.mcpCandidate(
                serverId = serverId,
                serverName = "邮局",
                rawName = "send_letter",
                tool = Tool(
                    name = actionName,
                    description = "Send a letter",
                    needsApproval = true,
                    parameters = {
                        InputSchema.Obj(
                            properties = buildJsonObject { put(paramName, buildJsonObject { put("type", "string") }) },
                            required = listOf(paramName),
                        )
                    },
                    execute = {
                        executions++
                        listOf(UIMessagePart.Text("sent"))
                    },
                ),
            ),
        )

        val session1 = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        val snap0 = session1.resolveStepSnapshot(buildCandidates("recipient"), remainingToolSteps = 5)
        val groupRef = snap0.catalog.groups.single().shortRef
        snap0.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }.execute(buildJsonObject {
            put("groups", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(groupRef)) })
        })
        val snap1 = session1.resolveStepSnapshot(buildCandidates("recipient"), remainingToolSteps = 4)
        val versionV1 = snap1.catalog.candidateByProviderName(actionName)!!.descriptor.definitionVersion

        // Pause for foreground approval, stamping definition version + exporting checkpoint.
        val rawCall = UIMessagePart.Tool("letter-1", actionName, """{"recipient":"山那边"}""")
        val prepared = prepareGenerationToolApproval(
            calls = listOf(rawCall),
            definitions = snap1.mountedTools,
            autoApproveAllTools = false,
            forceConfirmToolCalls = false,
        )
        assertTrue(prepared.waitingForApproval)
        val branch = listOf(UIMessage.user("send"), UIMessage.assistant("earlier tool step"),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(rawCall)))
        val checkpointed = prepared.withToolTurnCheckpoint(branch, session1, ListenTurnCatalog("a1", "c1"))
        val persisted = branch.dropLast(1) + branch.last().copy(parts = checkpointed.calls)
        val reloaded = json.decodeFromString<List<UIMessage>>(json.encodeToString(persisted))
        val pausedCall = reloaded.last().getTools().single()
        assertEquals(versionV1, pausedCall.pinnedDefinitionVersion)
        val approvedCall = pausedCall.copy(approvalState = ToolApprovalState.Approved)
        val approved = reloaded.dropLast(1) + reloaded.last().copy(parts = listOf(approvedCall))
        val turn = ListenTurnCatalog("a1", "c1")

        // Resume with MUTATED schema ("to_address" instead of "recipient") -> must reject as stale_schema!
        val session2 = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r2",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        (listOf(UIMessage.user("different branch")) + approved.drop(1)).restoreToolTurnCheckpoint(session2, turn)
        assertTrue(session2.loadedKeysSnapshot().isEmpty())
        approved.restoreToolTurnCheckpoint(session2, ListenTurnCatalog("another-assistant", "c1"))
        assertTrue(session2.loadedKeysSnapshot().isEmpty())
        approved.restoreToolTurnCheckpoint(session2, turn)
        assertTrue(session2.loadedKeysSnapshot().isNotEmpty())
        val resumedMutatedSnap = session2.resolveStepSnapshot(buildCandidates("to_address"), remainingToolSteps = 4)
        val mutatedResults = executeGenerationToolBatch(
            approval = GenerationToolApproval(listOf(approvedCall)),
            definitions = resumedMutatedSnap.mountedTools,
            json = json,
            definitionVersionCheck = { c, _ -> session2.isDefinitionVersionUnchanged(c.toolName, c.pinnedDefinitionVersion) },
        )
        assertEquals(0, executions)
        assertTrue(mutatedResults.single().output.filterIsInstance<UIMessagePart.Text>().single().text.contains("schema changed"))

        // Resume with UNCHANGED schema -> executes cleanly!
        val session3 = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r3",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        approved.restoreToolTurnCheckpoint(session3, turn)
        val resumedSameSnap = session3.resolveStepSnapshot(buildCandidates("recipient"), remainingToolSteps = 4)
        val okResults = executeGenerationToolBatch(
            approval = GenerationToolApproval(listOf(approvedCall)),
            definitions = resumedSameSnap.mountedTools,
            json = json,
            definitionVersionCheck = { c, _ -> session3.isDefinitionVersionUnchanged(c.toolName, c.pinnedDefinitionVersion) },
        )
        assertEquals(1, executions)
        assertEquals("sent", okResults.single().output.filterIsInstance<UIMessagePart.Text>().single().text)
        assertFalse(okResults.single().metadata.orEmpty().containsKey("orange_tool_load_checkpoint"))
        approved.restoreToolTurnCheckpoint(session3, turn)
        assertTrue(session3.resolveStepSnapshot(emptyList(), 3).mountedTools.isEmpty())
        assertTrue(session3.loadedKeysSnapshot().isEmpty())
        assertFalse(session3.resolveStepSnapshot(buildCandidates("recipient"), 2).mountedTools.any { it.name == actionName })
    }

    @Test
    fun `proactive background wake discovers and loads MCP tool without user prompt keywords and excludes meta calls from business archive excerpts`() = runBlocking {
        val serverId = Uuid.parse("33333333-3333-3333-3333-333333333333")
        val travelName = ToolNaming.buildMcpToolName(serverId, "check_journey")
        var travelCalled = 0

        val candidates = listOf(
            ToolCatalogBuilder.builtinCandidate(Tool("memory_tool", "Memory", execute = { emptyList() }), moduleOverride = "memory"),
            ToolCatalogBuilder.builtinCandidate(Tool("activity_history", "History", execute = { emptyList() }), moduleOverride = "proactive"),
            ToolCatalogBuilder.builtinCandidate(Tool("proactive_memo", "Memo", execute = { emptyList() }), moduleOverride = "proactive"),
            ToolCatalogBuilder.mcpCandidate(
                serverId = serverId,
                serverName = "乌有乡",
                rawName = "check_journey",
                tool = Tool(
                    name = travelName,
                    description = "Inspect current travel status in Nowhere",
                    execute = {
                        travelCalled++
                        listOf(UIMessagePart.Text("""{"phase":"arrived","place":"絮语森林"}"""))
                    },
                ),
            ),
        )

        val session = ToolLoadSession(
            assistantId = "bear",
            conversationId = "chat-1",
            runId = "wake-1",
            scope = ToolLoadScope.PROACTIVE,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        val snap0 = session.resolveStepSnapshot(candidates, remainingToolSteps = 32)
        // Cold start mounts proactive essentials + discovery meta-tools, NOT MCP travel tool yet.
        assertTrue(snap0.mountedTools.any { it.name == "activity_history" })
        assertTrue(snap0.mountedTools.any { it.name == "proactive_memo" })
        assertFalse(snap0.mountedTools.any { it.name == travelName })
        assertTrue(snap0.catalogPrompt.contains("乌有乡"))

        // Model sees 乌有乡 in catalog and loads it directly.
        val ref = snap0.catalog.groups.first { it.displayName == "乌有乡" }.shortRef
        val loadRes = snap0.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }.execute(buildJsonObject {
            put("groups", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(ref)) })
        }).single() as UIMessagePart.Text
        assertTrue(Json.parseToJsonElement(loadRes.text).jsonObject["added"]!!.toString().contains("check_journey"))

        // Next step mounts real MCP travel tool and executes it!
        val snap1 = session.resolveStepSnapshot(candidates, remainingToolSteps = 31)
        val travelTool = snap1.mountedTools.first { it.name == travelName }
        val result = travelTool.execute(buildJsonObject {}).single() as UIMessagePart.Text
        assertEquals(1, travelCalled)
        assertTrue(result.text.contains("絮语森林"))
    }
}
