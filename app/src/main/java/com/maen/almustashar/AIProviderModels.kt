package com.maen.almustashar

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object AIProviderModels {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

        /**
     * يوحّد نقطة نهاية OpenAI المتوافقة إلى جذر يصلح لإلحاق /models أو /chat/completions:
     * - يقبل رابطاً كاملاً ينتهي بـ /chat/completions أو /completions ويقتطعه
     * - يقبل رابطاً ينتهي بـ /v1 كما هو (لا يكرر v1 ولا يحذفه)
     * - يقبل جذراً بلا v1 ويتركه كما هو
     */
    fun openAiBase(endpoint: String): String {
        var e = endpoint.trim().trimEnd('/')
        e = e.removeSuffix("/chat/completions")
        e = e.removeSuffix("/completions")
        return e.trimEnd('/')
    }

    fun geminiBase(endpoint: String): String = endpoint.trim().trimEnd('/')

    suspend fun fetch(provider: AIProvider): List<String> = withContext(Dispatchers.IO) {
        try {
            when (provider.type) {
                AIProviderType.GEMINI -> fetchGemini(provider)
                AIProviderType.OPENAI -> fetchOpenAi(provider)
            }
        } catch (_: Exception) { emptyList() }
    }

    data class TestResult(val ok: Boolean, val message: String, val latencyMs: Long)

    suspend fun testProvider(provider: AIProvider, model: String): TestResult = withContext(Dispatchers.IO) {
        if (model.isBlank()) return@withContext TestResult(false, "اختر نموذجاً أولاً", 0)
        if (provider.apiKey.isBlank()) return@withContext TestResult(false, "المفتاح فارغ", 0)
        val t0 = System.currentTimeMillis()
        try {
            val ok = when (provider.type) {
                AIProviderType.GEMINI -> testGemini(provider, model)
                AIProviderType.OPENAI -> testOpenAi(provider, model)
            }
            val dt = System.currentTimeMillis() - t0
            if (ok) TestResult(true, "يعمل (${dt}ms)", dt) else TestResult(false, "لا يعمل (${dt}ms)", dt)
        } catch (ex: Exception) {
            TestResult(false, "خطأ: ${ex.message}", System.currentTimeMillis() - t0)
        }
    }

    private fun testOpenAi(p: AIProvider, model: String): Boolean {
        val base = openAiBase(p.endpoint)
        val root = JsonObject()
        root.addProperty("model", model)
        root.addProperty("max_tokens", 1)
        val messages = com.google.gson.JsonArray()
        val msg = JsonObject()
        msg.addProperty("role", "user")
        msg.addProperty("content", "hi")
        messages.add(msg)
        root.add("messages", messages)
        val req = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${p.apiKey}")
            .header("Content-Type", "application/json")
            .post(root.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(req).execute().use { it.isSuccessful }
    }

    private fun testGemini(p: AIProvider, model: String): Boolean {
        val base = geminiBase(p.endpoint)
        val url = "$base/models/$model:generateContent?key=${p.apiKey}"
        val root = JsonObject()
        val contents = com.google.gson.JsonArray()
        val c0 = JsonObject()
        val parts = com.google.gson.JsonArray()
        val pt = JsonObject()
        pt.addProperty("text", "hi")
        parts.add(pt)
        c0.add("parts", parts)
        contents.add(c0)
        root.add("contents", contents)
        val req = Request.Builder().url(url).header("Content-Type", "application/json")
            .post(root.toString().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(req).execute().use { it.isSuccessful }
    }

    private fun fetchOpenAi(p: AIProvider): List<String> {
        if (p.apiKey.isBlank()) return emptyList()
        val base = openAiBase(p.endpoint)
        val req = Request.Builder()
            .url("$base/models")
            .header("Authorization", "Bearer ${p.apiKey}")
            .header("Accept", "application/json")
            .get().build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            val root = JsonParser.parseString(body)
            if (!root.isJsonObject) return emptyList()
            val obj = root.asJsonObject
            val arr = obj.getAsJsonArray("data") ?: obj.getAsJsonArray("models") ?: return emptyList()
            val out = ArrayList<String>(arr.size())
            for (el in arr) {
                if (el.isJsonObject) {
                    val o = el.asJsonObject
                    val id = o.get("id")?.asString ?: o.get("name")?.asString
                    if (!id.isNullOrBlank()) out.add(id)
                } else if (el.isJsonPrimitive) {
                    val s = el.asString
                    if (s.isNotBlank()) out.add(s)
                }
            }
            out.distinct().sorted()
        }
    }

    private fun fetchGemini(p: AIProvider): List<String> {
        if (p.apiKey.isBlank()) return emptyList()
        val base = geminiBase(p.endpoint)
        val url = if (base.contains("?")) "$base&key=${p.apiKey}" else "$base?key=${p.apiKey}"
        val req = Request.Builder().url(url).header("Accept", "application/json").get().build()
        return http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            val root: JsonObject = JsonParser.parseString(body).asJsonObject
            val arr = root.getAsJsonArray("models") ?: return emptyList()
            val out = ArrayList<String>(arr.size())
            for (el in arr) {
                if (!el.isJsonObject) continue
                val o = el.asJsonObject
                val name = o.get("name")?.asString ?: continue
                val methods = o.getAsJsonArray("supportedGenerationMethods")
                val supportsGenerate = methods == null || methods.any { it.isJsonPrimitive && it.asString == "generateContent" }
                if (!supportsGenerate) continue
                val id = name.removePrefix("models/")
                if (id.isNotBlank()) out.add(id)
            }
            out.distinct().sorted()
        }
    }
}
