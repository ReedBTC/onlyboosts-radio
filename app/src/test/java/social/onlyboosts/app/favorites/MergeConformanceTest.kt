package social.onlyboosts.app.favorites

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

/**
 * Merge.kt against the spec's 31 vectors, the site's seam and issue #37 regressions, and a differential run
 * against the site's own merge (see src/test/pc20/PROVENANCE). The JavaScript calls the Kotlin merge through a
 * bridge on localhost. Needs node and curl; skipped without them.
 */
class MergeConformanceTest {
    companion object {
        private lateinit var server: HttpServer
        private val dir = File("src/test/pc20")

        @BeforeClass @JvmStatic fun start() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { ex ->
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val answer = try {
                    val req = Json.parseToJsonElement(body).jsonObject
                    buildJsonObject { put("ok", dispatch(req["fn"]!!.jsonPrimitive.content, req["args"]!!)) }
                } catch (e: Throwable) {
                    buildJsonObject { put("error", "${e::class.simpleName}: ${e.message}") }
                }
                // Escape every non-ASCII character: a lone surrogate has no UTF-8 form and would arrive as '?'.
                val ascii = buildString {
                    for (c in answer.toString()) if (c.code < 0x80) append(c) else append("\\u").append(c.code.toString(16).padStart(4, '0'))
                }
                val bytes = ascii.toByteArray(Charsets.US_ASCII)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        @AfterClass @JvmStatic fun stop() = server.stop(0)

        private fun has(cmd: String) = try {
            ProcessBuilder(cmd, "--version").redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS)
        } catch (e: Exception) {
            false
        }

        // -- JSON both ways ------------------------------------------------------------------------------------

        private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun tag(e: JsonElement): List<String?> = e.jsonArray.map { str(it) }
        private fun tags(e: JsonElement?): List<List<String?>> = if (e == null || e is JsonNull) emptyList() else e.jsonArray.map(::tag)
        private fun strings(e: JsonElement?): List<String> = if (e == null || e is JsonNull) emptyList() else e.jsonArray.map { str(it)!! }
        private fun js(v: String?): JsonElement = if (v == null) JsonNull else JsonPrimitive(v)
        private fun js(t: List<List<String?>>?): JsonElement =
            if (t == null) JsonNull else JsonArray(t.map { tg -> JsonArray(tg.map { js(it) }) })

        private fun dispatch(fn: String, args: JsonElement): JsonElement {
            val a = args as? JsonArray
            fun s(i: Int) = str(a!![i])
            return when (fn) {
                "feedGuidOf" -> js(Merge.feedGuidOf(s(0)))
                "feedIdOf" -> js(Merge.feedIdOf(s(0)!!))
                "itemIdOf" -> js(Merge.itemIdOf(a!![0].let { if (it is JsonNull) null else tag(it) }))
                "keyOf" -> js(Merge.keyOf(s(0)!!, s(1)))
                "itemClaim" -> js(Merge.itemClaim(s(0)!!, s(1)))
                "kindOf" -> js(Merge.kindOf(s(0)))
                "kindOfTag" -> js(Merge.kindOfTag(a!![0].let { if (it is JsonNull) null else tag(it) }))
                "statedVisibility" -> js(Merge.statedVisibility(tags(a!![0])))
                "plaintextBytes" -> JsonPrimitive(Merge.plaintextBytes(s(0)!!))
                "encodePlaintext" -> JsonPrimitive(Merge.encodePlaintext(tags(a!![0])))
                "decodePlaintext" -> js(Merge.decodePlaintext(s(0)!!))
                "parseTags" -> parsedJson(Merge.parseTags(tags(a!![0])))
                "plan" -> planJson(args.jsonObject)
                else -> error("unknown fn $fn")
            }
        }

        private fun parsedJson(p: Merge.Parsed): JsonElement = buildJsonObject {
            put("entries", JsonArray(p.entries.map { e ->
                buildJsonObject {
                    put("id", e.id); put("kind", e.kind); put("medium", js(e.medium)); put("index", e.index)
                    put("feed", js(e.feed))
                    e.legacy?.let { put("legacy", it) }
                    e.favorited?.let { put("favorited", it) }
                    put("key", e.key)
                }
            }))
            put("kinds", JsonArray(p.kinds.map { js(it) }))
            put("foreign", JsonArray(p.foreign.map { f -> buildJsonObject { put("index", f.index); put("tag", JsonArray(f.tag.map { js(it) })) } }))
            put("favorited", JsonArray(p.favorited.map { (k, v) -> JsonArray(listOf(JsonPrimitive(k), JsonPrimitive(v))) }))
        }

        private fun planJson(o: JsonObject): JsonElement {
            val read = o["read"]?.takeIf { it !is JsonNull }?.jsonObject?.let {
                Merge.Read(tags(it["tags"]), str(it["content"]) ?: "")
            }
            val local = (o["local"] as? JsonArray ?: JsonArray(emptyList())).map { g ->
                val go = g.jsonObject
                Merge.LocalGroup(
                    id = str(go["id"])!!,
                    medium = str(go["medium"]),
                    items = strings(go["items"]),
                    favorited = (go["favorited"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            }
            val baseline = o["baseline"]?.takeIf { it !is JsonNull }?.jsonObject?.let {
                Merge.Baseline(strings(it["public"]), strings(it["private"]))
            }
            val mode = if (o.containsKey("mode")) str(o["mode"]) else "public"
            val r = Merge.plan(
                read = read,
                local = local,
                baseline = baseline,
                mode = mode,
                canReadPrivate = (o["canReadPrivate"] as? JsonPrimitive)?.booleanOrNull ?: true,
                userChose = (o["userChose"] as? JsonPrimitive)?.booleanOrNull ?: false,
                readPrivate = o["readPrivate"]?.takeIf { it !is JsonNull }?.let(::tags),
            )
            return buildJsonObject {
                put("publish", r.publish?.let { p ->
                    buildJsonObject {
                        put("kind", Merge.KIND); put("tags", js(p.tags)); put("content", js(p.content))
                        put("privatePlaintext", js(p.privatePlaintext))
                    }
                } ?: JsonNull)
                put("baselineIfLanded", buildJsonObject {
                    put("public", JsonArray(r.baselineIfLanded.public.map { JsonPrimitive(it) }))
                    put("private", JsonArray(r.baselineIfLanded.private.map { JsonPrimitive(it) }))
                })
            }
        }
    }

    private fun node(vararg args: String, env: Map<String, String> = emptyMap()): Pair<Int, String> {
        assumeTrue("node and curl are needed", has("node") && has("curl"))
        val pb = ProcessBuilder("node", *args).directory(dir).redirectErrorStream(true)
        pb.environment()["OB_BRIDGE"] = "http://127.0.0.1:${server.address.port}/"
        pb.environment().putAll(env)
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(10, TimeUnit.MINUTES)
        println(out.lines().takeLast(40).joinToString("\n"))
        return p.exitValue() to out
    }

    @Test fun theSpecsVectorsPass() {
        val (code, out) = node(
            "--test", "--test-reporter=spec", "spec/vectors.test.mjs",
            env = mapOf("PC20_FAVORITES_ADAPTER" to "kotlin-adapter.mjs"),
        )
        fun n(k: String) = Regex("^ℹ $k (\\d+)", RegexOption.MULTILINE).find(out)?.groupValues?.get(1)?.toInt()
        assertEquals("vectors failing:\n" + out.lines().filter { it.contains("✖") }.joinToString("\n"), 0, code)
        assertEquals(0, n("fail"))
        assertEquals(31, n("tests"))
        assertEquals(31, n("pass"))
    }

    @Test fun theSitesSeamAndIssue37RegressionsPass() {
        val (code, out) = node("seam.mjs")
        assertEquals(out, 0, code)
    }

    @Test fun matchesTheSitesMergeOnRandomLists() {
        val (code, out) = node("differential.mjs", env = System.getenv("SEED")?.let { mapOf("SEED" to it) } ?: emptyMap())
        assertEquals(out, 0, code)
    }
}
