package com.kanso.remote

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Ergonomic mobile remote & voice controller for KansoTV.
 * Responsive across all screen sizes (WindowInsets + weight/scroll fallback),
 * features a Trackpad/D-Pad hybrid and Gemini-style Voice Orb overlay.
 */
class MainActivity : Activity() {

    private lateinit var rootContainer: View
    private lateinit var statusPill: View
    private lateinit var statusDot: View
    private lateinit var tvStatus: TextView
    private lateinit var btnIpSettings: View

    private lateinit var btnVoice: View
    private lateinit var tvVoiceResult: TextView
    private lateinit var voiceOverlay: View
    private lateinit var voiceOrbView: VoiceOrbView
    private lateinit var tvOrbStatus: TextView
    private lateinit var tvOrbTranscript: TextView
    private lateinit var btnCancelVoice: View

    private lateinit var modeTrackpad: View
    private lateinit var modeDpad: View
    private lateinit var trackpadTouchArea: TrackpadDeckView

    private lateinit var searchSheet: View
    private lateinit var etCommandText: EditText

    private lateinit var adbClient: AdbTcpClient
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var awaitingPermission = false
    private var awaitingSpeechFallback = false
    private var isTrackpadMode = true
    private var currentState = AdbTcpClient.ConnectionState.DISCONNECTED

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }
    private val idleAnimators = ArrayList<ObjectAnimator>(5)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupEdgeToEdgeInsets()

        isTrackpadMode = prefs.getBoolean(KEY_TRACKPAD, true)
        applyPadMode(animate = false)

        adbClient = AdbTcpClient(this) { state, _ ->
            currentState = state
            renderConnectionState(state)
        }

        setupTopControls()
        setupVoiceControls()
        setupTrackpadAndDpad()
        setupRemoteButtons()
        setupSearchSheet()
        setupTactilePressEffects()
        startIdleVoiceAnimations()
    }

    override fun onStart() {
        super.onStart()
        awaitingPermission = false
        awaitingSpeechFallback = false
        startAutoConnect(forceScan = false)
    }

    override fun onStop() {
        super.onStop()
        if (isListening) {
            closeVoiceOverlay(cancelRecognizer = true)
        }
        if (!awaitingPermission && !awaitingSpeechFallback) {
            adbClient.disconnect()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        for (anim in idleAnimators) anim.cancel()
        idleAnimators.clear()
        voiceOrbView.stopAnimation()
        speechRecognizer?.destroy()
        speechRecognizer = null
        adbClient.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            voiceOverlay.visibility == View.VISIBLE -> closeVoiceOverlay(cancelRecognizer = true)
            searchSheet.visibility == View.VISIBLE -> closeSearchSheet()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        awaitingPermission = false
        if (requestCode == REQ_RECORD_AUDIO &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            startVoiceListening()
        } else if (requestCode == REQ_RECORD_AUDIO) {
            showToast("ต้องอนุญาตไมโครโฟนเพื่อใช้คำสั่งเสียง")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        awaitingSpeechFallback = false
        if (requestCode == REQ_SPEECH_FALLBACK && resultCode == RESULT_OK) {
            val matches = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                handleSpokenText(spoken)
            }
        }
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.root_container)
        statusPill = findViewById(R.id.status_pill)
        statusDot = findViewById(R.id.status_dot)
        tvStatus = findViewById(R.id.tv_status)
        btnIpSettings = findViewById(R.id.btn_ip_settings)

        btnVoice = findViewById(R.id.btn_voice)
        tvVoiceResult = findViewById(R.id.tv_voice_result)
        voiceOverlay = findViewById(R.id.voice_overlay)
        voiceOrbView = findViewById(R.id.voice_orb_view)
        tvOrbStatus = findViewById(R.id.tv_orb_status)
        tvOrbTranscript = findViewById(R.id.tv_orb_transcript)
        btnCancelVoice = findViewById(R.id.btn_cancel_voice)

        modeTrackpad = findViewById(R.id.mode_trackpad)
        modeDpad = findViewById(R.id.mode_dpad)
        trackpadTouchArea = findViewById(R.id.trackpad_touch_area)

        searchSheet = findViewById(R.id.search_sheet)
        etCommandText = findViewById(R.id.et_command_text)
    }

    private fun setupEdgeToEdgeInsets() {
        rootContainer.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
            insets
        }
    }

    private fun startAutoConnect(forceScan: Boolean) {
        val saved = prefs.getString(KEY_HOST, getString(R.string.default_host))
            ?: getString(R.string.default_host)
        val parsed = VoiceCommandParser.parseHostPort(saved)
        val host = parsed?.first ?: "192.168.0.104"
        val port = parsed?.second ?: 5555

        adbClient.connectAuto(host, port, forceScan = forceScan) { discoveredIp ->
            prefs.edit().putString(KEY_HOST, "$discoveredIp:$port").apply()
        }
    }

    private fun setupTopControls() {
        statusPill.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (currentState == AdbTcpClient.ConnectionState.DISCONNECTED ||
                currentState == AdbTcpClient.ConnectionState.TV_BUSY
            ) {
                startAutoConnect(forceScan = false)
            }
        }

        btnIpSettings.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            showIpSettingsDialog()
        }
    }

    private fun showIpSettingsDialog() {
        val current = prefs.getString(KEY_HOST, getString(R.string.default_host))
            ?: getString(R.string.default_host)
        val input = EditText(this).apply {
            setText(current)
            hint = getString(R.string.ip_dialog_hint)
            setSingleLine(true)
        }

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.ip_dialog_title))
            .setView(input)
            .setPositiveButton("เชื่อมต่อ") { _, _ ->
                val parsed = VoiceCommandParser.parseHostPort(input.text.toString())
                if (parsed == null) {
                    showToast("รูปแบบ IP:Port ไม่ถูกต้อง")
                } else {
                    prefs.edit().putString(KEY_HOST, "${parsed.first}:${parsed.second}").apply()
                    startAutoConnect(forceScan = false)
                }
            }
            .setNeutralButton("ค้นหาอัตโนมัติ") { _, _ ->
                startAutoConnect(forceScan = true)
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    private fun setupVoiceControls() {
        btnVoice.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (isListening) {
                closeVoiceOverlay(cancelRecognizer = true)
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) {
                awaitingPermission = true
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
                return@setOnClickListener
            }
            startVoiceListening()
        }

        btnCancelVoice.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            closeVoiceOverlay(cancelRecognizer = true)
        }

        voiceOrbView.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (isListening) {
                speechRecognizer?.stopListening()
            } else {
                closeVoiceOverlay(cancelRecognizer = true)
            }
        }
    }

    private fun startVoiceListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            launchSpeechIntentFallback()
            return
        }

        openVoiceOverlay()

        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isListening = true
                        tvOrbStatus.text = getString(R.string.voice_listening)
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        voiceOrbView.updateRms(rmsdB)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        isListening = false
                        if (error == SpeechRecognizer.ERROR_CLIENT) return
                        tvOrbStatus.text = "ไม่ได้ยินเสียง ลองพูดใหม่อีกครั้ง"
                        mainHandler.postDelayed({
                            if (!isListening && voiceOverlay.visibility == View.VISIBLE) {
                                closeVoiceOverlay(cancelRecognizer = false)
                            }
                        }, 900L)
                    }
                    override fun onResults(results: Bundle?) {
                        isListening = false
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                        if (!spoken.isNullOrBlank()) {
                            tvOrbTranscript.text = "\"$spoken\""
                            handleSpokenText(spoken)
                            mainHandler.postDelayed({
                                closeVoiceOverlay(cancelRecognizer = false)
                            }, 550L)
                        } else {
                            closeVoiceOverlay(cancelRecognizer = false)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                        if (!partial.isNullOrBlank()) {
                            tvOrbTranscript.text = "\"$partial\""
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun openVoiceOverlay() {
        mainHandler.removeCallbacksAndMessages(null)
        tvOrbStatus.text = getString(R.string.voice_listening)
        tvOrbTranscript.text = "\"...\""
        voiceOverlay.animate().cancel()
        voiceOverlay.alpha = 0f
        voiceOverlay.scaleX = 0.94f
        voiceOverlay.scaleY = 0.94f
        voiceOverlay.visibility = View.VISIBLE
        voiceOverlay.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        voiceOrbView.startAnimation()
    }

    private fun closeVoiceOverlay(cancelRecognizer: Boolean) {
        isListening = false
        if (cancelRecognizer) {
            speechRecognizer?.cancel()
        }
        voiceOverlay.animate().cancel()
        if (voiceOverlay.visibility != View.VISIBLE) {
            voiceOrbView.stopAnimation()
            return
        }
        voiceOverlay.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(170L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                voiceOrbView.stopAnimation()
                voiceOverlay.visibility = View.GONE
                voiceOverlay.alpha = 1f
                voiceOverlay.scaleX = 1f
                voiceOverlay.scaleY = 1f
            }
            .start()
    }

    private fun launchSpeechIntentFallback() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
        }
        try {
            awaitingSpeechFallback = true
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_SPEECH_FALLBACK)
        } catch (_: Throwable) {
            awaitingSpeechFallback = false
            showToast("มือถือเครื่องนี้ไม่มีบริการแปลงเสียงพูด")
        }
    }

    private fun handleSpokenText(spoken: String) {
        when (val cmd = VoiceCommandParser.parse(spoken)) {
            is VoiceCommandParser.RemoteCommand.Key -> {
                tvOrbStatus.text = cmd.displayLabel
                tvVoiceResult.text = "\"$spoken\" → ${cmd.displayLabel}"
                sendKey(cmd.keyCode, cmd.repeat)
            }
            is VoiceCommandParser.RemoteCommand.Shell -> {
                tvOrbStatus.text = cmd.displayLabel
                tvVoiceResult.text = "\"$spoken\" → ${cmd.displayLabel}"
                sendShell(cmd.cmd)
            }
            is VoiceCommandParser.RemoteCommand.Unmatched -> {
                etCommandText.setText(cmd.rawText)
                tvOrbStatus.text = "เปิดช่องค้นหา YouTube"
                tvVoiceResult.text = "\"${cmd.rawText}\" — กด 'พิมพ์ / ค้นหา YouTube'"
                mainHandler.postDelayed({ openSearchSheet() }, 580L)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTrackpadAndDpad() {
        findViewById<View>(R.id.btn_switch_to_dpad).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            isTrackpadMode = false
            prefs.edit().putBoolean(KEY_TRACKPAD, false).apply()
            applyPadMode(animate = true)
        }

        findViewById<View>(R.id.btn_switch_to_trackpad).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            isTrackpadMode = true
            prefs.edit().putBoolean(KEY_TRACKPAD, true).apply()
            applyPadMode(animate = true)
        }

        // Edge tap icons inside Trackpad mode
        bindKeyButton(R.id.pad_up, KeyEvent.KEYCODE_DPAD_UP)
        bindKeyButton(R.id.pad_down, KeyEvent.KEYCODE_DPAD_DOWN)
        bindKeyButton(R.id.pad_left, KeyEvent.KEYCODE_DPAD_LEFT)
        bindKeyButton(R.id.pad_right, KeyEvent.KEYCODE_DPAD_RIGHT)

        // Swipe gesture surface inside Trackpad mode
        val swipeThresholdPx = 34f * resources.displayMetrics.density
        val tapSlopPx = 14f * resources.displayMetrics.density
        var downX = 0f
        var downY = 0f
        var swiped = false

        trackpadTouchArea.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    downX = event.x
                    downY = event.y
                    swiped = false
                    trackpadTouchArea.updateFingerGlow(event.x, event.y, true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    trackpadTouchArea.updateFingerGlow(event.x, event.y, true)
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (abs(dx) >= swipeThresholdPx || abs(dy) >= swipeThresholdPx) {
                        swiped = true
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (abs(dx) > abs(dy)) {
                            sendKey(if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                        } else {
                            sendKey(if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP)
                        }
                        downX = event.x
                        downY = event.y
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    trackpadTouchArea.updateFingerGlow(-1f, -1f, false)
                    if (!swiped && hypot(event.x - downX, event.y - downY) <= tapSlopPx) {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        sendKey(KeyEvent.KEYCODE_DPAD_CENTER)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    trackpadTouchArea.updateFingerGlow(-1f, -1f, false)
                    true
                }
                else -> false
            }
        }
    }

    private fun applyPadMode(animate: Boolean) {
        val showView = if (isTrackpadMode) modeTrackpad else modeDpad
        val hideView = if (isTrackpadMode) modeDpad else modeTrackpad
        showView.animate().cancel()
        hideView.animate().cancel()
        hideView.visibility = View.GONE
        hideView.alpha = 1f
        hideView.scaleX = 1f
        hideView.scaleY = 1f

        if (!animate) {
            showView.alpha = 1f
            showView.scaleX = 1f
            showView.scaleY = 1f
            showView.visibility = View.VISIBLE
            return
        }

        showView.alpha = 0f
        showView.scaleX = 0.96f
        showView.scaleY = 0.96f
        showView.visibility = View.VISIBLE
        showView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(190L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun setupRemoteButtons() {
        bindShellButton(R.id.btn_tv, VoiceCommandParser.CMD_TV)
        bindShellButton(R.id.btn_youtube, VoiceCommandParser.CMD_YOUTUBE)
        bindShellButton(R.id.btn_home, VoiceCommandParser.CMD_HOME)
        bindShellButton(R.id.btn_settings, VoiceCommandParser.CMD_SETTINGS)
        bindShellButton(R.id.btn_browser, VoiceCommandParser.CMD_BROWSER)

        findViewById<View>(R.id.btn_restart_youtube).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            tvVoiceResult.text = "กำลังล้างแอปค้างและรีสตาร์ท YouTube..."
            showToast("กำลังรีสตาร์ท YouTube บนทีวี...")
            sendShell(VoiceCommandParser.CMD_RESTART_YOUTUBE)
        }

        findViewById<View>(R.id.btn_clear_ram).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            tvVoiceResult.text = "ล้าง RAM และปิดแอปค้างบนทีวีแล้ว"
            showToast("ส่งคำสั่งล้าง RAM ทีวีเรียบร้อย")
            sendShell(VoiceCommandParser.CMD_CLEAR_RAM)
        }

        bindKeyButton(R.id.btn_up, KeyEvent.KEYCODE_DPAD_UP)
        bindKeyButton(R.id.btn_down, KeyEvent.KEYCODE_DPAD_DOWN)
        bindKeyButton(R.id.btn_left, KeyEvent.KEYCODE_DPAD_LEFT)
        bindKeyButton(R.id.btn_right, KeyEvent.KEYCODE_DPAD_RIGHT)
        bindKeyButton(R.id.btn_ok, KeyEvent.KEYCODE_DPAD_CENTER)
        bindKeyButton(R.id.btn_back, KeyEvent.KEYCODE_BACK)
        bindKeyButton(R.id.btn_play_pause, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        bindKeyButton(R.id.btn_mute, KeyEvent.KEYCODE_VOLUME_MUTE)
        bindKeyButton(R.id.btn_vol_down, KeyEvent.KEYCODE_VOLUME_DOWN)
        bindKeyButton(R.id.btn_vol_up, KeyEvent.KEYCODE_VOLUME_UP)
        bindKeyButton(R.id.btn_ch_down, KeyEvent.KEYCODE_CHANNEL_DOWN)
        bindKeyButton(R.id.btn_ch_up, KeyEvent.KEYCODE_CHANNEL_UP)
    }

    private fun setupSearchSheet() {
        findViewById<View>(R.id.btn_open_search).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            openSearchSheet()
        }
        findViewById<View>(R.id.btn_close_search).setOnClickListener { closeSearchSheet() }
        searchSheet.setOnClickListener { closeSearchSheet() }

        findViewById<View>(R.id.btn_send_text).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val raw = etCommandText.text.toString()
            val cmd = VoiceCommandParser.buildAsciiInputCommand(raw)
            if (cmd == null) {
                showToast("พิมพ์อังกฤษเพื่อส่งตรง หรือกด 'ค้นหาใน YouTube'")
                return@setOnClickListener
            }
            sendShell(cmd)
            closeSearchSheet()
        }

        findViewById<View>(R.id.btn_search_youtube).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            searchYouTubeFromInput()
        }

        etCommandText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchYouTubeFromInput()
                true
            } else {
                false
            }
        }
    }

    private fun openSearchSheet() {
        val card = findViewById<View>(R.id.search_sheet_card)
        searchSheet.animate().cancel()
        card.animate().cancel()
        searchSheet.alpha = 0f
        searchSheet.visibility = View.VISIBLE
        card.translationY = 48f * resources.displayMetrics.density
        searchSheet.animate()
            .alpha(1f)
            .setDuration(180L)
            .start()
        card.animate()
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        etCommandText.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(etCommandText, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSearchSheet() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etCommandText.windowToken, 0)
        etCommandText.clearFocus()
        val card = findViewById<View>(R.id.search_sheet_card)
        searchSheet.animate().cancel()
        card.animate().cancel()
        if (searchSheet.visibility != View.VISIBLE) return
        card.animate()
            .translationY(36f * resources.displayMetrics.density)
            .setDuration(150L)
            .start()
        searchSheet.animate()
            .alpha(0f)
            .setDuration(150L)
            .withEndAction {
                searchSheet.visibility = View.GONE
                searchSheet.alpha = 1f
                card.translationY = 0f
            }
            .start()
    }

    private fun startIdleVoiceAnimations() {
        for (anim in idleAnimators) anim.cancel()
        idleAnimators.clear()

        val interpolator = AccelerateDecelerateInterpolator()
        findViewById<View>(R.id.mini_voice_orb)?.let { orb ->
            val anim = ObjectAnimator.ofPropertyValuesHolder(
                orb,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.07f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.07f),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.88f, 1f)
            ).apply {
                duration = 1700L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                this.interpolator = interpolator
                start()
            }
            idleAnimators.add(anim)
        }

        val eqSpecs = listOf(
            Triple(R.id.eq_bar_1, 0.45f to 1.05f, 620L to 0L),
            Triple(R.id.eq_bar_2, 0.55f to 1.22f, 510L to 120L),
            Triple(R.id.eq_bar_3, 0.40f to 1.15f, 680L to 220L),
            Triple(R.id.eq_bar_4, 0.58f to 1.00f, 550L to 80L)
        )
        for ((viewId, range, timing) in eqSpecs) {
            val bar = findViewById<View>(viewId) ?: continue
            val anim = ObjectAnimator.ofFloat(bar, View.SCALE_Y, range.first, range.second).apply {
                duration = timing.first
                startDelay = timing.second
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                this.interpolator = interpolator
                start()
            }
            idleAnimators.add(anim)
        }
    }

    private fun setupTactilePressEffects() {
        attachPressScale(R.id.btn_voice, 0.98f)
        attachPressScale(R.id.btn_tv, 0.96f)
        attachPressScale(R.id.btn_youtube, 0.96f)
        attachPressScale(R.id.btn_restart_youtube, 0.90f)
        attachPressScale(R.id.btn_home, 0.95f)
        attachPressScale(R.id.btn_settings, 0.95f)
        attachPressScale(R.id.btn_browser, 0.95f)
        attachPressScale(R.id.btn_clear_ram, 0.95f)
        attachPressScale(R.id.btn_back, 0.95f)
        attachPressScale(R.id.btn_play_pause, 0.95f)
        attachPressScale(R.id.btn_mute, 0.94f)
        attachPressScale(R.id.btn_vol_down, 0.94f)
        attachPressScale(R.id.btn_vol_up, 0.94f)
        attachPressScale(R.id.btn_ch_down, 0.94f)
        attachPressScale(R.id.btn_ch_up, 0.94f)
        attachPressScale(R.id.btn_open_search, 0.97f)
        attachPressScale(R.id.btn_up, 0.94f)
        attachPressScale(R.id.btn_down, 0.94f)
        attachPressScale(R.id.btn_left, 0.94f)
        attachPressScale(R.id.btn_right, 0.94f)
        attachPressScale(R.id.btn_ok, 0.94f)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPressScale(viewId: Int, pressedScale: Float) {
        val view = findViewById<View>(viewId) ?: return
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(80L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(130L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
            }
            false
        }
    }

    private fun searchYouTubeFromInput() {
        val query = etCommandText.text.toString().trim()
        if (query.isEmpty()) return
        val cmd = VoiceCommandParser.buildYouTubeSearchCommand(query)
        sendShell(cmd.cmd)
        closeSearchSheet()
    }

    private fun bindShellButton(viewId: Int, shellCmd: String) {
        findViewById<View>(viewId).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            sendShell(shellCmd)
        }
    }

    private fun bindKeyButton(viewId: Int, keyCode: Int) {
        findViewById<View>(viewId).setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            sendKey(keyCode)
        }
    }

    private fun sendKey(keyCode: Int, repeat: Int = 1) {
        adbClient.sendKeyAsync(keyCode, repeat) { ok, err ->
            if (!ok && err != null) showToast(err)
        }
    }

    private fun sendShell(command: String) {
        adbClient.sendShellAsync(command) { ok, err ->
            if (!ok && err != null) showToast(err)
        }
    }

    private fun renderConnectionState(state: AdbTcpClient.ConnectionState) {
        val dotColor: Int
        when (state) {
            AdbTcpClient.ConnectionState.CONNECTED -> {
                dotColor = getColorCompat(R.color.status_ok)
                tvStatus.text = getString(R.string.status_connected)
            }
            AdbTcpClient.ConnectionState.WAITING_TV_AUTH -> {
                dotColor = getColorCompat(R.color.status_warn)
                tvStatus.text = getString(R.string.status_waiting_auth)
            }
            AdbTcpClient.ConnectionState.SCANNING -> {
                dotColor = getColorCompat(R.color.status_warn)
                tvStatus.text = getString(R.string.status_scanning)
            }
            AdbTcpClient.ConnectionState.CONNECTING -> {
                dotColor = getColorCompat(R.color.status_warn)
                tvStatus.text = getString(R.string.status_connecting)
            }
            AdbTcpClient.ConnectionState.TV_BUSY -> {
                dotColor = getColorCompat(R.color.status_warn)
                tvStatus.text = getString(R.string.status_busy)
            }
            AdbTcpClient.ConnectionState.DISCONNECTED -> {
                dotColor = getColorCompat(R.color.status_err)
                tvStatus.text = getString(R.string.status_disconnected)
            }
        }
        (statusDot.background as? GradientDrawable)?.setColor(dotColor)
    }

    @Suppress("DEPRECATION")
    private fun getColorCompat(colorRes: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) getColor(colorRes)
        else resources.getColor(colorRes)

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PREFS_NAME = "kanso_remote_prefs"
        private const val KEY_HOST = "tv_host_port"
        private const val KEY_TRACKPAD = "use_trackpad_mode"
        private const val REQ_RECORD_AUDIO = 1001
        private const val REQ_SPEECH_FALLBACK = 1002
    }
}
