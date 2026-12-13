package com.maen.almustashar

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * شاشة إدارة مزوّدات الذكاء الاصطناعي:
 * - بطاقة «تلقائي» في الأعلى: النظام يجرّب المزوّدات المفعّلة بترتيب الأولوية (Gemini أولاً).
 * - كل مزوّد: الضغط عليه يفتح قائمة منسدلة بنماذجه المحفوظة؛ الضغط على نموذج يفحصه فعلياً،
 *   فإن نجح (أخضر) يُعتمد، وإن فشل (أحمر) لا يُعتمد.
 * - لا يُفعَّل أي مزوّد إلا بعد فحص حقيقي ناجح.
 * - الرابط يقبل الصيغة المتعارفة https://host/api/v1 أو الرابط الكامل.
 * المفاتيح تُحفظ محلياً على جهاز المستخدم فقط.
 */
class AIProviderSettingsActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private var expandedId: String? = null
    private var modelFilter: String = ""
    private var verifyJob: Job? = null

    private val GREEN = 0xFF2E7D32.toInt()
    private val RED = 0xFFC62828.toInt()
    private val GRAY = 0xFF9E9E9E.toInt()
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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
                    expandedId = null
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
        verifyEnabledProviders()
    }

    override fun onPause() {
        super.onPause()
        verifyJob?.cancel()
    }

    // فحص خلفي للمزوّدات المفعّلة: يحدّث النقطة (أخضر = يقدّم الخدمة فعلاً، أحمر = لا يعمل)
    private fun verifyEnabledProviders() {
        verifyJob?.cancel()
        verifyJob = lifecycleScope.launch {
            val snapshot = AIProviderStore.all(this@AIProviderSettingsActivity).filter { it.isReady }
            var changed = false
            for (p in snapshot) {
                val r = AIProviderModels.testProvider(p, p.model)
                val cur = AIProviderStore.all(this@AIProviderSettingsActivity)
                    .firstOrNull { it.id == p.id } ?: continue
                if (cur.verified != r.ok) {
                    AIProviderStore.upsert(this@AIProviderSettingsActivity, cur.copy(verified = r.ok))
                    changed = true
                }
            }
            if (changed) renderList()
        }
    }

    private fun renderList() {
        container.removeAllViews()
        container.addView(buildAutoCard())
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
            try {
                container.addView(buildProviderRow(p, inflater))
            } catch (e: Exception) {
                container.addView(TextView(this).apply {
                    text = "${p.name}: تعذّر عرض البطاقة (${e.javaClass.simpleName})"
                    setPadding(0, 16, 0, 16)
                })
            }
        }
    }

    // ===== بطاقة الوضع التلقائي (أول عنصر في القائمة) =====
    private fun buildAutoCard(): View {
        val auto = AIProviderStore.autoMode(this)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFFE8EAF6.toInt())
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        texts.addView(TextView(this).apply {
            text = "⚡ تلقائي (حسب الأولوية)"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF1A237E.toInt())
        })
        texts.addView(TextView(this).apply {
            text = if (auto)
                "يجرّب النظام المزوّدات المفعّلة بالتسلسل: Gemini أولاً ثم الأعلى أولوية، وينتقل للتالي عند الفشل."
            else
                "الوضع اليدوي: يُستخدم المزوّد المعتمد (★) وحده. فعّل التلقائي للعودة للتسلسل."
            textSize = 12f
            setTextColor(0xFF616161.toInt())
        })
        val sw = Switch(this)
        sw.isChecked = auto
        sw.setOnCheckedChangeListener { _, checked ->
            AIProviderStore.setAutoMode(this, checked)
            renderList()
        }
        card.addView(texts)
        card.addView(sw)
        return card
    }

    // ===== بطاقة مزوّد واحد =====
    private fun buildProviderRow(p: AIProvider, inflater: LayoutInflater): View {
        val row = inflater.inflate(R.layout.item_ai_provider, container, false)
        val chosen = !AIProviderStore.autoMode(this) && AIProviderStore.activeId(this) == p.id

        val baseName = if (p.builtIn) "${p.name} (مدمج)" else p.name
        row.findViewById<TextView>(R.id.tvProviderName)?.text = if (chosen) "$baseName ★" else baseName

        val verifiedTxt = when (p.verified) {
            true -> " • ✓ مؤكَّد"
            false -> " • ✗ لا يعمل"
            null -> ""
        }
        row.findViewById<TextView>(R.id.tvProviderModel)?.text =
            "${p.model} • ${if (p.type == AIProviderType.GEMINI) "Gemini" else "OpenAI"} • أولوية ${p.priority}$verifiedTxt"
        row.findViewById<TextView>(R.id.tvProviderKey)?.text =
            if (p.apiKey.isBlank()) "لا يوجد مفتاح — أضف مفتاحاً ليعمل" else "المفتاح: ${p.maskedKey}"

        // النقطة: أخضر = مؤكَّد يعمل، أحمر = فشل الفحص، رمادي = لم يُفحص
        val status = row.findViewById<View>(R.id.vStatus)
        if (status != null) {
            val color = when (p.verified) { true -> GREEN; false -> RED; null -> GRAY }
            ViewCompat.setBackgroundTintList(status, ColorStateList.valueOf(color))
            status.alpha = if (p.enabled) 1f else 0.35f
        }

        // التفعيل لا ينجح إلا بعد فحص حقيقي
        val sw = row.findViewById<Switch>(R.id.swEnabled)
        sw?.isChecked = p.enabled
        sw?.setOnCheckedChangeListener { _, checked ->
            if (p.enabled == checked) return@setOnCheckedChangeListener
            if (!checked) {
                AIProviderStore.upsert(this, p.copy(enabled = false))
                renderList()
            } else {
                sw.isEnabled = false
                row.findViewById<TextView>(R.id.tvProviderModel)?.text = "جارٍ التحقق من أن المزوّد يعمل…"
                lifecycleScope.launch {
                    val r = AIProviderModels.testProvider(p, p.model)
                    val cur = AIProviderStore.all(this@AIProviderSettingsActivity)
                        .firstOrNull { it.id == p.id } ?: p
                    if (r.ok) {
                        AIProviderStore.upsert(this@AIProviderSettingsActivity, cur.copy(enabled = true, verified = true))
                        Toast.makeText(this@AIProviderSettingsActivity, "تم التفعيل ✓ ${r.message}", Toast.LENGTH_SHORT).show()
                    } else {
                        AIProviderStore.upsert(this@AIProviderSettingsActivity, cur.copy(enabled = false, verified = false))
                        Toast.makeText(this@AIProviderSettingsActivity, "تعذّر التفعيل: ${r.message}", Toast.LENGTH_LONG).show()
                    }
                    renderList()
                }
            }
        }

        val main = row.findViewById<View>(R.id.rowMain)
        val panel = row.findViewById<LinearLayout>(R.id.panelModels)
        main?.setOnClickListener {
            if (expandedId == p.id) expandedId = null else { expandedId = p.id; modelFilter = "" }
            renderList()
        }
        main?.setOnLongClickListener {
            confirmDelete(p)
            true
        }
        if (panel != null && expandedId == p.id) {
            panel.visibility = View.VISIBLE
            buildPanel(p, panel)
        }
        return row
    }

    // ===== اللوحة المنسدلة: قائمة نماذج المزوّد مع حالة كل نموذج =====
    private fun buildPanel(p: AIProvider, panel: LinearLayout) {
        panel.removeAllViews()
        val models = p.models.orEmpty()
        val status = p.modelStatus.orEmpty()

        fun smallBtn(label: String, onClick: () -> Unit): Button {
            val b = Button(this)
            b.text = label
            b.textSize = 11f
            b.minWidth = 0
            b.minimumWidth = 0
            b.setOnClickListener { onClick() }
            b.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(4) }
            return b
        }

        val btnRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow1.addView(smallBtn("🔄 تحديث قائمة النماذج") { refreshModels(p) })
        btnRow1.addView(smallBtn("✏️ تعديل") { showProviderDialog(p) })
        panel.addView(btnRow1)

        val btnRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow2.addView(smallBtn("★ استخدام هذا المزوّد فقط (يدوي)") {
            AIProviderStore.setActiveId(this, p.id)
            AIProviderStore.setAutoMode(this, false)
            Toast.makeText(this, "تم اعتماد ${p.name} — الوضع اليدوي", Toast.LENGTH_SHORT).show()
            renderList()
        })
        if (!p.builtIn) btnRow2.addView(smallBtn("🗑 حذف") { confirmDelete(p) })
        panel.addView(btnRow2)

        if (models.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "لا توجد قائمة نماذج محفوظة. اضغط «تحديث قائمة النماذج» لجلبها من المنصة."
                textSize = 12f
                setTextColor(0xFF757575.toInt())
                setPadding(0, dp(8), 0, 0)
            })
            return
        }

        panel.addView(TextView(this).apply {
            text = "النماذج (${models.size}) — اضغط نموذجاً لفحصه؛ الأخضر يعمل ويُعتمد، الأحمر لا يعمل، الرمادي لم يُفحص"
            textSize = 12f
            setTextColor(0xFF424242.toInt())
            setPadding(0, dp(8), 0, dp(4))
        })

        val ordered = models.sortedWith(
            compareBy<String>({ if (it == p.model) 0 else 1 }, { when (status[it]) { true -> 0; null -> 1; false -> 2 } })
        )

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun fill() {
            listBox.removeAllViews()
            val q = modelFilter.trim()
            val shown = ordered.filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
            for (m in shown.take(30)) listBox.addView(buildModelRow(p, m, status[m]))
            if (shown.isEmpty()) {
                listBox.addView(TextView(this).apply { text = "لا نتائج"; textSize = 12f; setTextColor(GRAY) })
            } else if (shown.size > 30) {
                listBox.addView(TextView(this).apply {
                    text = "… و${shown.size - 30} نموذج آخر — استخدم البحث"
                    textSize = 12f
                    setTextColor(GRAY)
                })
            }
        }

        if (models.size > 8) {
            val etFilter = EditText(this)
            etFilter.hint = "🔍 بحث في النماذج"
            etFilter.textSize = 13f
            etFilter.setSingleLine(true)
            etFilter.setText(modelFilter)
            etFilter.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    modelFilter = s?.toString().orEmpty()
                    fill()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
            panel.addView(etFilter)
        }
        panel.addView(listBox)
        fill()
    }

    private fun buildModelRow(p: AIProvider, m: String, st: Boolean?): View {
        val dotColor = when (st) { true -> GREEN; false -> RED; null -> GRAY }
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val dot = View(this)
        dot.layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        val name = TextView(this)
        name.text = if (m == p.model) "✓ $m" else m
        name.textSize = 13f
        name.setTextColor(0xFF212121.toInt())
        if (m == p.model) name.setTypeface(null, Typeface.BOLD)
        name.layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
        }
        val action = TextView(this)
        action.text = "فحص"
        action.textSize = 12f
        action.setTextColor(0xFF1A237E.toInt())
        r.addView(dot)
        r.addView(name)
        r.addView(action)
        r.setOnClickListener { testModel(p, m, action) }
        return r
    }

    // فحص نموذج: إن نجح يُعتمد ويصبح أخضر، وإن فشل يصبح أحمر ولا يُعتمد
    private fun testModel(p: AIProvider, model: String, label: TextView) {
        label.text = "…"
        lifecycleScope.launch {
            val r = AIProviderModels.testProvider(p, model)
            val cur = AIProviderStore.all(this@AIProviderSettingsActivity)
                .firstOrNull { it.id == p.id } ?: return@launch
            val st = (cur.modelStatus ?: emptyMap()).toMutableMap()
            st[model] = r.ok
            var upd = cur.copy(modelStatus = st)
            if (r.ok) upd = upd.copy(model = model, verified = true)
            AIProviderStore.upsert(this@AIProviderSettingsActivity, upd)
            Toast.makeText(
                this@AIProviderSettingsActivity,
                if (r.ok) "تم اعتماد $model ✓ ${r.message}" else "لا يعمل: ${r.message}",
                Toast.LENGTH_LONG
            ).show()
            renderList()
        }
    }

    private fun refreshModels(p: AIProvider) {
        Toast.makeText(this, "جارٍ جلب النماذج…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val list = AIProviderModels.fetch(p)
            if (list.isEmpty()) {
                Toast.makeText(
                    this@AIProviderSettingsActivity,
                    "لم تُعِد المنصة أي نماذج — تحقق من المفتاح والرابط",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                val cur = AIProviderStore.all(this@AIProviderSettingsActivity)
                    .firstOrNull { it.id == p.id } ?: p
                AIProviderStore.upsert(this@AIProviderSettingsActivity, cur.copy(models = list))
                Toast.makeText(this@AIProviderSettingsActivity, "تم جلب ${list.size} نموذج", Toast.LENGTH_SHORT).show()
            }
            renderList()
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
                if (expandedId == p.id) expandedId = null
                renderList()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ===== حوار الإضافة/التعديل =====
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

        // قائمة النماذج المجلوبة تُحفظ مع المزوّد لتظهر كقائمة منسدلة تحته
        var fetchedModels: List<String>? = existing?.models
        // آخر فحص تم داخل الحوار: (اسم الموديل، النتيجة)
        var lastTest: Pair<String, Boolean>? = null

        fun applyModelList(list: List<String>) {
            if (list.isEmpty()) return
            val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, list)
            etModel.setAdapter(adapter)
            etModel.threshold = 0
        }

        if (existing != null) {
            etName.setText(existing.name)
            spType.setSelection(if (existing.type == AIProviderType.GEMINI) 1 else 0)
            // نعرض الرابط الأساسي المتعارف عليه (…/v1) بدل الرابط الكامل
            etEndpoint.setText(
                if (existing.type == AIProviderType.OPENAI) AIProviderModels.openAiBase(existing.endpoint)
                else existing.endpoint
            )
            etModel.setText(existing.model)
            etKey.setText(existing.apiKey)
            etPriority.setText(existing.priority.toString())
            cbEnabled.isChecked = existing.enabled
            fetchedModels?.let { applyModelList(it) }
        } else {
            etPriority.setText("50")
            cbEnabled.isChecked = true
        }

        fun typeNow(): AIProviderType =
            if (spType.selectedItemPosition == 1) AIProviderType.GEMINI else AIProviderType.OPENAI

        fun currentProvider(): AIProvider = AIProvider(
            id = existing?.id ?: "_tmp",
            name = etName.text.toString().trim(),
            type = typeNow(),
            endpoint = etEndpoint.text.toString().trim(),
            model = etModel.text.toString().trim(),
            apiKey = etKey.text.toString().trim(),
            enabled = cbEnabled.isChecked,
            priority = etPriority.text.toString().trim().toIntOrNull() ?: 50,
            builtIn = existing?.builtIn ?: false
        )

        btnFetch?.setOnClickListener {
            val p = currentProvider()
            if (p.endpoint.isBlank() || p.apiKey.isBlank()) {
                Toast.makeText(this, "أدخل الرابط والمفتاح أولاً", Toast.LENGTH_LONG).show()
            } else {
                btnFetch.isEnabled = false
                btnFetch.text = "…"
                tvStatus?.text = "جارٍ الجلب…"
                lifecycleScope.launch {
                    val list = AIProviderModels.fetch(p)
                    btnFetch.isEnabled = true
                    btnFetch.text = "جلب"
                    if (list.isEmpty()) {
                        tvStatus?.text = "لم تُعِد المنصة أي نماذج — تحقق من المفتاح/الرابط"
                    } else {
                        fetchedModels = list
                        applyModelList(list)
                        tvStatus?.text = "تم جلب ${list.size} نموذج وستُحفظ تحت المزوّد — اضغط الحقل للاختيار"
                        etModel.showDropDown()
                    }
                }
            }
        }

        btnTest?.setOnClickListener {
            val p = currentProvider()
            val m = etModel.text.toString().trim()
            if (p.endpoint.isBlank() || p.apiKey.isBlank() || m.isBlank()) {
                Toast.makeText(this, "أكمل الرابط والموديل والمفتاح أولاً", Toast.LENGTH_LONG).show()
            } else {
                btnTest.isEnabled = false
                btnTest.text = "…"
                tvStatus?.text = "جارٍ الاختبار…"
                lifecycleScope.launch {
                    val r = AIProviderModels.testProvider(p, m)
                    btnTest.isEnabled = true
                    btnTest.text = "اختبار"
                    lastTest = m to r.ok
                    tvStatus?.text = r.message
                    tvStatus?.setTextColor(if (r.ok) GREEN else RED)
                }
            }
        }

        // الحفظ داخل دالة تُرجع true عند النجاح فقط، فلا يُغلق الحوار ولا تضيع المدخلات عند نقص حقل
        fun trySave(): Boolean {
            val endpointIn = etEndpoint.text.toString().trim()
            val model = etModel.text.toString().trim()
            val key = etKey.text.toString().trim()
            val priority = etPriority.text.toString().trim().toIntOrNull() ?: 50
            val type = typeNow()

            if (endpointIn.isBlank() || model.isBlank()) {
                Toast.makeText(this, "الرابط واسم الموديل مطلوبان", Toast.LENGTH_LONG).show()
                return false
            }
            if (!endpointIn.startsWith("http")) {
                Toast.makeText(this, "الرابط يجب أن يبدأ بـ http", Toast.LENGTH_LONG).show()
                return false
            }
            // اسم تلقائي من عنوان المنصة إن تُرك الاسم فارغاً
            var name = etName.text.toString().trim()
            if (name.isBlank()) {
                name = try {
                    android.net.Uri.parse(endpointIn).host.orEmpty().removePrefix("www.").removePrefix("api.")
                } catch (_: Exception) { "" }
                if (name.isBlank()) name = "مزوّد مخصص"
            }

            fun norm(t: AIProviderType, e: String): String =
                if (t == AIProviderType.OPENAI) AIProviderModels.openAiBase(e) else e.trim().trimEnd('/')

            val endpoint = norm(type, endpointIn)
            val connChanged = existing == null ||
                existing.apiKey != key ||
                existing.type != type ||
                norm(existing.type, existing.endpoint) != endpoint
            val modelChanged = existing == null || existing.model != model

            val tested = lastTest
            val verifiedKnown: Boolean? = when {
                tested != null && tested.first == model -> tested.second
                !connChanged && !modelChanged -> existing?.verified
                else -> null
            }

            val wantEnabled = cbEnabled.isChecked
            // لا يُفعَّل المزوّد إلا إن ثبت أنه يعمل
            val needsVerify = wantEnabled && verifiedKnown != true && key.isNotBlank()

            val id = existing?.id ?: ("custom_" + System.currentTimeMillis())
            val provider = AIProvider(
                id = id,
                name = name,
                type = type,
                endpoint = endpoint,
                model = model,
                apiKey = key,
                enabled = wantEnabled && !needsVerify && key.isNotBlank(),
                priority = priority,
                builtIn = existing?.builtIn ?: false,
                models = fetchedModels ?: existing?.models,
                modelStatus = if (connChanged) null else existing?.modelStatus,
                verified = verifiedKnown
            )
            AIProviderStore.upsert(this, provider)
            expandedId = id
            renderList()

            if (needsVerify) {
                Toast.makeText(this, "تم الحفظ — جارٍ التحقق من أن المزوّد يعمل قبل التفعيل…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val r = AIProviderModels.testProvider(provider, model)
                    val cur = AIProviderStore.all(this@AIProviderSettingsActivity)
                        .firstOrNull { it.id == id } ?: provider
                    AIProviderStore.upsert(
                        this@AIProviderSettingsActivity,
                        cur.copy(enabled = r.ok, verified = r.ok)
                    )
                    Toast.makeText(
                        this@AIProviderSettingsActivity,
                        if (r.ok) "تم التفعيل ✓ ${r.message}" else "حُفظ معطّلاً — لا يعمل: ${r.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    renderList()
                }
            } else {
                Toast.makeText(this, "تم الحفظ", Toast.LENGTH_SHORT).show()
            }
            return true
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "إضافة مزوّد" else "تعديل المزوّد")
            .setView(view)
            .setPositiveButton("حفظ", null)
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (trySave()) dialog.dismiss()
            }
        }
        dialog.show()
    }
}
