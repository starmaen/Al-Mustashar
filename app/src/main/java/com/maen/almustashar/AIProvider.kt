package com.maen.almustashar

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * نوع بروتوكول المزوّد:
 * - GEMINI: نقطة نهاية Google Generative Language (بنية contents/parts)
 * - OPENAI: أي مزوّد متوافق مع OpenAI (/chat/completions + messages)
 */
enum class AIProviderType { GEMINI, OPENAI }

/**
 * مزوّد ذكاء اصطناعي واحد قابل للتهيئة من داخل التطبيق.
 * لا مفاتيح مكتوبة في الكود: المفتاح يُدخله المستخدم ويُحفظ محلياً على جهازه.
 */
data class AIProvider(
    val id: String,
    val name: String,
    val type: AIProviderType,
    val endpoint: String,
    val model: String,
    val apiKey: String,
    val enabled: Boolean = true,
        val priority: Int = 100,
    val builtIn: Boolean = false,
    /** النماذج التي جلبتها هذه المنصة (تُحفظ مع المزوّد) */
    val models: List<String> = emptyList()
) {
    /** جاهز للاستخدام: مفعّل + مفتاح + نقطة نهاية + موديل */
    val isReady: Boolean
        get() = enabled && apiKey.isNotBlank() && endpoint.isNotBlank() && model.isNotBlank()

    /** عرض مقنّع للمفتاح حتى لا يظهر كاملاً على الشاشة */
    val maskedKey: String
        get() = when {
            apiKey.isBlank() -> "—"
            apiKey.length <= 8 -> "••••"
            else -> apiKey.take(4) + "••••" + apiKey.takeLast(4)
        }
}

/**
 * مخزن المزوّدات: SharedPreferences محلية + كاش في الذاكرة.
 * الافتراضيات تُبنى من BuildConfig (GitHub Secrets) كي يبقى التطبيق يعمل بلا إعداد،
 * ويستطيع المستخدم إضافة/تعديل/تعطيل أي مزوّد من الشاشة الجديدة.
 */
object AIProviderStore {
    private const val PREFS = "ai_providers_prefs"
    private const val KEY_LIST = "providers_json"
    private const val KEY_ACTIVE = "active_provider_id"

    private val gson = Gson()

    @Volatile
    private var cache: List<AIProvider>? = null

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private inline fun safeBuild(block: () -> String): String =
        try { block() } catch (_: Throwable) { "" }

    /** المزوّدات الافتراضية المبنية على مفاتيح BuildConfig */
    fun defaults(): List<AIProvider> = listOf(
        AIProvider(
            id = "gemini",
            name = "Google Gemini",
            type = AIProviderType.GEMINI,
            endpoint = "https://generativelanguage.googleapis.com/v1beta/models",
            model = "gemini-2.5-flash",
            apiKey = safeBuild { BuildConfig.GEMINI_API_KEY },
            priority = 10,
            builtIn = true
        ),
        AIProvider(
            id = "deepseek",
            name = "DeepSeek (OpenCode Zen)",
            type = AIProviderType.OPENAI,
            endpoint = "https://opencode.ai/inference/openai/v1/chat/completions",
            model = "deepseek-v4.1-flash-free",
            apiKey = safeBuild { BuildConfig.OPENCODE_ZEN_API_KEY },
            priority = 20,
            builtIn = true
        ),
        AIProvider(
            id = "openrouter",
            name = "OpenRouter",
            type = AIProviderType.OPENAI,
            endpoint = "https://openrouter.ai/api/v1/chat/completions",
            model = "google/gemma-4-31b-it:free",
            apiKey = safeBuild { BuildConfig.OPENROUTER_API_KEY },
            priority = 30,
            builtIn = true
        ),
        AIProvider(
            id = "groq",
            name = "Groq",
            type = AIProviderType.OPENAI,
            endpoint = "https://api.groq.com/openai/v1/chat/completions",
            model = "llama-3.1-8b-instant",
            apiKey = safeBuild { BuildConfig.GROQ_API_KEY },
            priority = 40,
            builtIn = true
        )
    )

    /** كل المزوّدات (من التخزين أو الافتراضيات) */
    @Synchronized
    fun all(ctx: Context): List<AIProvider> {
        cache?.let { return it }
        val raw = prefs(ctx).getString(KEY_LIST, null)
        val list: List<AIProvider> = if (raw.isNullOrBlank()) {
            defaults()
        } else {
            try {
                val t = object : TypeToken<List<AIProvider>>() {}.type
                val parsed: List<AIProvider>? = gson.fromJson(raw, t)
                if (parsed.isNullOrEmpty()) defaults() else parsed
            } catch (_: Exception) {
                defaults()
            }
        }
        cache = list
        return list
    }

    /** المزوّدات الجاهزة للاستخدام مرتبة بالأولوية (الأصغر أولاً) */
    fun ready(ctx: Context): List<AIProvider> =
        all(ctx).filter { it.isReady }.sortedBy { it.priority }

    @Synchronized
    fun save(ctx: Context, list: List<AIProvider>) {
        cache = list
        prefs(ctx).edit().putString(KEY_LIST, gson.toJson(list)).apply()
    }

    /** إضافة أو تحديث مزوّد بنفس المعرّف */
    @Synchronized
    fun upsert(ctx: Context, provider: AIProvider) {
        val list = all(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == provider.id }
        if (idx >= 0) list[idx] = provider else list.add(provider)
        save(ctx, list)
    }

    /** حذف مزوّد مخصّص (المزوّدات المدمجة تُعطّل ولا تُحذف) */
        /** تحديث قائمة نماذج المزوّد مع الحفاظ على بقية بياناته */
    @Synchronized
    fun setModels(ctx: Context, id: String, models: List<String>) {
        val list = all(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            list[idx] = list[idx].copy(models = models)
            save(ctx, list)
        }
    }

    @Synchronized
    fun remove(ctx: Context, id: String) {
        val list = all(ctx).filterNot { it.id == id && !it.builtIn }
        save(ctx, list)
    }

    /** استعادة الافتراضيات (يمسح تخصيصات المستخدم) */
    @Synchronized
    fun resetToDefaults(ctx: Context) {
        cache = null
        prefs(ctx).edit().remove(KEY_LIST).apply()
    }

    fun activeId(ctx: Context): String? = prefs(ctx).getString(KEY_ACTIVE, null)

    fun setActiveId(ctx: Context, id: String?) {
        prefs(ctx).edit().apply {
            if (id == null) remove(KEY_ACTIVE) else putString(KEY_ACTIVE, id)
        }.apply()
    }
}
