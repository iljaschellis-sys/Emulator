package com.firenestv.emulator.rom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.firenestv.emulator.data.RomEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class CoverFetchSummary(
    val downloadedCount: Int,
    val skippedCount: Int,
    val notFoundCount: Int,
    val errorMessage: String? = null
)

/**
 * Pure Kotlin title matcher for Libretro NES boxart filenames.
 * Kept Android-free so it can run directly in fast JVM unit tests.
 */
object CoverMatcher {
    private val HREF_REGEX = Regex("href=\"([^\"]+\\.png)\"", RegexOption.IGNORE_CASE)
    private val BRACKET_REGEX = Regex("""\[[^]]*]""")
    private val PAREN_REGEX = Regex("""\([^)]*\)""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
    private val SPACE_REGEX = Regex("""\s+""")

    fun parseDirectoryIndex(html: String): List<String> {
        val result = ArrayList<String>(2048)
        for (match in HREF_REGEX.findAll(html)) {
            val encoded = match.groupValues[1]
            if (encoded.contains("/") || encoded.startsWith("?")) continue
            val decoded = runCatching {
                URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
            }.getOrNull() ?: continue
            if (decoded.endsWith(".png", ignoreCase = true)) {
                result.add(decoded)
            }
        }
        return result
    }

    fun normalizeTitle(raw: String): String {
        var s = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""\.(png|nes|zip)$""", RegexOption.IGNORE_CASE), "")
            .replace(BRACKET_REGEX, " ")
            .replace(PAREN_REGEX, " ")
            .trim()
            .lowercase(Locale.ROOT)

        // Move trailing articles: "legend of zelda, the" -> "the legend of zelda"
        if (s.endsWith(", the")) {
            s = "the " + s.removeSuffix(", the").trim()
        } else if (s.endsWith(", a")) {
            s = "a " + s.removeSuffix(", a").trim()
        } else if (s.endsWith(", an")) {
            s = "an " + s.removeSuffix(", an").trim()
        }

        return s
            .replace("&", " and ")
            .replace(NON_ALNUM_REGEX, " ")
            .replace(SPACE_REGEX, " ")
            .trim()
    }

    private fun regionPreferenceScore(fileName: String): Int {
        val lower = fileName.lowercase(Locale.ROOT)
        var score = 0
        when {
            lower.contains("(germany)") -> score += 110
            lower.contains("(europe)") -> score += 100
            lower.contains("(world)") -> score += 95
            lower.contains("(usa, europe)") -> score += 92
            lower.contains("(usa)") -> score += 88
            lower.contains("(uk)") || lower.contains("(australia)") -> score += 75
            lower.contains("(japan)") -> score += 30
            else -> score += 45
        }
        if (lower.contains("(rev ")) score -= 3
        if (lower.contains("(proto") || lower.contains("(beta") || lower.contains("(sample") || lower.contains("(demo")) {
            score -= 60
        }
        if (lower.contains("(unl)") || lower.contains("(pirate)") || lower.contains("(aftermarket)")) {
            score -= 40
        }
        if (lower.contains("[h") || lower.contains("[b") || lower.contains("[p") || lower.contains("[o")) {
            score -= 70
        }
        if (lower.contains("(virtual console)") || lower.contains("(retro-bit") || lower.contains("(switch")) {
            score -= 15
        }
        return score
    }

    fun buildIndexMap(entries: List<String>): Map<String, List<String>> {
        val grouped = HashMap<String, MutableList<String>>(entries.size)
        for (entry in entries) {
            val key = normalizeTitle(entry)
            if (key.isEmpty()) continue
            val list = grouped.getOrPut(key) { mutableListOf() }
            list.add(entry)
        }
        return grouped
    }

    fun findBestCover(
        romTitle: String,
        romFileName: String,
        indexByNormalizedTitle: Map<String, List<String>>
    ): String? {
        if (indexByNormalizedTitle.isEmpty()) return null

        val candidatesToTry = listOf(
            normalizeTitle(romTitle),
            normalizeTitle(romFileName)
        ).filter { it.isNotEmpty() }.distinct()

        // 1. Exact normalized title match (prefer Europe / Germany / World / USA clean boxart)
        for (key in candidatesToTry) {
            val matches = indexByNormalizedTitle[key]
            if (!matches.isNullOrEmpty()) {
                return matches.maxByOrNull { fileName: String -> regionPreferenceScore(fileName) }
            }
        }

        // 2. Also try without leading "the "
        for (key in candidatesToTry) {
            val withoutThe = key.removePrefix("the ").trim()
            if (withoutThe != key && withoutThe.isNotEmpty()) {
                val matches = indexByNormalizedTitle[withoutThe]
                if (!matches.isNullOrEmpty()) {
                    return matches.maxByOrNull { fileName: String -> regionPreferenceScore(fileName) }
                }
            }
            val withThe = "the $key"
            val matchesWithThe = indexByNormalizedTitle[withThe]
            if (!matchesWithThe.isNullOrEmpty()) {
                return matchesWithThe.maxByOrNull { fileName: String -> regionPreferenceScore(fileName) }
            }
        }

        // 3. Conservative token-overlap fallback (handles minor subtitle / punctuation differences)
        val primaryTokens = candidatesToTry.firstOrNull()
            ?.split(' ')
            ?.filter { it.length >= 2 }
            ?.toSet()
            .orEmpty()
        if (primaryTokens.isEmpty()) return null

        var bestFile: String? = null
        var bestScore = 0.0

        for ((normKey, files) in indexByNormalizedTitle) {
            val entryTokens = normKey.split(' ').filter { it.length >= 2 }.toSet()
            if (entryTokens.isEmpty()) continue
            val common = primaryTokens.count { it in entryTokens }
            if (common == 0) continue

            // Avoid matching "mario" to "mario bros" or unrelated sequels by requiring high Jaccard
            val union = (primaryTokens.size + entryTokens.size - common).toDouble()
            val jaccard = common.toDouble() / union
            if (jaccard < 0.78) continue

            val candidateFile = files.maxByOrNull { fileName: String -> regionPreferenceScore(fileName) }
                ?: continue
            val weighted = jaccard * 1000.0 + regionPreferenceScore(candidateFile)
            if (weighted > bestScore) {
                bestScore = weighted
                bestFile = candidateFile
            }
        }

        return bestFile
    }

    fun encodePathSegment(fileName: String): String {
        return URLEncoder.encode(fileName, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%28", "(")
            .replace("%29", ")")
    }
}

/**
 * Automatically fetches public NES boxart thumbnails for already-imported ROMs
 * from the open Libretro Thumbnails repository (no API key required).
 * Caches downscaled JPEG covers locally in `filesDir/covers/<romId>.jpg` to keep
 * RAM and storage usage minimal on Fire TV Stick Lite.
 */
class CoverArtManager(private val context: Context) {
    private val coversDir: File by lazy {
        File(context.filesDir, "covers").apply { mkdirs() }
    }

    private val indexCacheFile: File by lazy {
        File(coversDir, "_nes_boxarts_index.txt")
    }

    private val bitmapCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun coverFile(romId: String): File = File(coversDir, "$romId.jpg")
    private fun missFile(romId: String): File = File(coversDir, "$romId.miss")

    fun getCoverPath(romId: String): String? {
        return runCatching {
            val f = coverFile(romId)
            if (f.exists() && f.length() > 0L) f.absolutePath else null
        }.getOrNull()
    }

    fun loadCoverBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val cached = bitmapCache.get(path)
            if (cached != null && !cached.isRecycled) return@runCatching cached
            val f = File(path)
            if (!f.exists() || f.length() <= 0L) return@runCatching null
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = BitmapFactory.decodeFile(f.absolutePath, opts) ?: return@runCatching null
            bitmapCache.put(path, decoded)
            decoded
        }.getOrNull()
    }

    fun deleteCoverForRom(romId: String) {
        runCatching {
            val f = coverFile(romId)
            bitmapCache.remove(f.absolutePath)
            f.delete()
        }
        runCatching { missFile(romId).delete() }
    }

    fun clearMissMarkers() {
        runCatching {
            coversDir.listFiles()
                ?.filter { f: File -> f.isFile && f.name.endsWith(".miss") }
                ?.forEach { f: File -> f.delete() }
        }
    }

    private fun shouldAttemptFetch(romId: String, forceRetry: Boolean): Boolean {
        if (getCoverPath(romId) != null) return false
        if (forceRetry) return true
        val miss = missFile(romId)
        if (!miss.exists()) return true
        // Retry missing covers (e.g. after network hiccup or homebrew additions) after 7 days
        val ageMs = System.currentTimeMillis() - miss.lastModified()
        return ageMs > 7L * 24L * 60L * 60L * 1000L
    }

    private fun loadOrDownloadIndex(forceRefresh: Boolean): List<String> {
        val cacheValid = indexCacheFile.exists() &&
            indexCacheFile.length() > 1000L &&
            (System.currentTimeMillis() - indexCacheFile.lastModified()) < 7L * 24L * 60L * 60L * 1000L

        if (!forceRefresh && cacheValid) {
            val cached: List<String> = runCatching {
                indexCacheFile.readLines().filter { line: String -> line.isNotBlank() }
            }.getOrDefault(emptyList<String>())
            if (cached.isNotEmpty()) return cached
        }

        val conn = (URL(LIBRETRO_INDEX_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "FireNES-TV")
        }
        return try {
            val code = conn.responseCode
            check(code in 200..299) { "Cover-Index HTTP $code" }
            val parsed = ArrayList<String>(4096)
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                lines.forEach { line: String ->
                    if (line.contains(".png\"", ignoreCase = true)) {
                        val lineMatches = CoverMatcher.parseDirectoryIndex(line)
                        if (lineMatches.isNotEmpty()) parsed.addAll(lineMatches)
                    }
                }
            }
            if (parsed.isNotEmpty()) {
                runCatching {
                    indexCacheFile.writeText(parsed.joinToString("\n"))
                }
            }
            parsed
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadAndSaveCover(romId: String, remoteFileName: String): Boolean {
        val encoded = CoverMatcher.encodePathSegment(remoteFileName)
        val urls = listOf(
            RAW_GITHUB_BASE_URL + encoded,
            LIBRETRO_INDEX_URL + encoded
        )

        for (urlStr in urls) {
            val ok = runCatching {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 15_000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "FireNES-TV")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching false
                    val rawBytes = conn.inputStream.use { it.readBytes() }
                    if (rawBytes.size < 512) return@runCatching false

                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
                    val sample = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, MAX_COVER_PX)

                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                        ?: return@runCatching false

                    val scaled = if (decoded.width > MAX_COVER_PX || decoded.height > MAX_COVER_PX) {
                        val ratio = minOf(
                            MAX_COVER_PX.toFloat() / decoded.width.toFloat(),
                            MAX_COVER_PX.toFloat() / decoded.height.toFloat()
                        )
                        val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
                        val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                            if (it !== decoded) decoded.recycle()
                        }
                    } else {
                        decoded
                    }

                    val target = coverFile(romId)
                    val tmp = File(coversDir, "$romId.jpg.tmp")
                    FileOutputStream(tmp).use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
                    }
                    scaled.recycle()

                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    runCatching { missFile(romId).delete() }
                    target.exists() && target.length() > 0L
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)

            if (ok) return true
        }
        return false
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        while (width / sample > maxDim * 2 || height / sample > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    /**
     * Fetches missing boxarts for the provided ROMs sequentially (gentle on Fire TV RAM & network).
     * Calls `onCoverUpdated(romId)` immediately on `Dispatchers.Main` as each cover finishes.
     */
    suspend fun fetchMissingCovers(
        roms: List<RomEntity>,
        forceRetry: Boolean = false,
        onProgress: (current: Int, total: Int, title: String) -> Unit = { _, _, _ -> },
        onCoverUpdated: (romId: String) -> Unit = {}
    ): CoverFetchSummary = withContext(Dispatchers.IO) {
        if (forceRetry) clearMissMarkers()

        val targets = roms.filter { rom: RomEntity -> shouldAttemptFetch(rom.id, forceRetry) }
        val skipped = roms.size - targets.size
        if (targets.isEmpty()) {
            return@withContext CoverFetchSummary(
                downloadedCount = 0,
                skippedCount = skipped,
                notFoundCount = 0
            )
        }

        val indexEntries: List<String> = try {
            loadOrDownloadIndex(forceRefresh = forceRetry)
        } catch (t: Throwable) {
            return@withContext CoverFetchSummary(
                downloadedCount = 0,
                skippedCount = skipped,
                notFoundCount = 0,
                errorMessage = "Keine Internetverbindung für Cover-Bilder (${t.localizedMessage ?: "Fehler"})"
            )
        }

        if (indexEntries.isEmpty()) {
            return@withContext CoverFetchSummary(
                downloadedCount = 0,
                skippedCount = skipped,
                notFoundCount = 0,
                errorMessage = "Cover-Verzeichnis konnte nicht geladen werden."
            )
        }

        val indexMap = CoverMatcher.buildIndexMap(indexEntries)
        var downloaded = 0
        var notFound = 0

        targets.forEachIndexed { idx, rom ->
            withContext(Dispatchers.Main) {
                onProgress(idx + 1, targets.size, rom.title)
            }
            val matchedFile = CoverMatcher.findBestCover(rom.title, rom.fileName, indexMap)
            if (matchedFile != null && downloadAndSaveCover(rom.id, matchedFile)) {
                downloaded++
                withContext(Dispatchers.Main) {
                    onCoverUpdated(rom.id)
                }
            } else {
                notFound++
                runCatching { missFile(rom.id).writeText(System.currentTimeMillis().toString()) }
            }
        }

        CoverFetchSummary(
            downloadedCount = downloaded,
            skippedCount = skipped,
            notFoundCount = notFound
        )
    }

    companion object {
        private const val LIBRETRO_INDEX_URL =
            "https://thumbnails.libretro.com/Nintendo%20-%20Nintendo%20Entertainment%20System/Named_Boxarts/"
        private const val RAW_GITHUB_BASE_URL =
            "https://raw.githubusercontent.com/libretro-thumbnails/Nintendo_-_Nintendo_Entertainment_System/master/Named_Boxarts/"
        private const val MAX_COVER_PX = 400
    }
}
