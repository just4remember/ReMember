package dev.chaik.remember.core.raskobki

import android.annotation.SuppressLint
import android.content.Context
import android.util.AtomicFile
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.chaik.remember.BuildConfig
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val RASKOBKI_AVATAR_ENGINE = "userpic_engine4_with_hats_v8"

/** Рендерит аватар оригинальным движком автора. В изолированный WebView передаются только параметры рисунка. */
internal class RaskobkiAvatarRenderer(private val context: Context) {
    @Serializable
    data class Category(val key: String, val label: String, val items: List<Option>)

    @Serializable
    data class Option(val index: Int, val label: String, val color: String? = null)

    @Serializable
    data class Frame(
        val png: String,
        val options: Map<String, Int>,
        val categories: List<Category> = emptyList(),
        val thumbnails: Map<Int, String> = emptyMap(),
    )

    private val sourceLock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private var source: String? = null

    suspend fun render(
        settings: RaskobkiAvatarSettings,
        categoryIndex: Int? = null,
        includeCategories: Boolean = false,
        squareBackground: Boolean = false,
    ): Frame {
        require(settings.engine == null || settings.engine == RASKOBKI_AVATAR_ENGINE)
        val script = loadSource()
        val seed = Json.encodeToString(settings.seed ?: "avatar")
        val options = Json.encodeToString(settings.options)
        val command = """
            (async () => {
                $script
                const avatar = createStandardAvatar({ seed: $seed, avatar: $options });
                const category = AVATAR_CATEGORIES[$categoryIndex];
                let portrait = avatar.svg;
                if ($squareBackground) {
                    const svg = new DOMParser().parseFromString(portrait, "image/svg+xml").documentElement;
                    const background = svg.firstElementChild;
                    if (background?.localName === "rect" &&
                        background.getAttribute("width") === "100" && background.getAttribute("height") === "100") {
                        background.removeAttribute("rx");
                        background.removeAttribute("ry");
                        portrait = new XMLSerializer().serializeToString(svg);
                    }
                }
                async function rasterize(svg, size) {
                    const image = new Image();
                    image.src = "data:image/svg+xml;charset=utf-8," + encodeURIComponent(svg.trim());
                    await image.decode();
                    const canvas = document.createElement("canvas");
                    canvas.width = canvas.height = size;
                    canvas.getContext("2d").drawImage(image, 0, 0, size, size);
                    return canvas.toDataURL("image/png").split(",")[1];
                }
                const thumbnails = category ? category.items.filter(item => !item.color) : [];
                const [png, variants] = await Promise.all([
                    rasterize(portrait, 320),
                    Promise.all(thumbnails.map(async item => {
                        const options = { ...avatar.options, [category.key]: item.index };
                        const variant = createStandardAvatar({ seed: $seed, avatar: options });
                        return [item.index, await rasterize(variant.svg, 96)];
                    }))
                ]);
                window.avatarResult = JSON.stringify({
                    png, options: avatar.options, thumbnails: Object.fromEntries(variants),
                    categories: $includeCategories ? AVATAR_CATEGORIES : []
                });
            })().catch(() => { window.avatarResult = ""; });
        """.trimIndent()
        val result = evaluate(command)
        return json.decodeFromString<Frame>(json.decodeFromString<String>(result))
    }

    private suspend fun loadSource(): String = withContext(Dispatchers.IO) {
        sourceLock.withLock {
            source?.let { return@withLock it }
            val cache = AtomicFile(File(context.cacheDir, "raskobki-avatar-engine-v8.mjs"))
            val cached = runCatching { cache.readFully().decodeToString() }.getOrNull()
            val verified = cached?.takeIf { sha256(it) == SOURCE_HASH } ?: run {
                val url = BuildConfig.RASKOBKI_SITE_URL.trimEnd('/') + "/assets/js/avatar-engine.mjs?v=20261130-editor-1"
                val downloaded = RaskobkiApi.download(url, 160 * 1024).decodeToString()
                check(sha256(downloaded) == SOURCE_HASH) { "Unexpected avatar engine revision" }
                runCatching {
                    val stream = cache.startWrite()
                    try {
                        stream.write(downloaded.encodeToByteArray())
                        cache.finishWrite(stream)
                    } catch (error: Exception) {
                        cache.failWrite(stream)
                        throw error
                    }
                }
                downloaded
            }
            verified.replace(Regex("(?m)^export "), "").also { source = it }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun evaluate(script: String): String = withContext(Dispatchers.Main.immediate) {
        val browser = WebView(context)
        try {
            browser.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
            }
            checkNotNull(withTimeoutOrNull(5_000) {
                suspendCancellableCoroutine { continuation ->
                    browser.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                    }
                    browser.loadData("<html><body></body></html>", "text/html", "UTF-8")
                }
                browser.evaluateJavascript(script, null)
                var result: String?
                do {
                    delay(25)
                    result = suspendCancellableCoroutine { continuation ->
                        browser.evaluateJavascript("window.avatarResult") {
                            if (continuation.isActive) continuation.resume(it)
                        }
                    }
                } while (result == null || result == "null")
                result
            })
        } finally {
            browser.destroy()
        }
    }

    private companion object {
        const val SOURCE_HASH = "4798319e6c79c6e5099fc384270904135bdcc52f1183585e6660ba9af9233284"
    }
}
