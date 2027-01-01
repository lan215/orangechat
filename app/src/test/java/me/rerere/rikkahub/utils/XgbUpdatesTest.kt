package me.rerere.rikkahub.utils

import org.junit.Assert.*
import org.junit.Test

class XgbUpdatesTest {
    private val abi = listOf("arm64-v8a")
    private fun release(v: String, code: Int) = GithubRelease("v$v", "2027-01-01T12:00:00Z", "说明",
        listOf(GithubAsset(XgbUpdates.name(v, code), 1234, XgbUpdates.url(v, code), "sha256:" + "a".repeat(64))), prerelease = '-' in v)
    private fun pick(rows: List<GithubRelease>, beta: Boolean = false) = XgbUpdates.select(rows, beta, abi, "1.0.0-beta.1", 10011)
    private val next = release("1.0.0-beta.2", 10012)
    private val stable = release("1.0.0", 10014)
    @Test fun betaIsOptInAndStableOvertakesBeta() {
        assertTrue(pick(emptyList()).downloads.isEmpty())
        assertTrue(pick(listOf(next)).downloads.isEmpty())
        assertEquals("1.0.0-beta.2", pick(listOf(next), true).version)
        assertEquals("1.0.0-beta.10", pick(listOf(release("1.0.0-beta.10", 10013), next), true).version)
        assertEquals("1.0.0", pick(listOf(next, stable), true).version)
        val future = release("1.1.0-beta.1", 10015)
        assertEquals("1.0.0", pick(listOf(future, stable)).version)
        assertEquals("1.1.0-beta.1", pick(listOf(stable, future), true).version)
        assertTrue(XgbUpdates.select(listOf(stable), false, abi, "1.1.0-beta.1", 10015).downloads.isEmpty())
        assertEquals("1.0.0-beta.1", aboutBuildLabel("1.0.0-beta.1", "10011", "sha", "date", XgbUpdates.APP, "lab"))
    }
    @Test fun failClosedOnMismatches() {
        assertTrue(pick(listOf(next.copy(prerelease = false), stable.copy(draft = true), stable.copy(prerelease = true)), true).downloads.isEmpty())
        val asset = stable.assets.single()
        for (bad in listOf(asset.copy(size = 0), asset.copy(digest = null), asset.copy(digest = "sha256:xyz"),
            asset.copy(browserDownloadUrl = asset.browserDownloadUrl + "?redirect"),
            asset.copy(browserDownloadUrl = asset.browserDownloadUrl.replace("lan215", "other")),
            asset.copy(name = asset.name.replace("arm64", "x86")))) {
            assertTrue(runCatching { pick(listOf(stable.copy(assets = listOf(bad)))) }.isFailure)
        }
        assertTrue(runCatching { pick(listOf(release("1.0.0", 10011))) }.isFailure)
        assertTrue(runCatching { XgbUpdates.select(listOf(stable), true, listOf("x86")) }.isFailure)
    }
    @Test fun onlyGithubAndNoStalePackage() {
        val update = pick(listOf(next), true)
        val file = update.downloads.single()
        assertEquals("https://github.com/lan215/orangechat/releases/download/v1.0.0-beta.2/xgb-1.0.0-beta.2-10012-arm64.apk", file.url)
        assertFalse(XgbUpdates.matches(file, false))
        assertTrue(XgbUpdates.matches(file, true))
        assertEquals("direct", updateDownloadRoutes(file).single().id)
        assertFalse(XgbUpdates.newer(update, "1.0.0-beta.1", 10012))
        assertTrue(XgbUpdates.newer(update, "1.0.0-beta.1", 10011))
        val stale = UpdateDownloadState.Ready(file.copy(digest = "sha256:" + "f".repeat(64)), "unused")
        assertEquals(UpdateDownloadState.Idle, updateDownloadForPrompt(update, stale))
    }
}
