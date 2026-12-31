package run.freefall.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import rikka.shizuku.Shizuku
import run.freefall.android.core.Mode
import run.freefall.android.core.parseEndpoint

/**
 * Freehand (the Android port of Freefall): the app is split into four tabs — Run (status,
 * start/stop, push-to-talk and typed input), Settings (brain, models, keys),
 * Safety (mode, consent, permissions) and Log. The agent itself runs in
 * [FreefallService] as a foreground service.
 */
class MainActivity : Activity(), AgentBus.Listener {
    companion object {
        @Volatile var foreground = false
            private set
        private const val REQ_CAPTURE = 1001
        private const val REQ_MIC = 1002
        private const val REQ_NOTIF = 1003
        private const val REQ_SMS = 1004
        private const val REQ_EXPORT_LOG = 1005
        private const val REQ_SHIZUKU = 3001

        private val BG = Color.parseColor("#0B0D12")
        private val CARD = Color.parseColor("#151924")
        private val CARD_STROKE = Color.parseColor("#232A3A")
        private val FIELD = Color.parseColor("#0F121B")
        private val BORDER = Color.parseColor("#2A3245")
        private val TEXT = Color.parseColor("#EDEFF5")
        private val MUTED = Color.parseColor("#9AA3B2")
        private val ACCENT = Color.parseColor("#5B8CFF")
        private val ACCENT_SOFT = Color.parseColor("#1C2A4D")
        private val OK_GREEN = Color.parseColor("#30D158")
        private val WARN = Color.parseColor("#FF9F0A")

        private val TAB_TITLES = listOf("Run", "Settings", "Permissions", "Logs")
        private val TAB_SUBS = listOf(
            "Run · voice and real-time actions",
            "Settings · Brain, models and keys",
            "Permissions · safety mode and system authorization",
            "Logs · live output",
        )
    }

    private lateinit var prefs: Prefs
    private lateinit var urlInput: EditText
    private lateinit var modeGroup: RadioGroup
    private lateinit var modeDesc: TextView
    private lateinit var consentCheck: CheckBox
    private lateinit var speakCheck: CheckBox
    private lateinit var statusText: TextView
    private lateinit var infoText: TextView
    private lateinit var logText: TextView
    private lateinit var startBtn: TextView
    private lateinit var stopBtn: TextView
    private lateinit var setupHint: TextView
    private lateinit var pttBtn: TextView
    private lateinit var continuousBtn: TextView
    private lateinit var wakeBtn: TextView
    private lateinit var input: EditText
    private lateinit var sendBtn: TextView
    private lateinit var embeddedCheck: CheckBox
    private lateinit var providerInput: EditText
    private lateinit var deciderInput: EditText
    private lateinit var sttInput: EditText
    private lateinit var openrouterInput: EditText
    private lateinit var openaiInput: EditText
    private lateinit var deepseekInput: EditText
    private lateinit var mimoInput: EditText
    private lateinit var extraEnvInput: EditText
    private lateinit var maxTurnsInput: EditText
    private lateinit var confirmCheck: CheckBox
    private lateinit var headerSub: TextView
    private lateinit var headerStatus: TextView
    private lateinit var screens: List<View>
    private lateinit var navItems: List<TextView>
    private var selectedTab = 0
    private val permStatus = HashMap<String, TextView>()
    private val logBuffer = StringBuilder()
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU) {
            val ok = grantResult == PackageManager.PERMISSION_GRANTED
            AgentBus.log(if (ok) "Shizuku authorized" else "Shizuku authorization denied")
            if (ok) PrivilegedShell.init(applicationContext)
            runOnUiThread { updatePerms() }
        }
    }

    private val dp get() = resources.displayMetrics.density

    private fun d(v: Int): Int = (v * dp).toInt()

    private fun rounded(color: Int, radiusDp: Float, strokeColor: Int? = null, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (strokeColor != null) setStroke((strokeDp * dp).toInt().coerceAtLeast(1), strokeColor)
        }

    private fun textView(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun action(text: String, bg: Int, fg: Int, stroke: Int? = null): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(fg)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = rounded(bg, 12f, stroke)
            setPadding(d(14), d(10), d(14), d(10))
            isClickable = true
            isFocusable = true
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        AgentBus.init(this)
        PrivilegedShell.init(applicationContext)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
        showTab(savedInstanceState?.getInt("tab", 0) ?: 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", selectedTab)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        AgentBus.addListener(this)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuListener) }
        updatePerms()
    }

    override fun onPause() {
        foreground = false
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        AgentBus.removeListener(this)
        prefs.brainUrl = urlInput.text.toString()
        saveBrainSettings()
        super.onPause()
    }

    private fun saveBrainSettings() {
        prefs.embeddedBrain = embeddedCheck.isChecked
        prefs.provider = providerInput.text.toString()
        prefs.decider = deciderInput.text.toString()
        prefs.stt = sttInput.text.toString()
        prefs.openrouterKey = openrouterInput.text.toString()
        prefs.openaiKey = openaiInput.text.toString()
        prefs.deepseekKey = deepseekInput.text.toString()
        prefs.mimoKey = mimoInput.text.toString()
        prefs.extraEnv = extraEnvInput.text.toString()
        prefs.maxTurns = (maxTurnsInput.text.toString().trim().toIntOrNull() ?: 0).coerceIn(0, 9999)
        prefs.confirmations = confirmCheck.isChecked
    }

    // ------------------------------------------------------------ UI shell

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        // Header with a live status pill visible on every tab.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(18), d(16), d(18), d(12))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(textView("Freehand", 24f, TEXT, bold = true))
        headerSub = textView(TAB_SUBS[0], 12f, MUTED)
        titles.addView(headerSub)
        header.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerStatus = textView("Not running", 12f, MUTED, bold = true).apply {
            background = rounded(Color.parseColor("#171C29"), 20f, BORDER)
            setPadding(d(12), d(6), d(12), d(6))
        }
        header.addView(headerStatus)
        root.addView(header)

        val content = FrameLayout(this)
        screens = listOf(screenRun(), screenSettings(), screenSafety(), screenLog())
        for (s in screens) {
            content.addView(
                s,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
        }
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(
            View(this).apply { setBackgroundColor(CARD_STROKE) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(1)),
        )
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#0E1119"))
            setPadding(d(8), d(8), d(8), d(8))
        }
        navItems = TAB_TITLES.mapIndexed { i, title ->
            val item = textView(title, 13f, MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, d(10), 0, d(10))
                isClickable = true
                setOnClickListener { showTab(i) }
            }
            nav.addView(
                item,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = d(4)
                    marginEnd = d(4)
                },
            )
            item
        }
        root.addView(nav)
        return root
    }

    private fun showTab(index: Int) {
        val i = index.coerceIn(0, screens.size - 1)
        selectedTab = i
        screens.forEachIndexed { n, v -> v.visibility = if (n == i) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { n, item ->
            val selected = n == i
            item.setTextColor(if (selected) TEXT else MUTED)
            item.background = if (selected) rounded(ACCENT_SOFT, 12f) else null
        }
        headerSub.text = TAB_SUBS[i]
    }

    private fun screen(build: LinearLayout.() -> Unit): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(10), d(16), d(28))
            build()
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        return scroll
    }

    // ------------------------------------------------------------ Run tab

    private fun screenRun(): View = screen {
        addView(card {
            setupHint = textView("Checking permissions…", 12f, MUTED).apply { setLineSpacing(0f, 1.2f) }
            addView(setupHint)
            val permsBtn = action("Open permissions page", ACCENT_SOFT, Color.WHITE, ACCENT).apply {
                setOnClickListener { showTab(2) }
            }
            addView(permsBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = d(8) })
        })

        addView(card {
            addView(textView("Status", 12f, MUTED, bold = true))
            statusText = textView("Not running", 20f, MUTED, bold = true).apply { setPadding(0, d(4), 0, d(2)) }
            addView(statusText)
            infoText = textView("Service not started", 12f, MUTED).apply { setLineSpacing(0f, 1.15f) }
            addView(infoText)
        })

        addView(linearRow {
            startBtn = action("Start", ACCENT, Color.WHITE).apply {
                setOnClickListener {
                    val st = AgentBus.state
                    val svc = FreefallService.instance
                    when {
                        !st.running -> startFlow()
                        st.paused -> svc?.resumeAgent()
                        else -> svc?.pauseAgent()
                    }
                }
            }
            stopBtn = action("Stop service", Color.parseColor("#222838"), TEXT, BORDER).apply {
                setOnClickListener {
                    if (AgentBus.state.running) {
                        startService(Intent(this@MainActivity, FreefallService::class.java).setAction(FreefallService.ACTION_STOP))
                        AgentBus.log("Stopping…")
                    } else {
                        stopService(Intent(this@MainActivity, FreefallService::class.java))
                    }
                }
            }
            addView(startBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(stopBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = d(10)
            })
        })

        addView(card {
            setPadding(d(14), d(12), d(14), d(14))
            addView(textView("Press to speak (release to send to brain for transcription)", 12f, MUTED, bold = true))
            pttBtn = action("Press to speak", ACCENT_SOFT, Color.WHITE, ACCENT).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(d(14), d(18), d(14), d(18))
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            v.alpha = 0.7f
                            val svc = FreefallService.instance
                            if (svc != null && AgentBus.state.running) svc.startTalk() else AgentBus.log("Start the agent first")
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            v.alpha = 1f
                            v.performClick()
                            FreefallService.instance?.takeIf { AgentBus.state.running }?.stopTalk()
                            true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            v.alpha = 1f
                            FreefallService.instance?.takeIf { AgentBus.state.running }?.stopTalk()
                            true
                        }
                        else -> false
                    }
                }
                setOnClickListener {}
            }
            addView(pttBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = d(8)
            })
            continuousBtn = action("Continuous conversation: off", Color.parseColor("#1B2436"), TEXT, BORDER).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setOnClickListener {
                    val svc = FreefallService.instance
                    if (svc == null || !AgentBus.state.running) {
                        AgentBus.log("Start the agent first")
                        return@setOnClickListener
                    }
                    if (AgentBus.state.continuous) svc.stopContinuous() else svc.startContinuous()
                }
            }
            addView(continuousBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = d(8)
            })
            addView(textView("After enabling continuous conversation you need not press to hold: it listens when it detects speech, sends to the brain after a pause, and keeps listening after the reply; tap once more to turn off.", 11f, MUTED).apply {
                setPadding(d(2), d(6), d(2), 0)
                setLineSpacing(0f, 1.25f)
            })
            wakeBtn = action("Voice wake: off (say「小爱同学」to wake)  (Chinese model)", Color.parseColor("#1B2436"), TEXT, BORDER).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setOnClickListener {
                    val svc = FreefallService.instance
                    if (svc == null || !AgentBus.state.running) {
                        AgentBus.log("Start the agent first")
                        return@setOnClickListener
                    }
                    if (AgentBus.state.wake) svc.stopWakeWord() else svc.startWakeWord()
                }
            }
            addView(wakeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = d(8)
            })
            addView(textView("Voice wake runs offline: first enable downloads the ~42 MB Vosk Chinese model; then say「小爱同学」to wake and enter one continuous conversation; keep the agent service running.", 11f, MUTED).apply {
                setPadding(d(2), d(6), d(2), 0)
                setLineSpacing(0f, 1.25f)
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                input = EditText(this@MainActivity).apply {
                    setHint("Or type a request, e.g. wake me at 8:30 tomorrow")
                    setHintTextColor(MUTED)
                    setTextColor(TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    background = rounded(FIELD, 10f, BORDER)
                    setPadding(d(12), d(10), d(12), d(10))
                    maxLines = 4
                }
                sendBtn = action("Send", ACCENT, Color.WHITE).apply {
                    setOnClickListener { sendTyped() }
                }
                addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(sendBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = d(8)
                })
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = d(10)
            })
        })

        addView(card {
            addView(textView("Quick start", 12f, MUTED, bold = true))
            addView(textView(
                "1. In \"Settings\" configure the Brain and model key;\n" +
                    "2. In \"Permissions\" choose a safety mode, authorize microphone, floating window, accessibility, and SMS/modify system settings (as needed);\n" +
                    "3. Come back here and tap \"Start (grant screen recording)\", then press to speak, enable continuous conversation, or type a request.\n" +
                    "Supported native commands: alarm, timer, SMS, dial, URL, navigation, share, volume, brightness, flashlight.",
                12f, MUTED,
            ).apply {
                setPadding(0, d(6), 0, 0)
                setLineSpacing(0f, 1.3f)
            })
        })
    }

    // ------------------------------------------------------------ Settings tab

    private fun screenSettings(): View = screen {
        addView(card {
            addView(textView("Brain address", 12f, MUTED, bold = true))
            addView(textView("With the built-in brain running keep the default ws://127.0.0.1:8765/v1/session; after turning off the built-in brain you can enter a computer address wss://computer IP:8765/v1/session, or use adb reverse tcp:8765 tcp:8765", 11f, MUTED).apply {
                setPadding(0, d(2), 0, d(8))
            })
            urlInput = EditText(this@MainActivity).apply {
                setText(prefs.brainUrl)
                setTextColor(TEXT)
                setHintTextColor(MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                isSingleLine = true
                background = rounded(FIELD, 10f, BORDER)
                setPadding(d(12), d(10), d(12), d(10))
            }
            addView(urlInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(textView("Changing the address or mode after start requires stopping and restarting.", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
        })

        addView(card {
            addView(textView("Built-in brain (server bundled with the APK)", 12f, MUTED, bold = true))
            addView(textView("Run the stock freefall serve locally (Python 3.13 + websockets/httpx/Pillow). Needs a model API key and internet; the address must be loopback.", 11f, MUTED).apply {
                setPadding(0, d(2), 0, d(6))
            })
            embeddedCheck = CheckBox(this@MainActivity).apply {
                text = "Run brain on the phone (no computer needed)"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.embeddedBrain
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            }
            addView(embeddedCheck)
            addView(fieldLabel("Planner（provider）"))
            providerInput = field(prefs.provider, "mimo:mimo-v2.6-flash")
            addView(providerInput)
            addView(fieldLabel("Safety judgment (decider)"))
            deciderInput = field(prefs.decider, "openai:gpt-6-luna")
            addView(deciderInput)
            addView(fieldLabel("Speech transcription (stt)"))
            sttInput = field(prefs.stt, "openai:gpt-4o-mini-transcribe (fill off to disable speech)")
            addView(sttInput)
            addView(fieldLabel("OPENROUTER_API_KEY"))
            openrouterInput = field(prefs.openrouterKey, "sk-or-…", secret = true)
            addView(openrouterInput)
            addView(fieldLabel("OPENAI_API_KEY"))
            openaiInput = field(prefs.openaiKey, "sk-…", secret = true)
            addView(openaiInput)
            addView(fieldLabel("DEEPSEEK_API_KEY"))
            deepseekInput = field(prefs.deepseekKey, "sk-… (configure DeepSeek: provider deepseek:deepseek-flash)", secret = true)
            addView(deepseekInput)
            addView(fieldLabel("MIMO_API_KEY"))
            mimoInput = field(prefs.mimoKey, "sk-… (configure MiMo: provider mimo:mimo-v2.6-flash)", secret = true)
            addView(mimoInput)
            addView(textView("Example: MiMo uses provider=mimo:mimo-v2.6-flash (multimodal, supports image input; or mimo:mimo-v2.6-pro), default address https://api.xiaomimimo.com/v1. DeepSeek uses provider=deepseek:deepseek-flash, decider=local (or structured:deepseek:deepseek-flash), stt=deepseek:asr.", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
            addView(fieldLabel("Other environment variables (one KEY=VALUE per line, optional)"))
            addView(textView("E.g. ANTHROPIC_API_KEY=…、GEMINI_API_KEY=…、DEEPSEEK_API_KEY=…、AI_GATEWAY_API_KEY=…; you can also override FREEFALL_* settings.", 11f, MUTED))
            extraEnvInput = field(prefs.extraEnv, "ANTHROPIC_API_KEY=…", secret = false, multiLine = true)
            addView(extraEnvInput)
            addView(fieldLabel("Max turns per task (0 = upstream default: Drive 10 turns / other 6 turns)"))
            maxTurnsInput = field(prefs.maxTurns.toString(), "0", secret = false).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                isSingleLine = true
            }
            addView(maxTurnsInput)
            addView(textView("Keys are encrypted at rest with Android Keystore AES-GCM (old plaintext keys are migrated automatically). Changing turn count requires restarting the service to take effect. With the built-in brain off, the above settings do not apply.", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
        })
    }

    // ------------------------------------------------------------ Safety tab

    private fun screenSafety(): View = screen {
        addView(card {
            addView(textView("Safety mode", 12f, MUTED, bold = true))
            modeGroup = RadioGroup(this@MainActivity).apply { orientation = RadioGroup.VERTICAL }
            val items = listOf(
                Mode.DRY_RUN to "Dry-run (preview only) — plan without acting",
                Mode.BACKGROUND to "Background (accessibility only) — taps, text entry, scroll, open app via accessibility",
                Mode.DRIVE to "Drive — allow direct taps and swipes",
                Mode.GUIDE to "Guide — explain and annotate only, never act",
            )
            for ((mode, label) in items) {
                val rb = RadioButton(this@MainActivity).apply {
                    id = View.generateViewId()
                    text = label
                    tag = mode
                    setTextColor(TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                }
                modeGroup.addView(rb)
                if (mode == prefs.mode) modeGroup.check(rb.id)
            }
            addView(modeGroup)
            modeDesc = textView("", 12f, MUTED).apply { setPadding(d(4), d(4), 0, 0) }
            addView(modeDesc)
            modeGroup.setOnCheckedChangeListener { group, checkedId ->
                val mode = group.findViewById<RadioButton>(checkedId)?.tag as? Mode ?: return@setOnCheckedChangeListener
                prefs.mode = mode
                renderModeDesc(mode)
            }
            renderModeDesc(prefs.mode)

            consentCheck = CheckBox(this@MainActivity).apply {
                text = "I agree the agent may directly operate the screen in Drive mode (can uncheck anytime)"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.driveConsent
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setPadding(0, d(8), 0, 0)
                setOnCheckedChangeListener { _, checked ->
                    prefs.driveConsent = checked
                    FreefallService.instance?.updateDriveConsent(checked)
                }
            }
            addView(consentCheck)

            confirmCheck = CheckBox(this@MainActivity).apply {
                text = "Require my confirmation before executing (when off, high-risk operations run automatically; quit/shortcut still requires confirmation, takes effect after restart)"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.confirmations
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked -> prefs.confirmations = checked }
            }
            addView(confirmCheck)

            speakCheck = CheckBox(this@MainActivity).apply {
                text = "Voice replies (assistant-style): system TTS reads replies, operation results and errors"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.speakReplies
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked ->
                    prefs.speakReplies = checked
                    FreefallService.instance?.updateSpeakReplies(checked)
                }
            }
            addView(speakCheck)

            val chipCheck = CheckBox(this@MainActivity).apply {
                text = "Show desktop floating chip (status / press-to-speak / stop button; off by default, voice wake and volume-down×2 emergency stop work without it)"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.showOverlayChip
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked ->
                    prefs.showOverlayChip = checked
                    FreefallService.instance?.updateOverlayChip(checked)
                }
            }
            addView(chipCheck)
        })

        addView(card {
            addView(textView("Permissions list (corresponds to macOS accessibility / screen recording / microphone grants)", 12f, MUTED, bold = true).apply {
                setPadding(0, 0, 0, d(6))
            })
            addView(permRow("mic", "Microphone", "Press to speak (24 kHz PCM16) required", "Authorize") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            })
            addView(permRow("overlay", "Floating window", "Speech bubble / confirm bar / drawing (floating chip optional)", "Authorize") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(permRow("a11y", "Accessibility service", "Read UI, screenshot (Android 11+), tap/input, volume-down×2 pause; Android 13+ sideload first needs the app info ⋮ to allow restricted settings", "Open settings") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
            addView(permRow("sms", "SMS", "sms native command: send SMS", "Authorize") {
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_SMS)
            })
            addView(permRow("writesettings", "Modify system settings", "brightness native command: adjust screen brightness", "Authorize") {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")),
                )
            })
            addView(permRow("notif", "Notification", "Foreground service notification (Android 13+ optional)", "Authorize") {
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                } else {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            })
            addView(permRow(
                "battery",
                "Background keep-alive (ignore battery optimization)",
                "Allow the app to keep running in the background; Honor/Huawei also need \"App Launch Management\" set to manual and allow auto-start, associated launch, and background activity",
                "Open settings",
            ) {
                val pm = getSystemService(PowerManager::class.java)
                if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
                    toast("Battery optimization ignored")
                    AgentBus.log("Background keep-alive: battery optimization ignored")
                    updatePerms()
                } else {
                    val direct = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName"),
                    )
                    try {
                        startActivity(direct)
                    } catch (_: Throwable) {
                        runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                }
            })
            addView(permRow(
                "autostart",
                "Auto-start / background activity",
                "Open system app launch management (or app info), allow Freehand auto-start, associated launch, and background activity",
                "Open settings",
            ) { openStartupSettings() })
            addView(permRow(
                "tile",
                "Quick settings tile",
                "One-tap pause/resume voice wake or continuous conversation from the notification shade quick settings, no need to open the app",
                "Add",
            ) {
                if (Build.VERSION.SDK_INT >= 33) {
                    val sbm = getSystemService(android.app.StatusBarManager::class.java)
                    val ok = runCatching {
                        sbm?.requestAddTileService(
                            ComponentName(this@MainActivity, FreehandTileService::class.java),
                            "Freehand Voice",
                            android.graphics.drawable.Icon.createWithResource(this@MainActivity, R.drawable.ic_stat),
                            mainExecutor,
                        ) {}
                        true
                    }.getOrDefault(false)
                    if (!ok) runCatching { startActivity(Intent("android.settings.QUICK_SETTINGS_TILES")) }
                    toast("Confirm adding \"Freehand Voice\" in quick settings")
                } else {
                    runCatching { startActivity(Intent("android.settings.QUICK_SETTINGS_TILES")) }
                    toast("Manually add the \"Freehand Voice\" tile")
                }
            })
            addView(permRow(
                "blocked",
                "Sensitive app blocklist",
                "Selected apps are blocked from screen reading/screenshot and operation: when they are in the foreground, pause screen capture and reject commands (banking/password apps suggested)",
                "Settings",
            ) { showBlockedAppsDialog() })
            addView(permRow(
                "priv",
                "Root / Shizuku (optional)",
                "When Root or Shizuku is running and authorized, use shell uiautomator / input as input and gesture fallback",
                "Detect/authorize",
            ) {
                Thread {
                    val mode = PrivilegedShell.mode(true)
                    val alive = mode == PrivilegedShell.Mode.NONE && PrivilegedShell.shizukuAlive()
                    val st = PrivilegedShell.statusText(this@MainActivity)
                    runOnUiThread {
                        when {
                            mode != PrivilegedShell.Mode.NONE -> {
                                if (mode == PrivilegedShell.Mode.SHIZUKU) {
                                    PrivilegedShell.init(applicationContext)
                                    val ok = PrivilegedShell.waitForShizukuService(2500)
                                    AgentBus.log("Advanced input: Shizuku · UserService=${if (ok) "connected" else "not connected"}")
                                } else {
                                    val idOut = PrivilegedShell.exec("id")?.trim()?.take(120)
                                    AgentBus.log("Advanced input: Root · exec(id)=${idOut ?: "failed"}")
                                }
                                toast(st)
                            }
                            alive -> {
                                toast("Allow Freehand in the Shizuku popup")
                                runCatching { Shizuku.requestPermission(REQ_SHIZUKU) }
                            }
                            else -> {
                                toast("Root or Shizuku service not detected")
                                AgentBus.log("Advanced input: Root or Shizuku not detected")
                            }
                        }
                        updatePerms()
                    }
                }.apply { isDaemon = true; start() }
            })
            addView(textView("Alarm, timer, dial, URL, navigation, share, volume and flashlight need no extra permission.", 11f, MUTED).apply {
                setPadding(0, d(8), 0, 0)
            })
        })
    }

    // ------------------------------------------------------------ Log tab

    private fun screenLog(): View = screen {
        addView(card {
            addView(textView("Logs", 12f, MUTED, bold = true).apply { setPadding(0, 0, 0, d(6)) })
            val exportBtn = action("Export logs", ACCENT_SOFT, Color.WHITE, ACCENT).apply {
                setOnClickListener {
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TITLE, "freehand-log-${System.currentTimeMillis()}.txt")
                    runCatching { startActivityForResult(i, REQ_EXPORT_LOG) }
                }
            }
            addView(exportBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = d(8) })
            logText = textView("", 11f, Color.parseColor("#A9B4C6")).apply {
                typeface = Typeface.MONOSPACE
                setLineSpacing(0f, 1.15f)
                setTextIsSelectable(true)
            }
            addView(logText)
        })
        if (logBuffer.isEmpty()) logBuffer.append("Ready. Authorize then tap \"Start\", the brain runs on your computer.\n")
        logText.text = logBuffer
    }

    // ------------------------------------------------------------ helpers

    private fun card(build: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 16f, CARD_STROKE)
            setPadding(d(14), d(12), d(14), d(12))
            build()
        }.also { c ->
            c.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = d(12) }
        }

    private fun linearRow(build: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            build()
        }.also { c ->
            c.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = d(12) }
        }

    private fun fieldLabel(text: String): TextView =
        textView(text, 11f, MUTED).apply { setPadding(0, d(8), 0, d(4)) }

    private fun field(value: String, hint: String, secret: Boolean = false, multiLine: Boolean = false): EditText =
        EditText(this).apply {
            setText(value)
            setHint(hint)
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            inputType = when {
                multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multiLine) {
                minLines = 2
                maxLines = 6
            } else {
                isSingleLine = true
                setSelection(text.length)
            }
            background = rounded(FIELD, 10f, BORDER)
            setPadding(d(12), d(9), d(12), d(9))
        }

    private fun renderModeDesc(mode: Mode) {
        modeDesc.text = when (mode) {
            Mode.DRY_RUN -> "dry-run: brain sends plans back only, the device performs no actions, and the ack carries the planned list."
            Mode.BACKGROUND -> "background: operates via the accessibility service only (tap nodes, insert text, scroll, open app), without injecting pointer gestures. Accessibility service must be enabled."
            Mode.DRIVE -> "drive: allows the agent to use accessibility gestures for real taps, long presses, swipes and input. Requires checking the consent box below and enabling the accessibility service."
            Mode.GUIDE -> "guide: brain only explains, speaks and annotates; any operation command is rejected on the client."
        }
    }

    private fun permRow(key: String, title: String, detail: String, btnLabel: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(6))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(textView(title, 14f, TEXT, bold = true))
        col.addView(textView(detail, 11f, MUTED))
        val status = textView("…", 12f, MUTED, bold = true)
        permStatus[key] = status
        col.addView(status)
        val btn = action(btnLabel, Color.parseColor("#222838"), TEXT, BORDER).apply {
            setOnClickListener { onClick() }
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = d(8)
        })
        return row
    }

    // ------------------------------------------------------------ permissions

    private fun accessibilityEnabled(): Boolean {
        val setting = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val cn = ComponentName(this, FreefallAccessibilityService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        return setting.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    private fun setPerm(key: String, ok: Boolean, optionalMissing: Boolean = false) {
        val s = permStatus[key] ?: return
        when {
            ok -> {
                s.text = "✓ Authorized"
                s.setTextColor(OK_GREEN)
            }
            optionalMissing -> {
                s.text = "Not enabled (optional)"
                s.setTextColor(MUTED)
            }
            else -> {
                s.text = "Not authorized"
                s.setTextColor(WARN)
            }
        }
    }

    private fun updateSetupCard() {
        if (!::setupHint.isInitialized) return
        val missing = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) missing += "Microphone"
        if (!(FreefallAccessibilityService.isReady() || accessibilityEnabled())) missing += "Accessibility"
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) missing += "Notification"
        val power = getSystemService(PowerManager::class.java)
        if (power?.isIgnoringBatteryOptimizations(packageName) != true) missing += "Ignore battery optimization"
        if (PrivilegedShell.mode() == PrivilegedShell.Mode.NONE) missing += "Shizuku/Root (optional)"
        if (missing.isEmpty()) {
            setupHint.text = "✓ Basic permissions, accessibility, background keep-alive and advanced input ready"
            setupHint.setTextColor(OK_GREEN)
        } else {
            setupHint.text = "Pending/optional ${missing.size} items: ${missing.joinToString(", ")}"
            setupHint.setTextColor(WARN)
        }
    }

    private fun showBlockedAppsDialog() {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
        if (apps.isEmpty()) {
            toast("No installed apps to choose from")
            return
        }
        val labels = apps.map { it.first }.toTypedArray()
        val checked = BooleanArray(apps.size) { apps[it].second in prefs.blockedApps }
        android.app.AlertDialog.Builder(this)
            .setTitle("Sensitive app blocklist")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Save") { _, _ ->
                prefs.blockedApps = apps.mapIndexedNotNull { i, p -> if (checked[i]) p.second else null }.toSet()
                AgentBus.log("Privacy blocklist: selected ${prefs.blockedApps.size} apps")
                updatePerms()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openStartupSettings() {
        val pm = packageManager
        val candidates = listOf(
            Intent().setComponent(ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            )),
            Intent().setComponent(ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            )),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
        )
        val intent = candidates.firstOrNull { runCatching { it.resolveActivity(pm) != null }.getOrDefault(false) }
            ?: candidates.last()
        runCatching { startActivity(intent) }
        AgentBus.log("Background keep-alive: opened auto-start/app management settings")
    }

    private fun updatePerms() {
        setPerm("mic", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        setPerm("overlay", Settings.canDrawOverlays(this))
        setPerm("a11y", FreefallAccessibilityService.isReady() || accessibilityEnabled())
        setPerm("sms", checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED)
        setPerm("writesettings", Settings.System.canWrite(this))
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        setPerm("notif", notifOk, optionalMissing = true)
        val power = getSystemService(PowerManager::class.java)
        setPerm("battery", power?.isIgnoringBatteryOptimizations(packageName) == true, optionalMissing = true)
        permStatus["autostart"]?.let { s ->
            s.text = "Per system settings (Honor/Huawei recommend manual allow)"
            s.setTextColor(MUTED)
        }
        permStatus["blocked"]?.let { s ->
            val n = prefs.blockedApps.size
            s.text = if (n == 0) "Not set" else "Blocked $n apps"
            s.setTextColor(if (n == 0) MUTED else OK_GREEN)
        }
        permStatus["tile"]?.let { s ->
            s.text = "Can be added in the notification shade quick settings"
            s.setTextColor(MUTED)
        }
        updateSetupCard()
        Thread {
            val priv = PrivilegedShell.mode()
            val alive = priv == PrivilegedShell.Mode.NONE && PrivilegedShell.shizukuAlive()
            runOnUiThread {
                permStatus["priv"]?.let { s ->
                    when (priv) {
                        PrivilegedShell.Mode.ROOT -> {
                            s.text = "✓ Enabled (Root)"
                            s.setTextColor(OK_GREEN)
                        }
                        PrivilegedShell.Mode.SHIZUKU -> {
                            s.text = "✓ Enabled (Shizuku)"
                            s.setTextColor(OK_GREEN)
                        }
                        PrivilegedShell.Mode.NONE -> {
                            s.text = if (alive) "Shizuku running (unauthorized)" else "Not detected (optional)"
                            s.setTextColor(MUTED)
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePerms()
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQ_MIC) {
            AgentBus.log(if (granted) "Microphone permission granted" else "Microphone permission not granted: press-to-speak unavailable")
        } else if (requestCode == REQ_SMS) {
            AgentBus.log(if (granted) "SMS permission granted" else "SMS permission not granted: sms command unavailable")
        }
    }

    // ------------------------------------------------------------ actions

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun selectedMode(): Mode {
        val rb = modeGroup.findViewById<RadioButton>(modeGroup.checkedRadioButtonId)
        return rb?.tag as? Mode ?: Mode.DRY_RUN
    }

    private fun startFlow() {
        val url = urlInput.text.toString().trim()
        val ep = parseEndpoint(url)
        if (ep == null) {
            toast("Brain address must start with ws:// or wss://")
            return
        }
        if (!ep.loopback && !url.startsWith("wss://", ignoreCase = true)) {
            toast("Remote brain addresses require wss://")
            return
        }
        prefs.brainUrl = url
        val mode = selectedMode()
        prefs.mode = mode
        prefs.driveConsent = consentCheck.isChecked
        prefs.speakReplies = speakCheck.isChecked
        saveBrainSettings()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Grant microphone permission first")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        if (mode == Mode.DRIVE && !consentCheck.isChecked) {
            toast("Drive mode requires checking \"I agree…\"")
            return
        }
        if ((mode == Mode.BACKGROUND || mode == Mode.DRIVE) && !(FreefallAccessibilityService.isReady() || accessibilityEnabled())) {
            AgentBus.log("Hint: accessibility service not enabled, tap/input/scroll commands will be rejected (no_target_app)")
        }
        if (mode == Mode.DRIVE && !Settings.canDrawOverlays(this)) {
            AgentBus.log("Hint: floating window not authorized, confirmation requests will not be sent (risky operations treated as denied), and drawings are not shown")
        }
        val a11yCapture = FreefallAccessibilityService.isReady()
        val shizukuCapture = !a11yCapture && PrivilegedShell.mode() == PrivilegedShell.Mode.SHIZUKU &&
            PrivilegedShell.waitForShizukuService(1500)
        if (a11yCapture || shizukuCapture) {
            AgentBus.log(if (a11yCapture) "Using accessibility screenshot (Android 11+), skipping screen-recording authorization" else "Using Shizuku UiAutomation screenshot, skipping screen-recording authorization")
            val i = Intent(this, FreefallService::class.java)
                .setAction(FreefallService.ACTION_START)
                .putExtra(FreefallService.EXTRA_URL, prefs.brainUrl)
                .putExtra(FreefallService.EXTRA_MODE, prefs.mode.wire)
                .putExtra(FreefallService.EXTRA_CONSENT, prefs.driveConsent)
                .putExtra(FreefallService.EXTRA_SPEAK, prefs.speakReplies)
            startForegroundService(i)
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Activity result API not used to keep the project free of AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_EXPORT_LOG) {
            if (resultCode == RESULT_OK && data?.data != null) {
                Thread {
                    val ok = runCatching {
                        val text = File(filesDir, "freefall.log").takeIf { it.isFile }?.readText()
                            ?: logBuffer.toString()
                        contentResolver.openOutputStream(data.data!!)?.use { it.write(text.toByteArray()) }
                            ?: error("Cannot open output stream")
                    }.isSuccess
                    runOnUiThread {
                        toast(if (ok) "Log exported" else "Log export failed")
                        AgentBus.log(if (ok) "Log exported" else "Log export failed")
                    }
                }.apply { isDaemon = true; start() }
            }
            return
        }
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            AgentBus.log("Screen recording authorization cancelled")
            return
        }
        val i = Intent(this, FreefallService::class.java)
            .setAction(FreefallService.ACTION_START)
            .putExtra(FreefallService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(FreefallService.EXTRA_RESULT_DATA, data)
            .putExtra(FreefallService.EXTRA_URL, prefs.brainUrl)
            .putExtra(FreefallService.EXTRA_MODE, prefs.mode.wire)
            .putExtra(FreefallService.EXTRA_CONSENT, prefs.driveConsent)
            .putExtra(FreefallService.EXTRA_SPEAK, prefs.speakReplies)
        startForegroundService(i)
    }

    private fun sendTyped() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        val svc = FreefallService.instance
        if (svc == null || !AgentBus.state.running) {
            toast("Tap \"Start\" first")
            return
        }
        svc.sendText(t)
        input.setText("")
    }

    // ------------------------------------------------------------ AgentBus

    override fun onState(state: AgentBus.State) {
        headerStatus.text = if (state.running) "Running" else "Not running"
        headerStatus.setTextColor(
            when {
                !state.running -> MUTED
                state.label == "Paused" || state.label == "Waiting for you" -> WARN
                else -> OK_GREEN
            },
        )
        statusText.text = if (state.running) {
            state.label + (state.detail?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
        } else {
            "Not running"
        }
        statusText.setTextColor(
            when {
                !state.running -> MUTED
                state.label == "Paused" || state.label == "Waiting for you" -> WARN
                state.label == "Listening" || state.label == "Working" || state.label == "Thinking" || state.label == "Speaking" -> OK_GREEN
                else -> TEXT
            },
        )
        val info = buildList {
            state.session?.takeIf { it.isNotBlank() }?.let { add("Session $it") }
            state.info?.takeIf { it.isNotBlank() }?.let { add(it) }
            state.error?.takeIf { it.isNotBlank() }?.let { add("⚠ $it") }
        }.joinToString("\n").ifEmpty { "Service not started" }
        infoText.text = info
        startBtn.text = when {
            !state.running -> "Start"
            state.paused -> "Resume"
            else -> "Pause"
        }
        startBtn.background = rounded(
            if (state.running && !state.paused) Color.parseColor("#2A3245") else ACCENT,
            12f,
            if (state.running && !state.paused) BORDER else null,
        )
        startBtn.alpha = 1f
        stopBtn.alpha = if (state.running) 1f else 0.45f
        stopBtn.isEnabled = state.running
        pttBtn.alpha = if (state.running) 1f else 0.55f
        continuousBtn.alpha = if (state.running) 1f else 0.55f
        continuousBtn.isEnabled = state.running
        continuousBtn.text = if (state.continuous) "Continuous conversation: on (speak directly, tap to turn off)" else "Continuous conversation: off (auto-detect speech and send)"
        continuousBtn.setTextColor(if (state.continuous) Color.WHITE else TEXT)
        continuousBtn.background = rounded(if (state.continuous) ACCENT_SOFT else Color.parseColor("#1B2436"), 12f, if (state.continuous) ACCENT else BORDER)
        wakeBtn.alpha = if (state.running) 1f else 0.55f
        wakeBtn.isEnabled = state.running
        wakeBtn.text = if (state.wake) "Voice wake: on (say「小爱同学」)  (Chinese model)" else "Voice wake: off (say「小爱同学」to wake)  (Chinese model)"
        wakeBtn.setTextColor(if (state.wake) Color.WHITE else TEXT)
        wakeBtn.background = rounded(if (state.wake) ACCENT_SOFT else Color.parseColor("#1B2436"), 12f, if (state.wake) ACCENT else BORDER)
        input.isEnabled = state.running
        sendBtn.alpha = if (state.running) 1f else 0.45f
    }

    override fun onLog(line: String) {
        logBuffer.append(line).append('\n')
        if (logBuffer.length > 9000) logBuffer.delete(0, logBuffer.length - 6500)
        logText.text = logBuffer
    }
}
