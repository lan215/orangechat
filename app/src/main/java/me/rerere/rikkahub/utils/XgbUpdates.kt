package me.rerere.rikkahub.utils

import me.rerere.rikkahub.BuildConfig

internal object XgbUpdates {
    const val APP = "me.rerere.orangechat.lan215fixed"
    const val SOURCE = "https://github.com/lan215/orangechat"
    const val API = "https://api.github.com/repos/lan215/orangechat/releases?per_page=100"
    val enabled get() = BuildConfig.APPLICATION_ID == APP
    val currentCode get() = BuildConfig.VERSION_CODE.toString().toInt()
    val currentLabel get() = if (enabled) BuildConfig.XGB_VERSION else BuildConfig.VERSION_NAME
    val releases get() = if (enabled) "$SOURCE/releases" else ProjectLinks.RELEASES
    val home get() = if (enabled) releases else ProjectLinks.HOME
    private const val NUMBER = "(?:0|[1-9][0-9]{0,7})"
    private val label = Regex("$NUMBER[.]$NUMBER[.]$NUMBER(?:-beta[.][1-9][0-9]{0,7})?")
    private val digest = Regex("sha256:[0-9a-f]{64}")
    fun name(version: String, code: Int) = "xgb-$version-$code-arm64.apk"
    fun url(version: String, code: Int) = "$SOURCE/releases/download/v$version/${name(version, code)}"
    fun newer(info: UpdateInfo, version: String = currentLabel, code: Int = currentCode): Boolean =
        (info.xgbCode?.let { it > code } ?: !enabled) && Version(info.version) > Version(version)

    fun matches(item: UpdateDownload, beta: Boolean = true): Boolean {
        val stem = item.name.removePrefix("xgb-").removeSuffix("-arm64.apk")
        val code = stem.substringAfterLast('-').toIntOrNull() ?: return false
        val version = stem.substringBeforeLast('-')
        return code in 10011..2100000000 && label.matches(version) && (beta || '-' !in version) &&
            item.name == name(version, code) && item.url == url(version, code) &&
            item.sizeBytes in 1L..1073741824L && item.digest?.matches(digest) == true
    }

    // A release must explicitly match our tag, GitHub prerelease flag, ABI, URL and file digest.
    fun select(releases: List<GithubRelease>, beta: Boolean, abis: List<String>,
               installed: String = currentLabel, code: Int = currentCode): UpdateInfo {
        check("arm64-v8a" in abis) { "此渠道仅提供 ARM64 安装包" }
        var invalid = false
        val candidates = releases.mapNotNull { r ->
            val version = r.tagName.removePrefix("v")
            if (r.draft || r.tagName != "v$version" || !label.matches(version) ||
                r.prerelease != ('-' in version) || (r.prerelease && !beta)) return@mapNotNull null
            if (Version(version) <= Version(installed)) return@mapNotNull null
            val asset = r.assets.singleOrNull { it.name.startsWith("xgb-$version-") && it.name.endsWith("-arm64.apk") }
            if (asset == null) { invalid = true; return@mapNotNull null }
            val file = UpdateDownload(asset.name, asset.browserDownloadUrl,
                java.lang.String.format(java.util.Locale.ROOT, "%.1f MB", asset.size / 1048576.0), asset.size, asset.digest)
            if (!matches(file, beta)) { invalid = true; return@mapNotNull null }
            val build = asset.name.removeSuffix("-arm64.apk").substringAfterLast('-').toInt()
            if (file.name != name(version, build) || build <= code) { invalid = true; return@mapNotNull null }
            UpdateInfo(version, r.publishedAt, r.body.orEmpty().trim().take(3000).ifBlank { "暂无更新说明" }, listOf(file), build)
        }
        candidates.maxByOrNull { Version(it.version) }?.let { return it }
        check(!invalid) { "新版安装包缺失或未通过渠道校验，请稍后重试" }
        return UpdateInfo(installed, "", "", emptyList(), code)
    }
}
