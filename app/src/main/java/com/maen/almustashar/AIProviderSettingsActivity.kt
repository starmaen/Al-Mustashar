package com.maen.almustashar

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * شاشة إدارة مزوّدات الذكاء الاصطناعي:
 * - عرض كل المزوّدات (المدمجة والمضافة) مع حالتها ومفتاحها المقنّع.
 * - إضافة مزوّد جديد (أي منصة متوافقة مع OpenAI أو Gemini) بمفتاح API خاص بالمستخدم.
 * - تعديل / تفعيل / تعطيل / حذف / استعادة الافتراضيات.
 * المفاتيح تُحفظ محلياً على جهاز المستخدم فقط (SharedPreferences) ولا تُرسل لأي خادم.
 */
class AIProviderSettingsActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_providers)

        container = findViewById(R.id.containerProviders)

        findViewById<Button>(R.id.btnAddProvider)?.setOnClickListener {
            showProviderDialog(null)
        }

        findViewById<Button>(R.id.btnResetProviders)?.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("استعادة الافتراضيات")
                .setMessage("سيُعاد ضبط قائمة المزوّدات إلى الافتراضية، وتُفقد أي إضافات أو مفاتيح أدخلتها. هل تريد المتابعة؟")
                .setPositiveButton("نعم") { _, _ ->
                    AIProviderStore.resetToDefaults(this)
                    renderList()
                    Toast.makeText(this, "تمت استعادة الافتراضيات", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        renderList()
    }

    private fun renderList() {
        container.removeAllViews()
        val list = AIProviderStore.all(this).sortedBy { it.priority }
        if (list.isEmpty()) {
            val tv = TextView(this)
            tv.text = "لا توجد مزوّدات. أضف مزوّداً جديداً للبدء."
            tv.setPadding(0, 24, 0, 24)
            container.addView(tv)
            return
        }
        val inflater = LayoutInflater.from(this)
        for (p in list) {
            val row = inflater.inflate(R.layout.item_ai_provider, container, false)
            row.findViewById<TextView>(R.id.tvProviderName)?.text =
                if (p.builtIn) "${p.name} (مدمج)" else p.name
            row.findViewById<TextView>(R.id.tvProviderModel)?.text =
                "${p.model} • ${if (p.type == AIProviderType.GEMINI) "Gemini" else "OpenAI"} • أولوية ${p.priority}"
            row.findViewById<TextView>(R.id.tvProviderKey)?.text =
                if (p.apiKey.isBlank()) "لا يوجد مفتاح — أضف مفتاحاً ليعمل" else "المفتاح: ${p.maskedKey}"

            val status = row.findViewById<View>(R.id.vStatus)
            status?.alpha = if (p.isReady) 1f else 0.25f

            val sw = row.findViewById<Switch>(R.id.swEnabled)
            sw?.isChecked = p.enabled
            sw?.setOnCheckedChangeListener { _, checked ->
                if (p.enabled != checked) {
                    AIProviderStore.upsert(this, p.copy(enabled = checked))
                    renderList()
                }
            }

            row.setOnClickListener { showProviderDialog(p) }
            row.setOnLongClickListener {
                confirmDelete(p)
                true
            }

            container.addView(row)
        }
    }

    private fun confirmDelete(p: AIProvider) {
        if (p.builtIn) {
            Toast.makeText(this, "المزوّد المدمج يُعطّل ولا يُحذف", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("حذف المزوّد")
            .setMessage("هل تريد حذف «${p.name}»؟")
            .setPositiveButton("حذف") { _, _ ->
                AIProviderStore.remove(this, p.id)
                renderList()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showProviderDialog(existing: AIProvider?) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_ai_provider, null)
                val etName = view.findViewById<EditText>(R.id.etProviderName)
        val spType = view.findViewById<Spinner>(R.id.spProviderType)
        val etEndpoint = view.findViewById<EditText>(R.id.etProviderEndpoint)
                val etModel = view.findViewById<AutoCompleteTextView>(R.id.etProviderModel)
        val etKey = view.findViewById<EditText>(R.id.etProviderKey)
        val etPriority = view.findViewById<EditText>(R.id.etProviderPriority)
        val cbEnabled = view.findViewById<CheckBox>(R.id.cbProviderEnabled)
        val btnFetch = view.findViewById<Button>(R.id.btnFetchModels)
        val btnTest = view.findViewById<Button>(R.id.btnTestProvider)
        val tvStatus = view.findViewById<TextView>(R.id.tvTestStatus)

        val types = listOf("OpenAI متوافق", "Google Gemini")
        spType.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, types)

                var fetchedModels: List<String> = existing?.models ?: emptyList()

        if (existing != null) {
            etName.setText(existing.name)
            spType.setSelection(if (existing.type == AIProviderType.GEMINI) 1 else 0)
            etEndpoint.setText(existing.endpoint)
            etModel.setText(existing.model)
            etKey.setText(existing.apiKey)
            etPriority.setText(existing.priority.toString())
            cbEnabled.isChecked = existing.enabled
            if (existing.models.isNotEmpty()) {
                applyModelList(existing.models)
            }
                } else {
            etPriority.setText("50")
            cbEnabled.isChecked = true
        }

                fun currentProvider(): AIProvider = AIProvider(
            id = existing?.id ?: "_tmp",
            name = etName.text.toString().trim(),
            type = if (spType.selectedItemPosition == 1) AIProviderType.GEMINI else AIProviderType.OPENAI,
            endpoint = etEndpoint.text.toString().trim(),
            model = etModel.text.toString().trim(),
            apiKey = etKey.text.toString().trim(),
            enabled = cbEnabled.isChecked,
            priority = etPriority.text.toString().trim().toIntOrNull() ?: 50,
            builtIn = existing?.builtIn ?: false
        )

                fun applyModelList(list: List<String>) {
            if (list.isEmpty()) return
            val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, list)
            etModel.setAdapter(adapter)
            etModel.threshold = 0
        }

                btnFetch?.setOnClickListener {
            val p = currentProvider()
            if (p.endpoint.isBlank() || p.apiKey.isBlank()) {
                Toast.makeText(this, "أدخل نقطة النهاية والمفتاح أولاً", Toast.LENGTH_LONG).show()
            } else {
                btnFetch.isEnabled = false
                btnFetch.text = "…"
                tvStatus?.text = "جارٍ الجلب…"
                lifecycleScope.launch {
                    val list = AIProviderModels.fetch(p)
                    btnFetch.isEnabled = true
                    btnFetch.text = "جلب"
                    if (list.isEmpty()) {
                        tvStatus?.text = "لم تُعِد المنصة أي نماذج — تحقق من المفتاح/نقطة النهاية"
                    } else {
                        fetchedModels = list
                        applyModelList(list)
                        if (existing != null) {
                            AIProviderStore.setModels(this@AIProviderSettingsActivity, existing.id, list)
                        }
                        tvStatus?.text = "تم جلب ${list.size} نموذج — اضغط الحقل للاختيار"
                        etModel.showDropDown()
                    }
                }
            }
        }

        btnTest?.setOnClickListener {
            val p = currentProvider()
            val m = etModel.text.toString().trim()
            if (p.endpoint.isBlank() || p.apiKey.isBlank() || m.isBlank()) {
                Toast.makeText(this, "أكمل الحقول الثلاثة أولاً", Toast.LENGTH_LONG).show()
            } else {
                btnTest.isEnabled = false
                btnTest.text = "…"
                tvStatus?.text = "جارٍ الاختبار…"
                lifecycleScope.launch {
                    val r = AIProviderModels.testProvider(p, m)
                    btnTest.isEnabled = true
                    btnTest.text = "اختبار"
                    tvStatus?.text = r.message
                    tvStatus?.setTextColor(if (r.ok) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
                }
            }
        }

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "إضافة مزوّد" else "تعديل المزوّد")
            .setView(view)
            .setPositiveButton("حفظ") { _, _ ->
                val name = etName.text.toString().trim()
                val endpoint = etEndpoint.text.toString().trim()
                val model = etModel.text.toString().trim()
                val key = etKey.text.toString().trim()
                val priority = etPriority.text.toString().trim().toIntOrNull() ?: 50
                val type = if (spType.selectedItemPosition == 1) AIProviderType.GEMINI else AIProviderType.OPENAI

                if (name.isBlank() || endpoint.isBlank() || model.isBlank()) {
                    Toast.makeText(this, "الاسم ونقطة النهاية واسم الموديل مطلوبة", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (!endpoint.startsWith("http")) {
                    Toast.makeText(this, "نقطة النهاية يجب أن تبدأ بـ http", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }

                                val id = existing?.id ?: ("custom_" + System.currentTimeMillis())
                val provider = AIProvider(
                    id = id,
                    name = name,
                    type = type,
                    endpoint = endpoint,
                    model = model,
                    apiKey = key,
                    enabled = cbEnabled.isChecked,
                    priority = priority,
                    builtIn = existing?.builtIn ?: false,
                    models = fetchedModels
                )
                lifecycleScope.launch {
                    tvStatus?.text = "جارٍ اختبار المزوّد قبل الحفظ…"
                    val r = AIProviderModels.testProvider(provider, model)
                    tvStatus?.text = r.message
                    tvStatus?.setTextColor(if (r.ok) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
                    if (!r.ok) {
                        Toast.makeText(this@AIProviderSettingsActivity, "لم يُحفظ: فشل الاختبار — ${r.message}", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    AIProviderStore.upsert(this@AIProviderSettingsActivity, provider)
                    renderList()
                    Toast.makeText(this@AIProviderSettingsActivity, "نجح الاختبار وتم الحفظ", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }
}
