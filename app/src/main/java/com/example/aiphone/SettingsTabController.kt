package com.example.aiphone

import android.content.SharedPreferences
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit

/**
 * 設定タブ(API キーと接続状態の確認を除く)の画面と保存処理。
 *
 * MainActivity から切り出したもの。扱う内容は、声・VAD・Gemma の設定とプロンプト、個人情報、
 * 通話の設定(終了時の扱い・録音・録音音量)、翻訳の聞こえ方、設定タブの折りたたみ、表示言語の選択、声の試聴。
 * API キーは接続確認と画面の状態に深く関わるため、MainActivity 側に残している。
 *
 * @param saveAll   API キーを含めて、設定をすべて保存する(MainActivity.savePrefs)
 * @param apiKey    入力中の API キー(試聴で使う)
 */
class SettingsTabController(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences,
    private val apiKey: () -> String,
    private val saveAll: () -> Unit,
) {
    private lateinit var spVoice: Spinner
    private lateinit var spVadStart: Spinner
    private lateinit var spVadEnd: Spinner
    private lateinit var etVadSilence: EditText
    private lateinit var spGemmaThinking: Spinner
    private lateinit var spGemmaMaxAttempts: Spinner
    private lateinit var etPrompt: EditText
    private lateinit var etGemmaChatPrompt: EditText
    private lateinit var etGemmaSummaryPrompt: EditText
    private lateinit var etPiiName: EditText
    private lateinit var etPiiKana: EditText
    private lateinit var etPiiPhone: EditText
    private lateinit var etPiiEmail: EditText
    private lateinit var etPiiAddress: EditText
    private lateinit var etPiiBirthday: EditText
    private lateinit var etPiiCompany: EditText
    private lateinit var etPiiNotes: EditText
    private lateinit var etPiiAddressKana: EditText
    private lateinit var etPiiCompanyKana: EditText
    /** 項目キー → 「許可なしで伝えてよい」チェックボックス */
    private val cbAutoPii = LinkedHashMap<String, CheckBox>()
    private lateinit var etTestLine: EditText
    private lateinit var tvVoiceState: TextView
    private lateinit var tvVoiceText: TextView
    private lateinit var btnVoiceTest: Button
    private lateinit var cbClearArmOnEnd: CheckBox
    private lateinit var cbDeleteBriefOnEnd: CheckBox
    private lateinit var cbRecordCalls: CheckBox

    private var piiStorageWarningShown = false

    /** 個人情報は入力のたびに自動保存する(入力が止まって 0.6 秒後。画面を離れるときは即保存) */
    private val piiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val piiSaveRunnable = Runnable { savePersonalInfo() }

    private fun <T : View> find(id: Int): T = activity.findViewById(id)

    fun setup() {
        bindViews()
        spVoice.adapter = ArrayAdapter(
            activity, android.R.layout.simple_spinner_dropdown_item, GeminiVoices.all.map { it.label }
        )
        spVoice.setSelection(GeminiVoices.indexOf(prefs.getString(AiCallService.KEY_VOICE, GeminiVoices.DEFAULT) ?: GeminiVoices.DEFAULT))
        spVoice.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                prefs.edit { putString(AiCallService.KEY_VOICE, GeminiVoices.all[pos].name) }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        setupVadControls()
        setupGemmaThinking()
        setupGemmaMaxAttempts()
        setupGemmaPromptEditors()
        val appLanguageCode = AppLanguage.resolvedCode(activity)
        etPrompt.setText(prefs.getString(AiCallService.KEY_PROMPT, null)
            ?.takeIf { it.isNotBlank() && !GeminiLiveSession.isLegacyDefault(it) }
            ?: GeminiLiveSession.defaultPrompt(appLanguageCode))
        loadPersonalInfo()
        etTestLine.setText(prefs.getString(AiCallService.KEY_TEST_LINE, null)?.takeIf { it.isNotBlank() }
            ?: "もしもし、お電話ありがとうございます。ご用件をお伺いします。")
        setupPiiAutoSave()
        find<Button>(R.id.btnPromptReset).setOnClickListener {
            etPrompt.setText(GeminiLiveSession.defaultPrompt(AppLanguage.resolvedCode(activity)))
        }
        btnVoiceTest.setOnClickListener { startVoiceTest() }
        find<Button>(R.id.btnVoiceStop).setOnClickListener { VoiceTester.stop() }
        setupCallOptions()
        setupTranslateOptions()
        setupSections()
    }

    private fun bindViews() {
        spVoice = find(R.id.spVoice)
        spVadStart = find(R.id.spVadStart)
        spVadEnd = find(R.id.spVadEnd)
        etVadSilence = find(R.id.etVadSilence)
        spGemmaThinking = find(R.id.spGemmaThinking)
        spGemmaMaxAttempts = find(R.id.spGemmaMaxAttempts)
        etPrompt = find(R.id.etPrompt)
        etPiiName = find(R.id.etPiiName)
        etPiiKana = find(R.id.etPiiKana)
        etPiiPhone = find(R.id.etPiiPhone)
        etPiiEmail = find(R.id.etPiiEmail)
        etPiiAddress = find(R.id.etPiiAddress)
        etPiiBirthday = find(R.id.etPiiBirthday)
        etPiiCompany = find(R.id.etPiiCompany)
        etPiiNotes = find(R.id.etPiiNotes)
        etPiiAddressKana = find(R.id.etPiiAddressKana)
        etPiiCompanyKana = find(R.id.etPiiCompanyKana)
        cbAutoPii["name"] = find(R.id.cbAutoName)
        cbAutoPii["phone"] = find(R.id.cbAutoPhone)
        cbAutoPii["email"] = find(R.id.cbAutoEmail)
        cbAutoPii["address"] = find(R.id.cbAutoAddress)
        cbAutoPii["birthday"] = find(R.id.cbAutoBirthday)
        cbAutoPii["company"] = find(R.id.cbAutoCompany)
        cbAutoPii["notes"] = find(R.id.cbAutoNotes)
        etTestLine = find(R.id.etTestLine)
        tvVoiceState = find(R.id.tvVoiceState)
        tvVoiceText = find(R.id.tvVoiceText)
        btnVoiceTest = find(R.id.btnVoiceTest)
        cbClearArmOnEnd = find(R.id.cbClearArmOnEnd)
        cbDeleteBriefOnEnd = find(R.id.cbDeleteBriefOnEnd)
        cbRecordCalls = find(R.id.cbRecordCalls)
    }

    // ---------- 通話の設定 / 翻訳の聞こえ方 ----------

    private fun setupCallOptions() {
        cbClearArmOnEnd.isChecked = prefs.getBoolean(AiCallService.KEY_CLEAR_ARM_ON_END, true)
        cbDeleteBriefOnEnd.isChecked = prefs.getBoolean(AiCallService.KEY_DELETE_BRIEF_ON_END, false)
        cbRecordCalls.isChecked = prefs.getBoolean(AiCallService.KEY_RECORD_CALLS, true)
        cbClearArmOnEnd.setOnCheckedChangeListener { _, checked ->
            prefs.edit { putBoolean(AiCallService.KEY_CLEAR_ARM_ON_END, checked) }
        }
        cbDeleteBriefOnEnd.setOnCheckedChangeListener { _, checked ->
            prefs.edit { putBoolean(AiCallService.KEY_DELETE_BRIEF_ON_END, checked) }
        }
        cbRecordCalls.setOnCheckedChangeListener { _, checked ->
            prefs.edit { putBoolean(AiCallService.KEY_RECORD_CALLS, checked) }
        }
        val sbGain = find<SeekBar>(R.id.sbRecordGain)
        val tvGain = find<TextView>(R.id.tvRecordGain)
        val savedGain = AiCallService.recordGain(prefs)
        sbGain.progress = (savedGain - CallRecorder.MIN_GAIN) / 10
        tvGain.text = "${CallRecorder.MIN_GAIN + sbGain.progress * 10}%"
        sbGain.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                val pct = CallRecorder.MIN_GAIN + progress * 10
                tvGain.text = "$pct%"
                if (fromUser) prefs.edit { putInt(AiCallService.KEY_RECORD_GAIN_V2, pct) }
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }

    private fun setupTranslateOptions() {
        val cbHear = find<CheckBox>(R.id.cbTrHearOriginal)
        val cbEcho = find<CheckBox>(R.id.cbTrEchoTarget)
        cbHear.isChecked = TranslateStore.hearOriginal(prefs)
        cbEcho.isChecked = TranslateStore.echoTarget(prefs)
        cbHear.setOnCheckedChangeListener { _, checked ->
            prefs.edit {
                putBoolean(TranslateStore.KEY_HEAR_ORIGINAL, checked)
                putBoolean(TranslateStore.KEY_MUTE_ORIGINAL, !checked)
            }
        }
        cbEcho.setOnCheckedChangeListener { _, checked ->
            prefs.edit { putBoolean(TranslateStore.KEY_ECHO_TARGET, checked) }
        }
    }

    // ---------- 設定タブの折りたたみ ----------

    private fun setupSections() {
        fun bind(headerId: Int, sectionId: Int, title: String, prefKey: String) {
            val header = find<TextView>(headerId)
            val section = find<View>(sectionId)
            val open = prefs.getBoolean(prefKey, false)
            section.visibility = if (open) View.VISIBLE else View.GONE
            header.text = AppLanguage.tr((if (open) "▼ " else "▶ ") + title, activity)
            header.setOnClickListener {
                val nowOpen = section.visibility != View.VISIBLE
                section.visibility = if (nowOpen) View.VISIBLE else View.GONE
                header.text = AppLanguage.tr((if (nowOpen) "▼ " else "▶ ") + title, activity)
                prefs.edit { putBoolean(prefKey, nowOpen) }
            }
        }
        bind(R.id.headerSectionPersonal, R.id.sectionPersonal, "個人情報", "settings_section_personal")
        bind(R.id.headerSectionPrep, R.id.sectionPrep, "準備", "settings_section_prep")
        bind(R.id.headerSectionCall, R.id.sectionCall, "通話", "settings_section_call")
        bind(R.id.headerSectionTranslate, R.id.sectionTranslate, "翻訳", "settings_section_translate")
    }

    // ---------- 表示言語 ----------

    fun setupLanguageSelector() {
        val spinner = find<Spinner>(R.id.spinnerLanguage)
        val languageOptions = AppLanguage.options
        spinner.adapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_dropdown_item,
            languageOptions.map { AppLanguage.localizeLanguageOption(it.code, activity) },
        )
        val selected = AppLanguage.selectedCode(activity)
        spinner.setSelection(languageOptions.indexOfFirst { it.code == selected }.coerceAtLeast(0), false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = languageOptions.getOrNull(position)?.code ?: return
                if (chosen != AppLanguage.selectedCode(activity)) {
                    // 言語切替で Activity を再生成する前に、編集中のプロンプト等を保存する。
                    saveAll()
                    prefs.edit { putString(AppLanguage.PREF_KEY, chosen) }
                    activity.recreate()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    // ---------- 声の試聴 ----------

    private fun startVoiceTest() {
        saveAll()
        val key = apiKey()
        when {
            key.isBlank() -> { tvVoiceState.text = AppLanguage.tr("先に Gemini API キーを設定してください", activity); return }
            AiSessionManager.running.get() -> { tvVoiceState.text = AppLanguage.tr("AI通話中は試聴できません", activity); return }
            VoiceTester.running.get() -> return
        }
        val voice = GeminiVoices.all[spVoice.selectedItemPosition].name
        val prompt = PersonalInfo.fillName(prefs, etPrompt.text.toString().ifBlank { GeminiLiveSession.defaultPrompt(AppLanguage.resolvedCode(activity)) })
        val line = etTestLine.text.toString().ifBlank { "もしもし" }
        tvVoiceText.text = ""
        tvVoiceText.visibility = View.GONE
        btnVoiceTest.isEnabled = false
        VoiceTester.start(
            apiKey = key, prompt = prompt, voice = voice, testLine = line,
            onText = { t ->
                activity.runOnUiThread {
                    tvVoiceText.visibility = View.VISIBLE
                    tvVoiceText.append(t)
                }
            },
            onState = { st -> activity.runOnUiThread { tvVoiceState.text = AppLanguage.tr(st, activity) } },
            onFinished = { activity.runOnUiThread { btnVoiceTest.isEnabled = true } },
            languageCode = AppLanguage.resolvedCode(activity)
        )
    }

    // ---------- VAD / Gemma ----------

    /** 音声検出(VAD)の設定。変更するとすぐ保存し、次の通話から反映される */
    private fun setupVadControls() {
        val vad = VadSettings.load(prefs)
        fun bind(sp: Spinner, key: String, current: Int) {
            sp.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, VadSettings.SENSITIVITY_LABELS.map { AppLanguage.tr(it, activity) })
            sp.setSelection(current)
            sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    prefs.edit { putInt(key, pos) }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        bind(spVadStart, AiCallService.KEY_VAD_START, vad.startSensitivity)
        bind(spVadEnd, AiCallService.KEY_VAD_END, vad.endSensitivity)
        etVadSilence.setText(vad.silenceMs.toString())
        etVadSilence.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { saveVadSilence() }
        })
        etVadSilence.setOnFocusChangeListener { _, focused ->
            if (!focused) {
                // 範囲外・空欄は有効な値に直して表示する
                saveVadSilence()
                etVadSilence.setText(VadSettings.load(prefs).silenceMs.toString())
            }
        }
    }

    private fun saveVadSilence() {
        val n = etVadSilence.text.toString().trim().toIntOrNull() ?: return
        prefs.edit {
            putInt(
                AiCallService.KEY_VAD_SILENCE_MS,
                n.coerceIn(VadSettings.MIN_SILENCE_MS, VadSettings.MAX_SILENCE_MS)
            )
        }
    }

    /** Gemma(準備タブ)の思考レベル。変更するとすぐ保存し、次の送信・まとめから反映される */
    private fun setupGemmaThinking() {
        spGemmaThinking.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, GemmaClient.THINKING_LABELS.map { AppLanguage.tr(it, activity) })
        spGemmaThinking.setSelection(GemmaClient.THINKING_LEVELS.indexOf(GemmaClient.thinkingFromPrefs(prefs)).coerceAtLeast(0))
        spGemmaThinking.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                prefs.edit { putString(AiCallService.KEY_GEMMA_THINKING, GemmaClient.THINKING_LEVELS[pos]) }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun setupGemmaMaxAttempts() {
        val labels = (GemmaClient.MIN_MAX_ATTEMPTS..GemmaClient.MAX_MAX_ATTEMPTS).map { n -> when (AppLanguage.resolvedCode(activity)) { "en" -> "$n attempts"; "zh-CN" -> "$n 次"; "zh-TW" -> "$n 次"; "ko" -> "${n}회"; "es" -> "$n intentos"; else -> "${n}回" } }
        spGemmaMaxAttempts.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, labels)
        val cur = GemmaClient.maxAttemptsFromPrefs(prefs)
        spGemmaMaxAttempts.setSelection((cur - GemmaClient.MIN_MAX_ATTEMPTS).coerceIn(0, labels.size - 1))
        spGemmaMaxAttempts.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val n = pos + GemmaClient.MIN_MAX_ATTEMPTS
                prefs.edit { putInt(AiCallService.KEY_GEMMA_MAX_ATTEMPTS, n) }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    /** Gemma 用の2種類のプロンプトを設定画面で編集し、入力中も保存する。 */
    private fun setupGemmaPromptEditors() {
        etGemmaChatPrompt = find(R.id.etGemmaChatPrompt)
        etGemmaSummaryPrompt = find(R.id.etGemmaSummaryPrompt)
        val languageCode = AppLanguage.resolvedCode(activity)

        val savedChat = prefs.getString(AiCallService.KEY_GEMMA_CHAT_PROMPT, null)
        etGemmaChatPrompt.setText(
            savedChat?.takeIf { it.isNotBlank() && !GemmaClient.isDefaultChatPrompt(it) }
                ?: GemmaClient.defaultChatPrompt(languageCode)
        )
        val savedSummary = prefs.getString(AiCallService.KEY_GEMMA_SUMMARY_PROMPT, null)
        etGemmaSummaryPrompt.setText(
            savedSummary?.takeIf { it.isNotBlank() && !GemmaClient.isDefaultSummaryPrompt(it) }
                ?: GemmaClient.defaultSummaryPrompt(languageCode)
        )

        find<Button>(R.id.btnGemmaChatPromptReset).setOnClickListener {
            etGemmaChatPrompt.setText(GemmaClient.defaultChatPrompt(AppLanguage.resolvedCode(activity)))
        }
        find<Button>(R.id.btnGemmaSummaryPromptReset).setOnClickListener {
            etGemmaSummaryPrompt.setText(GemmaClient.defaultSummaryPrompt(AppLanguage.resolvedCode(activity)))
        }

        etGemmaChatPrompt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val value = s?.toString().orEmpty()
                prefs.edit {
                    putString(AiCallService.KEY_GEMMA_CHAT_PROMPT,
                        if (value.isBlank() || GemmaClient.isDefaultChatPrompt(value)) "" else value)
                }
            }
        })
        etGemmaSummaryPrompt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val value = s?.toString().orEmpty()
                prefs.edit {
                    putString(AiCallService.KEY_GEMMA_SUMMARY_PROMPT,
                        if (value.isBlank() || GemmaClient.isDefaultSummaryPrompt(value)) "" else value)
                }
            }
        })
    }

    // ---------- 個人情報 ----------

    private fun loadPersonalInfo() {
        val pii = PersonalInfo.load(prefs)
        if (PersonalInfo.lastLoadHadError && !piiStorageWarningShown) {
            piiStorageWarningShown = true
            Toast.makeText(activity, AppLanguage.tr("保存済み個人情報の一部を安全に読み込み・移行できません。元データを空欄で上書きしないよう、該当欄の再入力まで保存を保留します。", activity), Toast.LENGTH_LONG).show()
        }
        etPiiName.setText(pii.name)
        etPiiKana.setText(pii.kana)
        etPiiPhone.setText(pii.phone)
        etPiiEmail.setText(pii.email)
        etPiiAddress.setText(pii.address)
        etPiiBirthday.setText(pii.birthday)
        etPiiCompany.setText(pii.company)
        etPiiNotes.setText(pii.notes)
        etPiiAddressKana.setText(pii.addressKana)
        etPiiCompanyKana.setText(pii.companyKana)
        cbAutoPii.forEach { (k, cb) -> cb.isChecked = k in pii.autoAllow }
    }

    private fun setupPiiAutoSave() {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                piiHandler.removeCallbacks(piiSaveRunnable)
                piiHandler.postDelayed(piiSaveRunnable, 600)
            }
        }
        listOf(
            etPiiName, etPiiKana, etPiiPhone, etPiiEmail, etPiiAddress, etPiiBirthday,
            etPiiCompany, etPiiNotes, etPiiAddressKana, etPiiCompanyKana,
        ).forEach { it.addTextChangedListener(watcher) }
        cbAutoPii.values.forEach { cb -> cb.setOnCheckedChangeListener { _, _ -> savePersonalInfo() } }
    }

    fun savePersonalInfo() {
        piiHandler.removeCallbacks(piiSaveRunnable)
        val saved = PersonalInfo.save(
            prefs,
            PersonalInfo.Fields(
                name = etPiiName.text.toString().trim(),
                kana = etPiiKana.text.toString().trim(),
                phone = etPiiPhone.text.toString().trim(),
                email = etPiiEmail.text.toString().trim(),
                address = etPiiAddress.text.toString().trim(),
                birthday = etPiiBirthday.text.toString().trim(),
                company = etPiiCompany.text.toString().trim(),
                notes = etPiiNotes.text.toString().trim(),
                addressKana = etPiiAddressKana.text.toString().trim(),
                companyKana = etPiiCompanyKana.text.toString().trim(),
                autoAllow = cbAutoPii.filterValues { it.isChecked }.keys.toSet(),
            ),
        )
        if (saved) {
            piiStorageWarningShown = false
        } else if (!piiStorageWarningShown) {
            piiStorageWarningShown = true
            Toast.makeText(activity, AppLanguage.tr("個人情報を安全に保存できませんでした。既存データを保護するため保存を中止しました。", activity), Toast.LENGTH_LONG).show()
        }
    }

    // ---------- 保存 ----------

    /** API キー以外の設定をまとめて保存する(API キーは MainActivity.savePrefs が保存する) */
    fun save() {
        prefs.edit {
            putBoolean(AiCallService.KEY_CLEAR_ARM_ON_END, cbClearArmOnEnd.isChecked)
            putBoolean(AiCallService.KEY_DELETE_BRIEF_ON_END, cbDeleteBriefOnEnd.isChecked)
            putBoolean(AiCallService.KEY_RECORD_CALLS, cbRecordCalls.isChecked)
            // 既定のままなら空で保存し、将来の既定プロンプト更新に追従させる
            putString(AiCallService.KEY_PROMPT, etPrompt.text.toString().let {
                if (GeminiLiveSession.isLegacyDefault(it) || it.isBlank()) "" else it
            })
            if (::etGemmaChatPrompt.isInitialized) {
                val value = etGemmaChatPrompt.text.toString()
                putString(AiCallService.KEY_GEMMA_CHAT_PROMPT,
                    if (value.isBlank() || GemmaClient.isDefaultChatPrompt(value)) "" else value)
            }
            if (::etGemmaSummaryPrompt.isInitialized) {
                val value = etGemmaSummaryPrompt.text.toString()
                putString(AiCallService.KEY_GEMMA_SUMMARY_PROMPT,
                    if (value.isBlank() || GemmaClient.isDefaultSummaryPrompt(value)) "" else value)
            }
            // 個人情報は入力のたびに自動保存する(savePersonalInfo)
            putString(AiCallService.KEY_VOICE, GeminiVoices.all[spVoice.selectedItemPosition].name)
            putString(AiCallService.KEY_TEST_LINE, etTestLine.text.toString())
        }
    }
}
