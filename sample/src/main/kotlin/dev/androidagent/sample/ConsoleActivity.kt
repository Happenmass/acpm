package dev.androidagent.sample

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import dev.androidagent.client.McpTurnOutcome
import dev.androidagent.sample.ui.AcpmComponents.CircularMemoryRingView
import dev.androidagent.sample.ui.AcpmComponents.MemoryAreaChartView
import dev.androidagent.sample.ui.AcpmComponents.SegmentedMemoryBarView
import dev.androidagent.sample.ui.AcpmComponents.TabItem
import dev.androidagent.sample.ui.AcpmComponents.ToastController
import dev.androidagent.sample.ui.AcpmComponents.borderedButton
import dev.androidagent.sample.ui.AcpmComponents.brandMarkView
import dev.androidagent.sample.ui.AcpmComponents.capabilityBadge
import dev.androidagent.sample.ui.AcpmComponents.column
import dev.androidagent.sample.ui.AcpmComponents.copyIconButton
import dev.androidagent.sample.ui.AcpmComponents.destructiveButton
import dev.androidagent.sample.ui.AcpmComponents.dividerView
import dev.androidagent.sample.ui.AcpmComponents.dp
import dev.androidagent.sample.ui.AcpmComponents.dpF
import dev.androidagent.sample.ui.AcpmComponents.emptyStateCard
import dev.androidagent.sample.ui.AcpmComponents.glassCard
import dev.androidagent.sample.ui.AcpmComponents.innerWell
import dev.androidagent.sample.ui.AcpmComponents.kpiCard
import dev.androidagent.sample.ui.AcpmComponents.kvRow
import dev.androidagent.sample.ui.AcpmComponents.label
import dev.androidagent.sample.ui.AcpmComponents.padDp
import dev.androidagent.sample.ui.AcpmComponents.primaryButton
import dev.androidagent.sample.ui.AcpmComponents.row
import dev.androidagent.sample.ui.AcpmComponents.sectionHeader
import dev.androidagent.sample.ui.AcpmComponents.segmentedTabBar
import dev.androidagent.sample.ui.AcpmComponents.spaced
import dev.androidagent.sample.ui.AcpmComponents.statusPill
import dev.androidagent.sample.ui.AcpmComponents.tintedIcon
import dev.androidagent.sample.ui.AcpmPalette
import dev.androidagent.sample.ui.AcpmTheme
import dev.androidagent.sample.ui.AppearanceMode
import dev.androidagent.sdk.AgentActivity
import dev.androidagent.sdk.AgentRuntime
import dev.androidagent.sdk.DeviceSupport
import dev.androidagent.sdk.RunStatus
import dev.androidagent.speech.HtpAsr
import dev.androidagent.speech.HtpAvailability
import dev.androidagent.speech.HtpServiceState
import dev.androidagent.speech.HtpServiceStatus
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ConsoleActivity : Activity() {
    private lateinit var rootFrame: FrameLayout
    private lateinit var headerStatusSlot: FrameLayout
    private lateinit var tabsSlot: FrameLayout
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var palette: AcpmPalette
    private var toast: ToastController? = null

    private var scope: CoroutineScope? = null
    private var section = Section.OVERVIEW
    private val models by lazy { SpeechModels(this) }
    private val modelManager by lazy { (application as SampleAgentHost).asrModelManager }
    private val agent by lazy { AgentRuntime.get(this) }
    private var agentStatus = emptyList<AgentActivity>()
    private var availableBackends = emptySet<String>()
    private var agentSupported: Boolean? = null
    private var availableAsr: HtpAvailability? = null
    private var availableSpeakers = false
    private var service = SpeechServiceActivity()
    private val speechFailures by lazy { SpeechFailures(this) }
    private var recentSpeechFailures = emptyList<SpeechFailure>()
    private var htp = HtpServiceStatus()
    private val memory = ArrayDeque<Long>()
    private var hardwareInfo: DeviceHardwareInfo? = null
    private var recommendation: HardwareRecommendation? = null
    private var modelSnapshot: AsrModelStoreSnapshot? = null
    private var selectedBundleOverride: AsrSocBundle? = null
    private var activeProgressBar: ProgressBar? = null
    private var activeProgressLabel: TextView? = null
    private val zh get() = resources.configuration.locales[0].language == "zh"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        section = if (savedInstanceState != null) {
            Section.entries.getOrElse(savedInstanceState.getInt("section")) { Section.OVERVIEW }
        } else if (intent?.getStringExtra(EXTRA_SECTION) == SECTION_MODELS) {
            Section.MODELS
        } else {
            Section.OVERVIEW
        }
        rootFrame = FrameLayout(this)
        setContentView(rootFrame)
        rebuildShell()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra(EXTRA_SECTION) == SECTION_MODELS) {
            section = Section.MODELS
            if (::scroll.isInitialized) scroll.scrollTo(0, 0)
            drawTabs()
            updateBody()
        }
    }

    override fun onStart() {
        super.onStart()
        modelManager.refreshInstalled()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).apply {
            launch {
                agentSupported = DeviceSupport.check(this@ConsoleActivity) is DeviceSupport.Supported
                withContext(Dispatchers.IO) { runCatching { models.prepareRuntime() } }
            }
            launch {
                val info = DeviceGpuAdvisor.probe(applicationContext)
                hardwareInfo = info
                recommendation = DeviceGpuAdvisor.recommend(info)
                if (section == Section.MODELS) updateBody()
            }
            launch {
                var lastStructureKey: Any? = null
                modelManager.snapshot.collect { snap ->
                    val structureKey = listOf(
                        snap.installed.map { it.variant to it.bundle },
                        snap.active?.let { it.variant to it.bundle },
                        snap.selectedSource,
                        snap.download.phase,
                        snap.download.variant,
                        snap.download.bundle,
                        snap.download.errorMessage,
                    )
                    modelSnapshot = snap
                    if (structureKey != lastStructureKey) {
                        lastStructureKey = structureKey
                        availableAsr = withContext(Dispatchers.IO) { models.asrAvailability() }
                        drawHeaderStatus()
                        drawTabs()
                        if (section == Section.MODELS || section == Section.OVERVIEW) updateBody()
                    } else if (snap.download.isActive && section == Section.MODELS) {
                        updateDownloadProgressInPlace(snap.download)
                    }
                }
            }
            launch {
                McpRegistrations.records.collect {
                    drawTabs()
                    if (section == Section.MCP) updateBody()
                }
            }
            launch {
                var lastModelsPollKey: Any? = null
                while (true) {
                    val (availability, pss, failures) = withContext(Dispatchers.IO) {
                        Triple(
                            models.asrAvailability() to models.speakerModelsAvailable,
                            Debug.getPss(),
                            speechFailures.recent(),
                        )
                    }
                    availableAsr = availability.first
                    availableSpeakers = availability.second
                    recentSpeechFailures = failures
                    availableBackends = agent.installedBackends().map { it.backend.name }.toSet()
                    agentStatus = agent.activity()
                    service = AiSpeechService.activity.value
                    htp = HtpAsr.serviceStatus()
                    memory.addLast(pss)
                    if (memory.size > 30) memory.removeFirst()
                    drawHeaderStatus()
                    drawTabs()
                    val downloadingInModels = section == Section.MODELS && modelSnapshot?.download?.isActive == true
                    val modelsPollKey = Triple(availableAsr, availableSpeakers, htp)
                    if (section == Section.MODELS) {
                        if (!downloadingInModels && modelsPollKey != lastModelsPollKey) {
                            lastModelsPollKey = modelsPollKey
                            updateBody()
                        }
                    } else if (section != Section.MCP) {
                        lastModelsPollKey = modelsPollKey
                        updateBody()
                    }
                    delay(2_000)
                }
            }
        }
    }

    override fun onStop() {
        scope?.cancel()
        scope = null
        toast?.clear()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("section", section.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun rebuildShell() {
        val prevScroll = if (::scroll.isInitialized) scroll.scrollY else 0
        palette = AcpmTheme.palette(this)
        AcpmTheme.applySystemBars(this, palette)
        toast?.clear()
        rootFrame.removeAllViews()
        rootFrame.setBackgroundColor(palette.windowBg)

        val shell = column(this).apply {
            setBackgroundColor(palette.windowBg)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                }
                insets
            }
        }

        val topBar = row(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            padDp(AcpmTheme.SPACING_L, 12, AcpmTheme.SPACING_L, 10)
            addView(brandMarkView(this@ConsoleActivity, 36), LinearLayout.LayoutParams(dp(this@ConsoleActivity, 36), dp(this@ConsoleActivity, 36)))
            addView(column(this@ConsoleActivity).apply {
                padDp(11, 0, 8, 0)
                addView(row(this@ConsoleActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(this@ConsoleActivity, "AI SDK", 18f, palette.textPrimary, bold = true))
                    headerStatusSlot = FrameLayout(this@ConsoleActivity).apply {
                        padDp(8, 0, 0, 0)
                    }
                    addView(headerStatusSlot)
                })
                addView(label(this@ConsoleActivity, "${t("Runtime console", "运行控制台")} · ${Build.MODEL}", 12f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(appearanceButton())
        }
        shell.addView(topBar)

        tabsSlot = FrameLayout(this).apply {
            padDp(AcpmTheme.SPACING_L, 2, AcpmTheme.SPACING_L, 10)
        }
        shell.addView(tabsSlot)

        body = column(this).apply {
            padDp(AcpmTheme.SPACING_L, 4, AcpmTheme.SPACING_L, 28)
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(body)
        }
        shell.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rootFrame.addView(shell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        toast = ToastController(rootFrame)

        drawHeaderStatus()
        drawTabs()
        updateBody()
        scroll.post { scroll.scrollTo(0, prevScroll) }
    }

    private fun appearanceButton(): View {
        val mode = AcpmTheme.loadMode(this)
        val text = when (mode) {
            AppearanceMode.SYSTEM -> t("Auto", "自动")
            AppearanceMode.LIGHT -> t("Light", "浅色")
            AppearanceMode.DARK -> t("Dark", "深色")
        }
        return row(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(palette.innerWellBg)
                cornerRadius = dpF(this@ConsoleActivity, 999f)
                setStroke(maxOf(1, dp(this@ConsoleActivity, 1)), palette.cardBorder)
            }
            padDp(9, 6, 10, 6)
            addView(tintedIcon(this@ConsoleActivity, R.drawable.ic_acpm_theme, 14, palette.textSecondary))
            addView(label(this@ConsoleActivity, text, 11.5f, palette.textSecondary, bold = true).apply {
                padDp(5, 0, 0, 0)
            })
            setOnClickListener {
                AcpmTheme.cycleMode(this@ConsoleActivity)
                rebuildShell()
            }
        }
    }

    private fun drawHeaderStatus() {
        if (!::headerStatusSlot.isInitialized) return
        headerStatusSlot.removeAllViews()
        headerStatusSlot.addView(statusPill(this, palette, htpState(), htpColor(), pulsing = isHtpTransient()))
    }

    private fun drawTabs() {
        if (!::tabsSlot.isInitialized) return
        tabsSlot.removeAllViews()
        val activeMcpCount = McpRegistrations.records.value.count { it.outcome == null }
        val items = listOf(
            TabItem(t("Overview", "概览"), recentSpeechFailures.size, palette.orange),
            TabItem("Agents"),
            TabItem(t("Models", "模型")),
            TabItem("MCP", activeMcpCount, palette.purple),
        )
        tabsSlot.addView(segmentedTabBar(this, palette, items, section.ordinal) { index ->
            section = Section.entries[index]
            scroll.scrollTo(0, 0)
            drawTabs()
            updateBody()
        })
    }

    private fun updateBody() {
        val previousScroll = scroll.scrollY
        activeProgressBar = null
        activeProgressLabel = null
        body.removeAllViews()
        when (section) {
            Section.OVERVIEW -> overview()
            Section.AGENTS -> agents()
            Section.MODELS -> modelDetails()
            Section.MCP -> mcpDetails()
        }
        scroll.post { scroll.scrollTo(0, previousScroll) }
    }

    private fun overview() {
        val pssKiB = memory.lastOrNull()?.takeIf { it > 0 } ?: 0L
        val htpRssKiB = htp.memoryRssKiB ?: 0L
        val totalKiB = pssKiB + htpRssKiB
        val totalMiB = totalKiB / 1024.0
        val peakKiB = maxOf(totalKiB, (memory.maxOrNull() ?: 0L) + (htp.peakRssKiB ?: htpRssKiB))
        val ceilingMiB = maxOf(512.0, ceil((peakKiB / 1024.0) / 512.0) * 512.0)
        val ringRatio = if (totalKiB > 0) (totalMiB / ceilingMiB).toFloat().coerceIn(0.04f, 1f) else 0f

        body.addView(glassCard(this, palette) {
            addView(row(this@ConsoleActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                val ring = CircularMemoryRingView(this@ConsoleActivity).apply {
                    val primary = if (totalKiB > 0) String.format(Locale.ROOT, "%.0f", totalMiB) else "—"
                    setState(ringRatio, primary, "MiB · PSS+HTP", htpColor(), palette)
                }
                addView(ring, LinearLayout.LayoutParams(dp(this@ConsoleActivity, 92), dp(this@ConsoleActivity, 92)))

                addView(column(this@ConsoleActivity).apply {
                    padDp(16, 0, 0, 0)
                    addView(row(this@ConsoleActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            label(this@ConsoleActivity, t("On-device inference", "端侧推理"), 15.5f, palette.textPrimary, bold = true),
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(statusPill(this@ConsoleActivity, palette, htpState(), htpColor(), pulsing = isHtpTransient()))
                    })
                    addView(row(this@ConsoleActivity).apply {
                        padDp(0, 6, 0, 0)
                        addView(capabilityBadge(this@ConsoleActivity, palette, "HTP · Qwen3-ASR", R.drawable.ic_acpm_cpu, palette.teal))
                    })
                    addView(label(this@ConsoleActivity, asrDetails(), 12f, palette.textSecondary).apply {
                        padDp(0, 6, 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })

            addView(SegmentedMemoryBarView(this@ConsoleActivity).apply {
                val segments = buildList {
                    if (pssKiB > 0) {
                        add(SegmentedMemoryBarView.Segment("SDK PSS", mib(pssKiB), pssKiB / 1024.0, palette.indigo))
                    }
                    if (htpRssKiB > 0) {
                        add(SegmentedMemoryBarView.Segment("HTP RSS", mib(htpRssKiB), htpRssKiB / 1024.0, palette.teal))
                    }
                }
                setSegments(
                    segments,
                    ceilingMiB,
                    t("Collecting runtime memory metrics…", "正在采集运行时内存指标…"),
                    palette,
                )
            }, spaced(this@ConsoleActivity, 14))

            if (availableAsr == HtpAvailability.MODELS_NOT_INSTALLED) {
                addView(borderedButton(
                    this@ConsoleActivity,
                    palette,
                    t("Download Qwen3-ASR model", "下载 Qwen3-ASR 模型"),
                    accentColor = palette.teal,
                ) {
                    section = Section.MODELS
                    scroll.scrollTo(0, 0)
                    drawTabs()
                    updateBody()
                }, spaced(this@ConsoleActivity, 12))
            }
        })

        // 2x2 KPI Grid
        val kpiRow1 = row(this).apply {
            addView(kpiCard(
                this@ConsoleActivity,
                palette,
                t("Service requests", "服务请求"),
                service.completed.toString(),
                t("Active ${service.active} · Failed ${service.failed}", "处理中 ${service.active} · 失败 ${service.failed}"),
                R.drawable.ic_acpm_bolt,
                palette.teal,
            ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

            addView(kpiCard(
                this@ConsoleActivity,
                palette,
                t("Agent sessions", "Agent 会话"),
                agentStatus.sumOf { it.sessions }.toString(),
                t("${agentStatus.sumOf { it.turns }} turns", "${agentStatus.sumOf { it.turns }} 个回合"),
                R.drawable.ic_acpm_agent,
                palette.indigo,
            ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(this@ConsoleActivity, 10)
            })
        }
        body.addView(kpiRow1, spaced(this, 12))

        val readyEngines = (if (availableAsr == HtpAvailability.READY) 1 else 0) + (if (availableSpeakers) 2 else 0)
        val kpiRow2 = row(this).apply {
            addView(kpiCard(
                this@ConsoleActivity,
                palette,
                "HTP Worker RSS",
                htp.memoryRssKiB?.let(::mib) ?: "—",
                "${t("Peak", "峰值")} ${htp.peakRssKiB?.let(::mib) ?: "—"}",
                R.drawable.ic_acpm_cpu,
                palette.cyan,
            ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

            addView(kpiCard(
                this@ConsoleActivity,
                palette,
                t("Speech engines", "语音引擎"),
                "$readyEngines / 3",
                "ASR · VAD · Speaker",
                R.drawable.ic_acpm_cube,
                palette.purple,
            ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(this@ConsoleActivity, 10)
            })
        }
        body.addView(kpiRow2, spaced(this, 10))

        // Memory Trend Card
        body.addView(glassCard(this, palette) {
            val peakPss = memory.maxOrNull()?.takeIf { it > 0 }?.let(::mib) ?: "—"
            addView(sectionHeader(
                this@ConsoleActivity,
                palette,
                t("Memory trend", "内存趋势"),
                R.drawable.ic_acpm_chart,
                palette.cyan,
                trailing = label(this@ConsoleActivity, "${t("Peak", "峰值")} $peakPss", 11.5f, palette.orange, bold = true, tabular = true),
            ))
            if (memory.size < 2) {
                addView(label(this@ConsoleActivity, t("Collecting SDK process PSS samples…", "正在采集 SDK 进程 PSS 样本…"), 12f, palette.textSecondary).apply {
                    padDp(0, 12, 0, 8)
                })
            } else {
                addView(MemoryAreaChartView(this@ConsoleActivity).apply {
                    setSamples(memory.toList(), palette)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(this@ConsoleActivity, 118)).apply {
                    topMargin = dp(this@ConsoleActivity, 10)
                })
            }
            addView(dividerView(this@ConsoleActivity, palette), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(this@ConsoleActivity, 1))).apply {
                topMargin = dp(this@ConsoleActivity, 10)
                bottomMargin = dp(this@ConsoleActivity, 6)
            })
            addView(kvRow(this@ConsoleActivity, palette, t("SDK process PSS", "SDK 应用进程 PSS"), pssKiB.takeIf { it > 0 }?.let(::mib) ?: "—"))
            addView(kvRow(this@ConsoleActivity, palette, t("HTP worker · last RSS", "HTP worker · 最近 RSS"), htp.memoryRssKiB?.let(::mib) ?: "—"))
            addView(kvRow(this@ConsoleActivity, palette, t("HTP worker · peak RSS", "HTP worker · 峰值 RSS"), htp.peakRssKiB?.let(::mib) ?: "—"))
        }, spaced(this, 12))

        // Caller Stats Card
        body.addView(glassCard(this, palette) {
            val summary = "${t("Active", "处理中")} ${service.active} · ${t("Failed", "失败")} ${service.failed}"
            addView(sectionHeader(
                this@ConsoleActivity,
                palette,
                t("Service calls", "服务调用"),
                R.drawable.ic_acpm_link,
                palette.blue,
                trailing = label(this@ConsoleActivity, summary, 11.5f, if (service.failed > 0) palette.red else palette.textSecondary, tabular = true),
            ))
            if (service.callers.isEmpty()) {
                addView(label(this@ConsoleActivity, t("Waiting for the first client request", "等待客户端发来首个请求"), 12.5f, palette.textSecondary).apply {
                    padDp(0, 8, 0, 0)
                })
            } else {
                val chipsRow = row(this@ConsoleActivity)
                service.callers.entries.sortedByDescending { it.value }.forEachIndexed { idx, (caller, count) ->
                    chipsRow.addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 8) {
                        addView(label(this@ConsoleActivity, caller, 12.5f, palette.textPrimary, bold = true))
                        addView(label(this@ConsoleActivity, "$count ${t("calls", "次")}", 11.5f, palette.textSecondary, tabular = true))
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) marginStart = dp(this@ConsoleActivity, 8)
                    })
                }
                addView(HorizontalScrollView(this@ConsoleActivity).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chipsRow)
                }, spaced(this@ConsoleActivity, 10))
            }
        }, spaced(this, 12))

        // Recent Inference Failures Card
        body.addView(glassCard(this, palette, tint = if (recentSpeechFailures.isNotEmpty()) palette.orange else null) {
            addView(sectionHeader(
                this@ConsoleActivity,
                palette,
                t("Recent inference failures", "最近推理失败"),
                R.drawable.ic_acpm_stethoscope,
                palette.orange,
            ))
            if (recentSpeechFailures.isEmpty()) {
                addView(row(this@ConsoleActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    padDp(0, 10, 0, 0)
                    addView(tintedIcon(this@ConsoleActivity, R.drawable.ic_acpm_check, 16, palette.green))
                    addView(label(this@ConsoleActivity, t("No recent inference failures", "最近无推理或加载失败记录"), 12.5f, palette.textSecondary).apply {
                        padDp(8, 0, 0, 0)
                    })
                })
            } else {
                recentSpeechFailures.forEach { failure ->
                    val operation = when (failure.operation) {
                        "ASR" -> "ASR"
                        "SPEAKERS" -> t("Speaker analysis", "说话人分析")
                        else -> t("Service status", "服务状态")
                    }
                    val time = DateFormat.format("yyyy-MM-dd HH:mm:ss", failure.atMs)
                    val pid = failure.servicePid.takeIf { it > 0 }?.let { " · PID $it" }.orEmpty()
                    val detail = listOfNotNull(failure.detail, failure.nativeCode).joinToString(" · ")
                    val copyPayload = buildString {
                        append("operation=").append(failure.operation)
                        append(" caller=").append(failure.caller)
                        failure.requestId?.let { append(" req=").append(it) }
                        append(" stage=").append(failure.stage)
                        append(" reason=").append(failure.reason)
                        append(" detail=").append(detail)
                        append(" elapsedMs=").append(failure.elapsedMs)
                    }
                    addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 10) {
                        addView(row(this@ConsoleActivity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(statusPill(this@ConsoleActivity, palette, "${failure.stage} / ${failure.reason}", palette.red))
                            addView(View(this@ConsoleActivity), LinearLayout.LayoutParams(0, 1, 1f))
                            addView(copyIconButton(this@ConsoleActivity, palette, t("Copy failure diagnostic", "复制失败诊断"), { copyPayload }) {
                                toast?.show(t("Diagnostic copied", "已复制诊断信息"), palette)
                            })
                        })
                        addView(label(this@ConsoleActivity, "$operation · ${failure.caller}", 13f, palette.textPrimary, bold = true).apply {
                            padDp(0, 6, 0, 0)
                        })
                        addView(label(this@ConsoleActivity, "$time · ${failure.elapsedMs} ms$pid", 11.5f, palette.textSecondary, tabular = true).apply {
                            padDp(0, 2, 0, 0)
                        })
                        addView(label(this@ConsoleActivity, detail, 12.5f, palette.textPrimary, mono = true).apply {
                            setTextIsSelectable(true)
                            padDp(0, 6, 0, 0)
                        })
                        failure.requestId?.let { id ->
                            addView(label(this@ConsoleActivity, "${t("Request", "请求")} $id", 11.5f, palette.textSecondary, mono = true).apply {
                                setTextIsSelectable(true)
                                padDp(0, 4, 0, 0)
                            })
                        }
                    }, spaced(this@ConsoleActivity, 8))
                }
            }
        }, spaced(this, 12))
    }

    private fun agents() {
        body.addView(glassCard(this, palette) {
            addView(sectionHeader(this@ConsoleActivity, palette, t("Agent backends", "Agent 后端"), R.drawable.ic_acpm_agent, palette.indigo))
            if (agentStatus.isEmpty()) {
                addView(label(this@ConsoleActivity, t("No backends reported yet", "暂无 Agent 后端状态"), 12.5f, palette.textSecondary).apply {
                    padDp(0, 10, 0, 0)
                })
            } else {
                agentStatus.forEach { item ->
                    val backend = item.backend.name
                    val (state, stateColor) = when {
                        item.awaitingApproval -> t("Awaiting approval", "等待授权") to palette.orange
                        item.running -> t("Running", "运行中") to palette.green
                        backend !in availableBackends -> t("Not installed", "未安装") to palette.orange
                        agentSupported == false -> t("Unsupported", "设备不支持") to palette.red
                        else -> t("Ready", "就绪") to palette.green
                    }
                    addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 10) {
                        addView(row(this@ConsoleActivity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(capabilityBadge(this@ConsoleActivity, palette, "AGENT", R.drawable.ic_acpm_agent, palette.indigo))
                            addView(label(this@ConsoleActivity, backend, 14f, palette.textPrimary, bold = true).apply {
                                padDp(8, 0, 8, 0)
                            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                            addView(statusPill(this@ConsoleActivity, palette, state, stateColor, pulsing = item.running || item.awaitingApproval))
                        })
                        addView(label(
                            this@ConsoleActivity,
                            t("${item.sessions} sessions · ${item.turns} turns", "${item.sessions} 个会话 · ${item.turns} 个回合"),
                            12f,
                            palette.textSecondary,
                            tabular = true,
                        ).apply { padDp(0, 6, 0, 0) })
                        item.lastStatus?.takeIf { !item.running }?.let { status ->
                            val (lastText, lastColor) = when (status) {
                                RunStatus.Succeeded -> t("Succeeded", "完成") to palette.green
                                RunStatus.Failed -> t("Failed", "失败") to palette.red
                                RunStatus.Cancelled -> t("Cancelled", "取消") to palette.orange
                                RunStatus.Interrupted -> t("Interrupted", "中断") to palette.orange
                                RunStatus.Running -> t("Running", "运行中") to palette.green
                            }
                            addView(kvRow(this@ConsoleActivity, palette, t("Last result", "最近回合"), lastText, valueColor = lastColor))
                        }
                        val usage = item.context
                        if (usage != null && usage.limitTokens > 0) {
                            addView(kvRow(this@ConsoleActivity, palette, t("Reported context", "已上报上下文"), "${usage.usedTokens} / ${usage.limitTokens}"))
                            addView(ProgressBar(this@ConsoleActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                                max = 1000
                                progress = (usage.usedTokens.toDouble() / usage.limitTokens * 1000).toInt().coerceIn(0, max)
                                progressTintList = ColorStateList.valueOf(palette.cyan)
                                progressBackgroundTintList = ColorStateList.valueOf(AcpmTheme.withAlpha(palette.textPrimary, 0.10f))
                                contentDescription = t("Reported context usage", "已上报上下文用量")
                            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(this@ConsoleActivity, 10)).apply {
                                topMargin = dp(this@ConsoleActivity, 4)
                            })
                        } else {
                            addView(label(this@ConsoleActivity, t("Context usage not reported", "暂无上下文用量上报"), 11.5f, palette.textSecondary).apply {
                                padDp(0, 4, 0, 0)
                            })
                        }
                    }, spaced(this@ConsoleActivity, 10))
                }
            }
            addView(primaryButton(this@ConsoleActivity, palette, t("Open Agent tools", "打开 Agent 工具")) {
                startActivity(Intent(this@ConsoleActivity, MainActivity::class.java))
            }, spaced(this@ConsoleActivity, 14))
        })

        body.addView(glassCard(this, palette) {
            addView(sectionHeader(this@ConsoleActivity, palette, t("Tools & image output", "工具与图像输出"), R.drawable.ic_acpm_bolt, palette.teal))
            val tools = agentStatus.flatMap { it.tools.entries }.groupingBy { it.key }.fold(0) { total, item -> total + item.value }
            if (tools.isEmpty()) {
                addView(label(this@ConsoleActivity, t("No tool calls reported", "暂无工具调用上报"), 12.5f, palette.textSecondary).apply {
                    padDp(0, 8, 0, 4)
                })
            } else {
                addView(ColumnSpacer(8))
                tools.entries.sortedByDescending { it.value }.forEach { (kind, count) ->
                    addView(kvRow(this@ConsoleActivity, palette, kind, count.toString(), monoValue = true))
                }
            }
            addView(kvRow(this@ConsoleActivity, palette, t("Images reported by ACP", "ACP 上报的图像"), agentStatus.sumOf { it.images }.toString()))
        }, spaced(this, 12))
    }

    private fun modelDetails() {
        val info = hardwareInfo
        val rec = recommendation
        val snap = modelSnapshot ?: modelManager.snapshot.value
        val targetBundle = selectedBundleOverride ?: rec?.recommendedBundle ?: AsrSocBundle.SM8850_O3
        val dl = snap.download

        // Card 1: Hardware Detection & Model Recommendation
        body.addView(glassCard(this, palette) {
            val (hwPillText, hwPillColor, hwPulsing) = when {
                rec == null -> Triple(t("Detecting", "检测中"), palette.orange, true)
                rec.supported -> Triple(t("Matched", "已适配"), palette.green, false)
                else -> Triple(t("Unsupported", "未适配"), palette.orange, false)
            }
            addView(sectionHeader(
                this@ConsoleActivity,
                palette,
                t("Hardware & recommendation", "硬件适配与推荐"),
                R.drawable.ic_acpm_cpu,
                palette.indigo,
                trailing = statusPill(this@ConsoleActivity, palette, hwPillText, hwPillColor, pulsing = hwPulsing),
            ))
            addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 9) {
                val gpuText = info?.gpuRenderer?.ifBlank { null } ?: t("Detecting…", "检测中…")
                val socText = when {
                    rec?.recommendedBundle != null && info?.socModel?.isNotBlank() == true ->
                        if (info.socModel.equals(rec.recommendedBundle.socCode, ignoreCase = true)) {
                            "${rec.recommendedBundle.socCode} · ${rec.recommendedBundle.socLabel}"
                        } else {
                            "${info.socModel} (${rec.recommendedBundle.socCode})"
                        }
                    rec?.recommendedBundle != null ->
                        "${rec.recommendedBundle.socCode} · ${rec.recommendedBundle.socLabel}"
                    info?.socModel?.isNotBlank() == true -> info.socModel
                    info?.boardPlatform?.isNotBlank() == true -> info.boardPlatform
                    else -> t("Detecting…", "检测中…")
                }
                val hexagonText = rec?.recommendedBundle?.hexagon?.uppercase() ?: "—"
                val qairtText = rec?.recommendedBundle?.qairtVersion ?: "—"
                val ramStorageText = if (info != null) {
                    val ramGb = if (info.totalRamBytes > 0) formatGb(info.totalRamBytes) else "—"
                    val freeGb = if (info.availableStorageBytes > 0) formatGb(info.availableStorageBytes) else "—"
                    "$ramGb RAM · $freeGb ${t("free", "可用")}"
                } else {
                    "—"
                }
                addView(kvRow(this@ConsoleActivity, palette, "GPU", gpuText, monoValue = true))
                addView(kvRow(this@ConsoleActivity, palette, "SoC", socText))
                addView(kvRow(this@ConsoleActivity, palette, "Hexagon NPU", hexagonText, monoValue = true))
                addView(kvRow(this@ConsoleActivity, palette, "QAIRT", qairtText, monoValue = true))
                addView(kvRow(this@ConsoleActivity, palette, t("Memory & storage", "内存与空间"), ramStorageText))
                if (rec != null) {
                    addView(dividerView(this@ConsoleActivity, palette), LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        maxOf(1, dp(this@ConsoleActivity, 1)),
                    ).apply {
                        topMargin = dp(this@ConsoleActivity, 6)
                        bottomMargin = dp(this@ConsoleActivity, 6)
                    })
                    addView(label(
                        this@ConsoleActivity,
                        t(rec.reasonEn, rec.reasonCn),
                        12f,
                        if (rec.supported) palette.textSecondary else palette.orange,
                    ).apply {
                        setLineSpacing(dpF(this@ConsoleActivity, 2.5f), 1f)
                    })
                }
            }, spaced(this@ConsoleActivity, 10))
        })

        // Card 2: Qwen3-ASR Model Download & Runtime
        body.addView(glassCard(this, palette) {
            addView(row(this@ConsoleActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(capabilityBadge(this@ConsoleActivity, palette, "ASR", R.drawable.ic_acpm_waveform, palette.teal))
                addView(label(this@ConsoleActivity, "Qwen3-ASR", 15.5f, palette.textPrimary, bold = true).apply {
                    padDp(8, 0, 8, 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(statusPill(this@ConsoleActivity, palette, htpState(), htpColor(), pulsing = isHtpTransient()))
            })
            addView(label(this@ConsoleActivity, asrDetails(), 12.5f, palette.textSecondary).apply {
                padDp(0, 8, 0, 0)
            })

            // Download source switcher
            addView(label(this@ConsoleActivity, t("Download source", "下载源"), 12f, palette.textSecondary, bold = true).apply {
                padDp(0, 12, 0, 6)
            })
            val sourceItems = ModelDownloadSource.entries.map { src ->
                TabItem(t(src.displayEn, src.displayCn))
            }
            val selectedSourceIdx = ModelDownloadSource.entries.indexOf(snap.selectedSource).coerceAtLeast(0)
            addView(segmentedTabBar(this@ConsoleActivity, palette, sourceItems, selectedSourceIdx) { idx ->
                val chosen = ModelDownloadSource.entries[idx]
                if (dl.isActive && chosen != snap.selectedSource) {
                    toast?.show(t("Cancel active download before switching source", "请先取消当前下载再切换下载源"), palette)
                } else {
                    modelManager.setSource(chosen)
                }
            })

            // Target SoC package selector
            addView(label(this@ConsoleActivity, t("Target SoC bundle", "目标 SoC 模型包"), 12f, palette.textSecondary, bold = true).apply {
                padDp(0, 12, 0, 6)
            })
            addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 10) {
                addView(row(this@ConsoleActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(this@ConsoleActivity, targetBundle.directory, 13.5f, palette.textPrimary, bold = true, mono = true).apply {
                        padDp(0, 0, 8, 0)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (targetBundle == rec?.recommendedBundle) {
                        addView(capabilityBadge(this@ConsoleActivity, palette, t("Auto-matched", "自动适配"), tint = palette.green))
                    } else if (targetBundle.isDeviceVerified) {
                        addView(capabilityBadge(this@ConsoleActivity, palette, t("Verified", "真机实测"), tint = palette.teal))
                    }
                })
                addView(label(
                    this@ConsoleActivity,
                    "${targetBundle.socCode} · ${targetBundle.socLabel} · ${targetBundle.hexagon.uppercase()} · QAIRT ${targetBundle.qairtVersion}",
                    11.5f,
                    palette.textSecondary,
                ).apply { padDp(0, 4, 0, 8) })
                addView(borderedButton(this@ConsoleActivity, palette, t("Switch target package", "切换适配包")) {
                    showBundlePickerDialog(targetBundle, rec?.recommendedBundle)
                })
            })

            // Model variants: 0.6B and 1.7B
            for (variant in AsrModelVariant.entries) {
                val installedTarget = snap.installed.firstOrNull { it.variant == variant && it.bundle == targetBundle }
                val installedOther = if (installedTarget == null) {
                    snap.installed.firstOrNull { it.variant == variant }
                } else null
                val isActiveTarget = snap.active?.variant == variant && snap.active.bundle == targetBundle
                val isThisDownloading = dl.isActive && dl.variant == variant && dl.bundle == targetBundle
                val isThisFailed = dl.phase == AsrDownloadPhase.FAILED && dl.variant == variant && dl.bundle == targetBundle
                val isThisCancelled = dl.phase == AsrDownloadPhase.CANCELLED && dl.variant == variant && dl.bundle == targetBundle
                val isRecommended = rec?.recommendedVariant == variant

                addView(innerWell(
                    this@ConsoleActivity,
                    palette,
                    paddingHDp = 12,
                    paddingVDp = 10,
                    borderColor = if (isActiveTarget) AcpmTheme.withAlpha(palette.green, 0.45f) else null,
                ) {
                    addView(row(this@ConsoleActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(label(this@ConsoleActivity, variant.displayName, 14f, palette.textPrimary, bold = true))
                        if (isRecommended) {
                            addView(capabilityBadge(this@ConsoleActivity, palette, t("Recommended", "推荐"), tint = palette.indigo).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ).apply { marginStart = dp(this@ConsoleActivity, 6) }
                            })
                        }
                        addView(View(this@ConsoleActivity), LinearLayout.LayoutParams(0, 1, 1f))
                        val (pillLabel, pillCol, pillPulse) = when {
                            isActiveTarget -> Triple(t("Active", "当前使用"), palette.green, false)
                            installedTarget != null -> Triple(t("Installed", "已下载"), palette.teal, false)
                            isThisDownloading -> Triple(t("Downloading", "下载中"), palette.blue, true)
                            else -> Triple(t("Not installed", "未下载"), palette.textSecondary, false)
                        }
                        addView(statusPill(this@ConsoleActivity, palette, pillLabel, pillCol, pulsing = pillPulse))
                    })

                    val metricsText = if (variant == AsrModelVariant.QWEN3_ASR_0_6B) {
                        t("${variant.approxSizeLabel} · 2.04 s / 24s audio", "${variant.approxSizeLabel} · 24 秒音频约 2.04 秒")
                    } else {
                        t("${variant.approxSizeLabel} · 4.84 s / 24s audio", "${variant.approxSizeLabel} · 24 秒音频约 4.84 秒")
                    }
                    addView(label(
                        this@ConsoleActivity,
                        metricsText,
                        11.5f,
                        palette.textSecondary,
                        tabular = true,
                    ).apply { padDp(0, 4, 0, 0) })

                    if (installedOther != null) {
                        val otherActive = snap.active?.variant == variant && snap.active.bundle == installedOther.bundle
                        addView(label(
                            this@ConsoleActivity,
                            t(
                                "Installed for ${installedOther.bundle.directory}" + if (otherActive) " (Active)" else "",
                                "已下载 ${installedOther.bundle.directory}" + if (otherActive) "（当前使用）" else "",
                            ),
                            11.5f,
                            palette.teal,
                        ).apply { padDp(0, 3, 0, 0) })
                    }

                    if (isThisDownloading) {
                        val progressBar = ProgressBar(this@ConsoleActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                            max = 1000
                            progressTintList = ColorStateList.valueOf(palette.brandCyan)
                            progressBackgroundTintList = ColorStateList.valueOf(AcpmTheme.withAlpha(palette.textPrimary, 0.12f))
                        }
                        val progressLabel = label(this@ConsoleActivity, "", 11.5f, palette.textSecondary, mono = true, tabular = true).apply {
                            padDp(0, 4, 0, 8)
                        }
                        activeProgressBar = progressBar
                        activeProgressLabel = progressLabel
                        updateDownloadProgressInPlace(dl)

                        addView(progressBar, LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            dp(this@ConsoleActivity, 10),
                        ).apply { topMargin = dp(this@ConsoleActivity, 8) })
                        addView(progressLabel)
                        addView(destructiveButton(this@ConsoleActivity, palette, t("Cancel download", "取消下载")) {
                            modelManager.cancelDownload()
                        })
                    } else {
                        if (isThisFailed && dl.errorMessage != null) {
                            addView(label(this@ConsoleActivity, dl.errorMessage, 11.5f, palette.red).apply {
                                padDp(0, 6, 0, 0)
                            })
                        } else if (isThisCancelled) {
                            addView(label(
                                this@ConsoleActivity,
                                t("Paused — tap Download to resume", "已暂停，点击下载可断点续传"),
                                11.5f,
                                palette.orange,
                            ).apply { padDp(0, 6, 0, 0) })
                        }

                        addView(row(this@ConsoleActivity).apply {
                            if (installedTarget == null) {
                                val actionLabel = if (isThisFailed || isThisCancelled) {
                                    t("Retry / Resume", "重试 / 续传")
                                } else {
                                    t("Download", "下载")
                                }
                                val btn = if (isRecommended || rec?.recommendedVariant == null) {
                                    primaryButton(this@ConsoleActivity, palette, actionLabel) {
                                        modelManager.startDownload(variant, targetBundle, snap.selectedSource)
                                    }
                                } else {
                                    borderedButton(this@ConsoleActivity, palette, actionLabel, accentColor = palette.brandIndigo) {
                                        modelManager.startDownload(variant, targetBundle, snap.selectedSource)
                                    }
                                }.apply {
                                    isEnabled = !dl.isActive
                                }
                                addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                            } else {
                                if (!isActiveTarget) {
                                    addView(primaryButton(this@ConsoleActivity, palette, t("Use model", "启用模型")) {
                                        scope?.launch {
                                            modelManager.setActive(variant, targetBundle)
                                            toast?.show(t("Switched to ${variant.displayName}", "已切换为 ${variant.displayName}"), palette)
                                        }
                                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                                }
                                addView(destructiveButton(this@ConsoleActivity, palette, t("Delete", "删除")) {
                                    confirmDeleteModel(variant, targetBundle)
                                }, LinearLayout.LayoutParams(
                                    if (isActiveTarget) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    if (isActiveTarget) 1f else 0f,
                                ).apply {
                                    if (!isActiveTarget) marginStart = dp(this@ConsoleActivity, 8)
                                })
                            }
                        }, spaced(this@ConsoleActivity, 8))
                    }
                }, spaced(this@ConsoleActivity, 10))
            }

            // Runtime metrics well
            addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 8) {
                val activeText = snap.active?.let { "${it.variant.displayName} · ${it.bundle.directory}" }
                    ?: if (availableAsr == HtpAvailability.READY) t("Bundled / local", "内置或本地目录") else t("Not installed", "未安装")
                addView(kvRow(this@ConsoleActivity, palette, t("Active model", "当前模型"), activeText))
                addView(kvRow(this@ConsoleActivity, palette, t("Backend", "推理后端"), "Qualcomm HTP"))
                addView(kvRow(this@ConsoleActivity, palette, t("Completed windows", "完成的窗口"), htp.completedWindows.toString()))
                addView(kvRow(this@ConsoleActivity, palette, t("Last Decode", "最近一次 Decode"), htp.lastDecodeMs?.let { String.format(Locale.ROOT, "%.0f ms", it) } ?: "—"))
                addView(kvRow(this@ConsoleActivity, palette, "HTP Worker RSS", htp.memoryRssKiB?.let(::mib) ?: "—"))
            }, spaced(this@ConsoleActivity, 10))
        }, spaced(this, 12))

        // Card 3: Speaker Analysis
        body.addView(glassCard(this, palette) {
            addView(sectionHeader(this@ConsoleActivity, palette, t("Speaker analysis", "语音与说话人"), R.drawable.ic_acpm_mic, palette.purple))
            val speakerState = if (availableSpeakers) t("Ready", "就绪") else t("Models not installed", "模型未安装")
            val speakerColor = if (availableSpeakers) palette.green else palette.orange

            fun engineRow(tag: String, tint: Int, name: String, stateText: String, stateCol: Int) {
                addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 12, paddingVDp = 9) {
                    addView(row(this@ConsoleActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(capabilityBadge(this@ConsoleActivity, palette, tag, tint = tint))
                        addView(label(this@ConsoleActivity, name, 13.5f, palette.textPrimary, bold = true).apply {
                            padDp(8, 0, 8, 0)
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(statusPill(this@ConsoleActivity, palette, stateText, stateCol))
                    })
                }, spaced(this@ConsoleActivity, 8))
            }

            engineRow("VAD", palette.cyan, "Pyannote VAD", speakerState, speakerColor)
            engineRow("SPK", palette.purple, "ERes2NetV2", speakerState, speakerColor)
            engineRow("CLU", palette.indigo, t("Speaker clustering", "声纹聚类"), t("Ready", "就绪"), palette.green)

            addView(primaryButton(this@ConsoleActivity, palette, t("Open speech tools", "打开语音工具")) {
                startActivity(Intent(this@ConsoleActivity, SpeechActivity::class.java))
            }, spaced(this@ConsoleActivity, 14))
        }, spaced(this, 12))
    }

    private fun updateDownloadProgressInPlace(dl: AsrDownloadState) {
        val bar = activeProgressBar ?: return
        val statusLabel = activeProgressLabel ?: return
        when (dl.phase) {
            AsrDownloadPhase.FETCHING_MANIFEST -> {
                bar.isIndeterminate = true
                statusLabel.text = t("Fetching manifest.json…", "正在获取模型清单 manifest.json…")
            }
            AsrDownloadPhase.VERIFYING -> {
                bar.isIndeterminate = true
                statusLabel.text = t("Verifying SHA-256 checksums…", "正在校验 SHA-256 文件完整性…")
            }
            AsrDownloadPhase.DOWNLOADING -> {
                bar.isIndeterminate = false
                val pct = if (dl.totalBytes > 0) ((dl.downloadedBytes * 1000L) / dl.totalBytes).toInt().coerceIn(0, 1000) else 0
                bar.progress = pct
                val mbDone = dl.downloadedBytes / (1024.0 * 1024.0)
                val mbTotal = dl.totalBytes / (1024.0 * 1024.0)
                val speedMb = dl.speedBytesPerSec / (1024.0 * 1024.0)
                val filePart = dl.currentFile?.let { "$it (${dl.completedFiles}/${dl.totalFiles})" } ?: "${dl.completedFiles}/${dl.totalFiles}"
                val speedPart = if (dl.speedBytesPerSec > 0L) String.format(Locale.ROOT, " · %.1f MB/s", speedMb) else ""
                statusLabel.text = String.format(
                    Locale.ROOT,
                    "%s · %.1f / %.1f MB (%.0f%%)%s",
                    filePart,
                    mbDone,
                    mbTotal,
                    pct / 10.0,
                    speedPart,
                )
            }
            else -> Unit
        }
    }

    private fun showBundlePickerDialog(current: AsrSocBundle, recommended: AsrSocBundle?) {
        val bundles = AsrSocBundle.entries
        val labels = bundles.map { bundle ->
            val recTag = if (bundle == recommended) t(" (Recommended)", "（推荐）") else ""
            val verTag = if (bundle.isDeviceVerified) t(" [Verified]", " [真机实测]") else ""
            "${bundle.directory}$recTag$verTag\n${bundle.socCode} · ${bundle.hexagon.uppercase()} · QAIRT ${bundle.qairtVersion}"
        }.toTypedArray()
        val checked = bundles.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this, AcpmTheme.dialogTheme(palette))
            .setTitle(t("Choose SoC model bundle", "选择 SoC 适配模型包"))
            .setSingleChoiceItems(labels, checked) { dialog, index ->
                selectedBundleOverride = bundles[index]
                dialog.dismiss()
                updateBody()
            }
            .setNegativeButton(t("Cancel", "取消"), null)
            .show()
    }

    private fun confirmDeleteModel(variant: AsrModelVariant, bundle: AsrSocBundle) {
        AlertDialog.Builder(this, AcpmTheme.dialogTheme(palette))
            .setTitle(t("Delete model?", "删除本地模型？"))
            .setMessage(t(
                "Remove ${variant.displayName} (${bundle.directory}) from local storage?",
                "确定从本地删除 ${variant.displayName}（${bundle.directory}）吗？",
            ))
            .setNegativeButton(t("Cancel", "取消"), null)
            .setPositiveButton(t("Delete", "删除")) { _, _ ->
                scope?.launch {
                    modelManager.deleteModel(variant, bundle) {
                        HtpAsr.stopWorker()
                    }
                    toast?.show(t("Model deleted", "已删除模型"), palette)
                }
            }
            .show()
    }

    private fun formatGb(bytes: Long): String =
        String.format(Locale.ROOT, "%.1f GB", bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))

    private fun mcpDetails() {
        val (current, recent) = McpRegistrations.records.value.partition { it.outcome == null }
        body.addView(sectionHeader(this, palette, t("Mounted now (${current.size})", "当前挂载（${current.size}）"), R.drawable.ic_acpm_link, palette.purple))
        if (current.isEmpty()) {
            body.addView(emptyStateCard(
                this,
                palette,
                R.drawable.ic_acpm_link,
                t("No active mounts", "暂无活跃挂载"),
                t("Host apps attach MCP tools when a turn starts.", "宿主 App 启动 Agent 回合时会挂载 MCP 工具。"),
            ), spaced(this, 8))
        } else {
            current.forEach { body.addView(mcpCard(it, active = true), spaced(this, 10)) }
        }

        body.addView(sectionHeader(this, palette, t("Recent mounts", "最近挂载"), R.drawable.ic_acpm_stethoscope, palette.textSecondary).apply {
            padDp(0, 18, 0, 2)
        })
        body.addView(label(this, t("Reports received in this SDK process", "当前 SDK 进程收到的上报"), 12f, palette.textSecondary))
        if (recent.isEmpty()) {
            body.addView(emptyStateCard(
                this,
                palette,
                R.drawable.ic_acpm_cube,
                t("No finished mounts yet", "暂无已结束的挂载"),
                t("Completed or interrupted host MCP bindings will appear here.", "已结束或中断的宿主 MCP 挂载记录会显示在此处。"),
            ), spaced(this, 8))
        } else {
            recent.forEach { body.addView(mcpCard(it, active = false), spaced(this, 10)) }
        }
    }

    private fun mcpCard(record: McpRegistration, active: Boolean) = glassCard(this, palette, tint = if (active) palette.purple else null) {
        val (statusText, statusColor) = when (record.outcome) {
            null -> t("Mounted", "已挂载") to palette.green
            McpTurnOutcome.Succeeded -> t("Turn completed", "回合已完成") to palette.green
            McpTurnOutcome.Failed -> t("Turn failed", "回合失败") to palette.red
            McpTurnOutcome.Cancelled -> t("Turn cancelled", "回合已取消") to palette.orange
            McpTurnOutcome.Interrupted -> t("Interrupted", "已中断") to palette.orange
        }
        addView(row(this@ConsoleActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                label(this@ConsoleActivity, record.host, 14.5f, palette.textPrimary, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(statusPill(this@ConsoleActivity, palette, statusText, statusColor, pulsing = active))
        })
        addView(row(this@ConsoleActivity).apply {
            padDp(0, 6, 0, 0)
            addView(capabilityBadge(this@ConsoleActivity, palette, record.backend.name, R.drawable.ic_acpm_agent, palette.indigo))
            addView(capabilityBadge(this@ConsoleActivity, palette, "Streamable HTTP", tint = palette.cyan), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(this@ConsoleActivity, 6)
            })
        })
        val endpoint = "127.0.0.1:${record.port}"
        addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 10, paddingVDp = 7) {
            addView(row(this@ConsoleActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    label(this@ConsoleActivity, endpoint, 12.5f, palette.textPrimary, mono = true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(copyIconButton(this@ConsoleActivity, palette, t("Copy endpoint", "复制地址"), { endpoint }) {
                    toast?.show(t("Copied $endpoint", "已复制 $endpoint"), palette)
                })
            })
        }, spaced(this@ConsoleActivity, 8))

        val time = DateFormat.getTimeFormat(this@ConsoleActivity)
        addView(kvRow(this@ConsoleActivity, palette, t("Mounted at", "挂载时间"), time.format(Date(record.mountedAt))))
        record.endedAt?.let { addView(kvRow(this@ConsoleActivity, palette, t("Ended at", "结束时间"), time.format(Date(it)))) }

        val tools = if (record.tools.isEmpty()) t("Tool names not reported", "宿主未上报工具名")
        else record.tools.joinToString("\n")
        addView(label(this@ConsoleActivity, t("Declared tools", "宿主声明的工具"), 12f, palette.textSecondary).apply {
            padDp(0, 6, 0, 4)
        })
        addView(innerWell(this@ConsoleActivity, palette, paddingHDp = 10, paddingVDp = 8) {
            addView(label(this@ConsoleActivity, tools, 12f, palette.textPrimary, mono = record.tools.isNotEmpty()))
        })
    }

    private fun ColumnSpacer(dpHeight: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(this@ConsoleActivity, dpHeight))
    }

    private fun htpState(): String = when (htp.state) {
        HtpServiceState.LOADING -> t("Loading model", "加载模型")
        HtpServiceState.RUNNING -> t("Running inference", "正在推理")
        HtpServiceState.WARM -> t("Model warm", "模型已驻留")
        HtpServiceState.UNLOADED -> t("Model unloaded", "模型已卸载")
        HtpServiceState.STOPPED -> when (availableAsr) {
            HtpAvailability.READY -> t("Ready", "等待请求")
            HtpAvailability.MODELS_NOT_INSTALLED -> t("Needs model", "待下载模型")
            null -> t("Checking", "正在检查")
            else -> t("Unavailable", "暂不可用")
        }
    }

    private fun htpColor(): Int = when (htp.state) {
        HtpServiceState.LOADING -> palette.orange
        HtpServiceState.RUNNING -> palette.green
        HtpServiceState.WARM -> palette.blue
        HtpServiceState.UNLOADED -> palette.textSecondary
        HtpServiceState.STOPPED -> when (availableAsr) {
            HtpAvailability.READY -> palette.green
            null -> palette.orange
            else -> palette.orange
        }
    }

    private fun isHtpTransient(): Boolean =
        htp.state == HtpServiceState.LOADING || htp.state == HtpServiceState.RUNNING

    private fun asrDetails() = when (availableAsr) {
        HtpAvailability.READY -> t("Loads on first request · unloads after 1 h idle", "首次请求加载 · 空闲 1 小时卸载")
        HtpAvailability.UNSUPPORTED_DEVICE -> t("HTP unavailable on this device", "当前设备不支持此 HTP 模型")
        HtpAvailability.RUNTIME_NOT_INSTALLED -> t("HTP runtime not installed", "未安装 HTP 运行库")
        HtpAvailability.MODELS_NOT_INSTALLED -> t("Qwen weights not installed", "未安装 Qwen 权重")
        null -> Build.MODEL
    }

    private fun t(en: String, cn: String) = if (zh) cn else en
    private fun mib(kib: Long) = String.format(Locale.ROOT, "%.1f MiB", kib / 1024.0)

    private enum class Section { OVERVIEW, AGENTS, MODELS, MCP }

    companion object {
        const val EXTRA_SECTION = "section"
        const val SECTION_MODELS = "models"
    }
}
