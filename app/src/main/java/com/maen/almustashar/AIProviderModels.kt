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
        .readTimeout(40, TimeUnit.SECONDS)
        .build()

    /**
     * يرجع الرابط الأساسي بالصيغة المتعارفة (مثل https://coarena.ai/api/v1)
     * سواء أدخل المستخدم الرابط الأساسي أو الرابط الكامل (…/chat/completions أو …/models).
     */
    fun openAiBase(endpoint: String): String {
        var e = endpoint.trim().trimEnd('/')
        for (suffix in listOf("/chat/completions", "/completions", "/models")) {
            if (e.endsWith(suffix, ignoreCase = true)) {
                e = e.dropLast(suffix.length)
                break
            }
        }
        return e.trimEnd('/')
    }

    /** رابط قائمة نماذج Gemini: ينتهي دائماً بـ /models */
    fun geminiBase(endpoint: String): String {
        val b = endpoint.trim().trimEnd('/')
        return if (b.endsWith("/models")) b else "$b/models"
    }

    suspend fun fetch(provider: AIProvider): List<String> = withContext(Dispatchers.IO) {
        try {
            when (provider.type) {
                AIProviderType.GEMINI -> fetchGemini(provider)
                AIProviderType.OPENAI -> fetchOpenAi(provider)
            }
        } catch (_: Exception) { emptyList() }
    }

    data class TestResult(val ok: Boolean, val message: String, val latencyMs: Long)

    /** فحص حقيقي: يرسل طلباً فعلياً ويتأكد أن المنصة أعادت ردّاً صالحاً */
    suspend fun testProvider(provider: AIProvider, model: String): TestResult = withContext(Dispatchers.IO) {
        if (model.isBlank()) return@withContext TestResult(false, "اختر نموذجاً أولاً", 0)
        if (provider.apiKey.isBlank()) return@withContext TestResult(false, "المفتاح فارغ", 0)
        if (provider.endpoint.isBlank()) return@withContext TestResult(false, "الرابط فارغ", 0)
        val t0 = System.currentTimeMillis()
        try {
            val (ok, err) = when (provider.type) {
                AIProviderType.GEMINI -> testGemini(provider, model)
                AIProviderType.OPENAI -> testOpenAi(provider, model)
            }
            val dt = System.currentTimeMillis() - t0
            if (ok) TestResult(true, "يعمل (${dt}ms)", dt) else TestResult(false, err, dt)
        } catch (ex: Exception) {
            TestResult(false, "خطأ اتصال: ${ex.message ?: ex.javaClass.simpleName}", System.currentTimeMillis() - t0)
        }
    }

    private fun errMsg(code: Int, body: String): String {
        if (body.trimStart().startsWith("<")) return "HTTP $code: محجوب من الشبكة/البوابة"
        val detail = try {
            val o = JsonParser.parseString(body).asJsonObject
            val e = o.get("error")
            when {
                e == null -> ""
                e.isJsonObject -> e.asJsonObject.get("message")?.asString.orEmpty()
                else -> e.asString
            }
        } catch (_: Exception) { body.take(100) }
        return "HTTP $code" + if (detail.isNotBlank()) ": ${detail.take(120)}" else ""
    }

    private fun testOpenAi(p: AIProvider, model: String): Pair<Boolean, String> {
        val base = openAiBase(p.endpoint)
        val root = JsonObject()
        root.addProperty("model", model)
        val messages = com.google.gson.JsonArray()
        val msg = JsonObject()
        msg.addProperty("role", "user")
        msg.addProperty("content", "Reply with the single word: ok")
        messages.add(msg)
        root.add("messages", messages)
        val req = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${p.apiKey}")
            .header("Content-Type", "application/json")
            .post(root.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Pair(false, errMsg(resp.code, body))
            } else {
                val valid = try {
                    val n = JsonParser.parseString(body).asJsonObject.getAsJsonArray("choices")?.size() ?: 0
                    n > 0
                } catch (_: Exception) { false }
                if (valid) Pair(true, "") else Pair(false, "ردّ غير صالح من المنصة")
            }
        }
    }

    private fun testGemini(p: AIProvider, model: String): Pair<Boolean, String> {
        val base = geminiBase(p.endpoint)
        val url = "$base/$model:generateContent?key=${p.apiKey}"
        val root = JsonObject()
        val contents = com.google.gson.JsonArray()
        val c0 = JsonObject()
        val parts = com.google.gson.JsonArray()
        val pt = JsonObject()
        pt.addProperty("text", "Reply with the single word: ok")
        parts.add(pt)
        c0.add("parts", parts)
        contents.add(c0)
        root.add("contents", contents)
        val req = Request.Builder().url(url).header("Content-Type", "application/json")
            .post(root.toString().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                Pair(false, errMsg(resp.code, body))
            } else {
                val valid = try {
                    val n = JsonParser.parseString(body).asJsonObject.getAsJsonArray("candidates")?.size() ?: 0
                    n > 0
                } catch (_: Exception) { false }
                if (valid) Pair(true, "") else Pair(false, "ردّ غير صالح من المنصة")
            }
        }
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
        val url = "$base?pageSize=1000&key=${p.apiKey}"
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
