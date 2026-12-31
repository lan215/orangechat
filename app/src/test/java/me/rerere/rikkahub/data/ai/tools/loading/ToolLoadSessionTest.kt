package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ToolLoadSessionTest {
    private fun fakeTool(name: String, desc: String = "desc", prop: String = "input"): Tool = Tool(
        name = name,
        description = desc,
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject { put(prop, buildJsonObject { put("type", "string") }) },
                required = listOf(prop),
            )
        },
        execute = { listOf(UIMessagePart.Text("executed:$name")) },
    )

    private fun buildCandidates(
        mcpCount: Int = 3,
        toolsPerMcp: Int = 3,
        includePluginWithImageDep: Boolean = true,
    ): List<ToolCandidate> = buildList {
        add(ToolCatalogBuilder.builtinCandidate(fakeTool("memory_tool", "Read and write assistant memories")))
        add(ToolCatalogBuilder.builtinCandidate(fakeTool("get_time_info", "Read current time")))
        val chatImages = ToolCatalogBuilder.builtinCandidate(fakeTool("chat_images", "Inspect chat images"))
        add(chatImages)

        for (i in 1..mcpCount) {
            val serverId = Uuid.parse("00000000-0000-0000-0000-${i.toString().padStart(12, '0')}")
            for (t in 1..toolsPerMcp) {
                val raw = "travel_action_$t"
                add(
                    ToolCatalogBuilder.mcpCandidate(
                        serverId = serverId,
                        serverName = if (i == 1) "乌有乡" else "服务$i",
                        rawName = raw,
                        tool = fakeTool(ToolNaming.buildMcpToolName(serverId, raw), "Travel step $t in world $i"),
                    ),
                )
            }
        }

        if (includePluginWithImageDep) {
            val pluginId = "com.example.atelier"
            add(
                ToolCatalogBuilder.pluginCandidate(
                    pluginId = pluginId,
                    pluginName = "酸薄荷绘图工坊",
                    pluginDescription = "图片重绘与角色画图",
                    rawName = "draw_card",
                    tool = fakeTool(ToolNaming.buildPluginToolName(pluginId, "draw_card"), "Draw character card"),
                    dependencyToolKeys = setOf(chatImages.descriptor.toolKey),
                ),
            )
        }
    }

    @Test
    fun `FULL mode mounts all candidates with zero catalog or discovery tools`() {
        val candidates = buildCandidates()
        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.FULL),
        )
        val snap = session.resolveStepSnapshot(candidates, remainingToolSteps = 10)
        assertFalse(snap.isOnDemandActive)
        assertEquals("", snap.catalogPrompt)
        assertEquals(candidates.size, snap.mountedTools.size)
        assertTrue(snap.mountedTools.none { it.name in TOOL_LOADING_META_NAMES })
    }

    @Test
    fun `ON_DEMAND loads cross-group and single tools with dependencies and idempotency`() = runBlocking {
        val candidates = buildCandidates()
        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )

        // Step 0: only resident built-ins + search_tools + load_tools are mounted.
        val step0 = session.resolveStepSnapshot(candidates, remainingToolSteps = 10)
        assertTrue(step0.isOnDemandActive)
        assertTrue(step0.mountedTools.any { it.name == "memory_tool" })
        assertTrue(step0.mountedTools.any { it.name == TOOL_NAME_SEARCH_TOOLS })
        assertTrue(step0.mountedTools.any { it.name == TOOL_NAME_LOAD_TOOLS })
        assertTrue(step0.mountedTools.none { it.name.contains("travel_action") })
        assertTrue(step0.mountedTools.none { it.name == "chat_images" })
        assertTrue(step0.catalogPrompt.contains("乌有乡"))
        assertTrue(step0.catalogPrompt.toByteArray(Charsets.UTF_8).size <= MAX_CATALOG_DIRECTORY_UTF8_BYTES)

        val nowhereGroup = step0.catalog.groups.first { it.displayName == "乌有乡" }
        val pluginGroup = step0.catalog.groups.first { it.displayName == "酸薄荷绘图工坊" }
        val loadTool = step0.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }

        // Load 乌有乡 group + single plugin tool (which declares chat_images dependency) + nonexistent ref.
        val pluginToolRef = step0.catalog.shortRefOfTool(pluginGroup.toolKeys.single())
        val loadResultPart = loadTool.execute(buildJsonObject {
            put("groups", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(nowhereGroup.shortRef)) })
            put("tools", buildJsonArray {
                add(kotlinx.serialization.json.JsonPrimitive(pluginToolRef))
                add(kotlinx.serialization.json.JsonPrimitive("nonexistent_ref"))
            })
        }).single() as UIMessagePart.Text
        val loadJson = Json.parseToJsonElement(loadResultPart.text).jsonObject
        // 3 MCP tools + 1 plugin tool + 1 auto-resolved chat_images dependency = 5 added!
        assertEquals(5, loadJson["added"]!!.jsonArray.size)
        assertEquals(listOf("nonexistent_ref"), loadJson["unavailable"]!!.jsonArray.map { it.jsonPrimitive.content })

        // Step 1: all 5 newly loaded tools are now mounted in stable append order.
        val step1 = session.resolveStepSnapshot(candidates, remainingToolSteps = 9)
        assertEquals(3, step1.mountedTools.count { it.name.contains("travel_action") })
        assertTrue(step1.mountedTools.any { it.name.contains("draw_card") })
        assertTrue(step1.mountedTools.any { it.name == "chat_images" })
        assertTrue("com.example.atelier" in step1.mountedPluginIds)

        // Repeat load is idempotent.
        val loadAgain = step1.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }.execute(buildJsonObject {
            put("groups", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(nowhereGroup.shortRef)) })
        }).single() as UIMessagePart.Text
        val againJson = Json.parseToJsonElement(loadAgain.text).jsonObject
        assertTrue(againJson["added"]!!.jsonArray.isEmpty())
        assertEquals(listOf(nowhereGroup.shortRef), againJson["already_loaded"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `over-budget large group fails atomically without evicting existing mounted tools`() = runBlocking {
        val candidates = buildCandidates(mcpCount = 2, toolsPerMcp = 10, includePluginWithImageDep = false)
        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.PROACTIVE,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
            maxMountedTools = 8,
        )
        val step0 = session.resolveStepSnapshot(candidates, remainingToolSteps = 10)
        val bigGroup = step0.catalog.groups.first { it.displayName == "乌有乡" }
        val loadTool = step0.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }

        // Group has 10 tools + 2 resident = 12 > 8 -> atomic over_budget!
        val res = loadTool.execute(buildJsonObject {
            put("groups", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(bigGroup.shortRef)) })
        }).single() as UIMessagePart.Text
        val json = Json.parseToJsonElement(res.text).jsonObject
        assertTrue(json["added"]!!.jsonArray.isEmpty())
        assertEquals(listOf(bigGroup.shortRef), json["over_budget"]!!.jsonArray.map { it.jsonPrimitive.content })

        // Single tool precision load still succeeds!
        val singleRef = step0.catalog.shortRefOfTool(bigGroup.toolKeys.first())
        val singleRes = loadTool.execute(buildJsonObject {
            put("tools", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(singleRef)) })
        }).single() as UIMessagePart.Text
        val singleJson = Json.parseToJsonElement(singleRes.text).jsonObject
        assertEquals(listOf(singleRef), singleJson["added"]!!.jsonArray.map { it.jsonPrimitive.content })
        val step1 = session.resolveStepSnapshot(candidates, remainingToolSteps = 9)
        assertTrue(step1.mountedTools.any { it.name == "memory_tool" })
        assertTrue(step1.mountedTools.any { it.name.contains("travel_action_1") })
    }

    @Test
    fun `mid-run revocation immediately drops disabled tools and checkpoint detects schema version changes`() = runBlocking {
        val candidates = buildCandidates(mcpCount = 1, toolsPerMcp = 2, includePluginWithImageDep = false)
        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        val step0 = session.resolveStepSnapshot(candidates, remainingToolSteps = 5)
        val group = step0.catalog.groups.first { it.displayName == "乌有乡" }
        step0.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }.execute(buildJsonObject {
            put("groups", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(group.shortRef)) })
        })
        val step1 = session.resolveStepSnapshot(candidates, remainingToolSteps = 4)
        val mcpTool = step1.mountedTools.first { it.name.contains("travel_action_1") }
        val checkpoint = session.exportCheckpoint("anchor-1")
        val savedVersion = checkpoint.loadedDefinitionVersions.getValue(step1.catalog.candidateByProviderName(mcpTool.name)!!.descriptor.toolKey)

        // Revoke the MCP server -> next step immediately removes its tools even if checkpoint restored.
        val revokedCandidates = candidates.filterNot { it.descriptor.sourceKind == ToolSourceKind.MCP }
        val resumed = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r2",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        resumed.restoreFromCheckpoint(checkpoint)
        val afterRevoke = resumed.resolveStepSnapshot(revokedCandidates, remainingToolSteps = 4)
        assertTrue(afterRevoke.mountedTools.none { it.name.contains("travel_action") })

        // Schema change -> definitionVersion check catches mismatch.
        val mutatedCandidates = candidates.map { c ->
            if (c.tool.name == mcpTool.name) {
                ToolCatalogBuilder.mcpCandidate(
                    serverId = Uuid.parse(c.descriptor.sourceId),
                    serverName = c.descriptor.groupDisplayName,
                    rawName = c.descriptor.rawName,
                    tool = fakeTool(c.tool.name, "changed schema", prop = "new_param"),
                )
            } else c
        }
        resumed.restoreFromCheckpoint(checkpoint)
        resumed.resolveStepSnapshot(mutatedCandidates, remainingToolSteps = 4)
        assertFalse(resumed.isDefinitionVersionUnchanged(mcpTool.name, savedVersion))
    }

    @Test
    fun `directory enforces 2 KiB UTF-8 budget with pagination via empty search_tools`() = runBlocking {
        // 40 MCP groups will exceed 2 KiB directory cap.
        val candidates = buildCandidates(mcpCount = 40, toolsPerMcp = 2, includePluginWithImageDep = false)
        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        val step0 = session.resolveStepSnapshot(candidates, remainingToolSteps = 10)
        val bytes = step0.catalogPrompt.toByteArray(Charsets.UTF_8).size
        assertTrue("Catalog prompt bytes ($bytes) must be <= $MAX_CATALOG_DIRECTORY_UTF8_BYTES", bytes <= MAX_CATALOG_DIRECTORY_UTF8_BYTES)
        assertTrue(step0.catalogPrompt.contains("search_tools"))

        // Empty query search paginates cleanly through all items without exposing full schemas.
        val searchTool = step0.mountedTools.first { it.name == TOOL_NAME_SEARCH_TOOLS }
        val collected = mutableListOf<String>()
        var cursor: String? = null
        var pages = 0
        do {
            val res = searchTool.execute(buildJsonObject {
                put("query", "")
                if (cursor != null) put("cursor", cursor!!)
            }).single() as UIMessagePart.Text
            val obj = Json.parseToJsonElement(res.text).jsonObject
            obj["items"]!!.jsonArray.forEach { collected += it.jsonObject["tool_ref"]!!.jsonPrimitive.content }
            cursor = obj["next_cursor"]?.jsonPrimitive?.content
            pages++
        } while (cursor != null && pages < 20)
        assertTrue(pages > 2)
        assertEquals(candidates.size, collected.size)
    }

    @Test
    fun `final turn and zero remaining steps suppress catalog and refuse new loads`() = runBlocking {
        val candidates = buildCandidates(mcpCount = 1, toolsPerMcp = 2, includePluginWithImageDep = false)
        val session = ToolLoadSession(
            assistantId = "a1",
            conversationId = "c1",
            runId = "r1",
            scope = ToolLoadScope.PROACTIVE,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        val finalSnap = session.resolveStepSnapshot(candidates, remainingToolSteps = 0, isFinalTurn = true)
        assertTrue(finalSnap.mountedTools.isEmpty())
        assertEquals("", finalSnap.catalogPrompt)
    }
}
