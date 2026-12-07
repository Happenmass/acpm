package dev.androidagent.sample

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.androidagent.client.McpTurnOutcome
import dev.androidagent.sample.androiduse.AndroidUseSession
import dev.androidagent.sample.ui.AcpmComponents.ToastController
import dev.androidagent.sample.ui.AcpmComponents.borderedButton
import dev.androidagent.sample.ui.AcpmComponents.brandMarkView
import dev.androidagent.sample.ui.AcpmComponents.column
import dev.androidagent.sample.ui.AcpmComponents.copyIconButton
import dev.androidagent.sample.ui.AcpmComponents.destructiveButton
import dev.androidagent.sample.ui.AcpmComponents.dividerView
import dev.androidagent.sample.ui.AcpmComponents.dp
import dev.androidagent.sample.ui.AcpmComponents.dpF
import dev.androidagent.sample.ui.AcpmComponents.glassCard
import dev.androidagent.sample.ui.AcpmComponents.iconButton
import dev.androidagent.sample.ui.AcpmComponents.innerWell
import dev.androidagent.sample.ui.AcpmComponents.label
import dev.androidagent.sample.ui.AcpmComponents.padDp
import dev.androidagent.sample.ui.AcpmComponents.primaryButton
import dev.androidagent.sample.ui.AcpmComponents.row
import dev.androidagent.sample.ui.AcpmComponents.sectionHeader
import dev.androidagent.sample.ui.AcpmComponents.spaced
import dev.androidagent.sample.ui.AcpmComponents.statusPill
import dev.androidagent.sample.ui.AcpmComponents.styledCheckBox
import dev.androidagent.sample.ui.AcpmComponents.styledInput
import dev.androidagent.sample.ui.AcpmComponents.styledSpinner
import dev.androidagent.sample.ui.AcpmPalette
import dev.androidagent.sample.ui.AcpmTheme
import dev.androidagent.sdk.AgentRun
import dev.androidagent.sdk.AgentRuntime
import dev.androidagent.sdk.DeviceSupport
import dev.androidagent.sdk.ModelEndpoint
import dev.androidagent.sdk.RunStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runtime by lazy { AgentRuntime.get(applicationContext) }
    private val preferences by lazy { getSharedPreferences("sample-model", MODE_PRIVATE) }
    private val notes by lazy { SampleNotes(applicationContext) }
    private lateinit var palette: AcpmPalette
    private lateinit var toast: ToastController
    private lateinit var promptField: EditText
    private lateinit var noteStatus: TextView
    private lateinit var revokeNote: Button
    private var androidTarget: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = AcpmTheme.palette(this)

        val installed = runtime.installedBackends()
        val listing = styledSpinner(this, palette, installed.map { "${it.backend.name} · ${it.version}" })
        val endpoint = styledInput(
            this,
            palette,
            "Model base URL",
            preferences.getString("endpoint", "").orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        val model = styledInput(this, palette, "Model identifier", preferences.getString("model", "").orEmpty())
        val credential = styledInput(
            this,
            palette,
            "API key if required",
            "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        ).apply { isSaveEnabled = false }
        val task = styledInput(
            this,
            palette,
            "Task",
            "Discover the Android host's read_note tool if needed. " +
                "Call it with id demo and tell me the release codename from its result. Use the host tool.",
            minLines = 3,
        )
        promptField = task
        noteStatus = label(this, "", 12.5f, palette.textSecondary)
        val selectNote = borderedButton(this, palette, "Choose text document")
        revokeNote = borderedButton(this, palette, "Revoke document access")
        val status = label(this, "Checking local runtime…", 13f, palette.textPrimary, bold = true)
        val output = label(this, "Output stream will appear here.", 12.5f, palette.textPrimary, mono = true).apply {
            setTextIsSelectable(true)
        }
        val fresh = styledCheckBox(this, palette, "Start a new session")
        val scripts = styledCheckBox(this, palette, "Allow JavaScript in the demo workspace")
        val background = styledCheckBox(this, palette, "Keep running when I leave the app")
        val androidUse = styledCheckBox(this, palette, "Allow Android Use for this task")
        val chooseApp = borderedButton(this, palette, "Choose Android app", accentColor = palette.purple).apply {
            visibility = View.GONE
            setOnClickListener { chooseAndroidApp(this) }
        }
        val accessibility = borderedButton(this, palette, "Android Accessibility settings").apply {
            visibility = View.GONE
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val androidUseActions = column(this).apply {
            visibility = View.GONE
            addView(chooseApp, spaced(this@MainActivity, 6))
            addView(accessibility, spaced(this@MainActivity, 8))
        }
        androidUse.setOnCheckedChangeListener { _, enabled ->
            val vis = if (enabled) View.VISIBLE else View.GONE
            chooseApp.visibility = vis
            accessibility.visibility = vis
            androidUseActions.visibility = vis
        }
        val run = primaryButton(this, palette, "Run task").apply { isEnabled = false }
        val cancel = destructiveButton(this, palette, "Cancel").apply { isEnabled = false }
        val speech = borderedButton(this, palette, "Speech tools", accentColor = palette.teal).apply {
            minHeight = dp(this@MainActivity, 36)
            minimumHeight = dp(this@MainActivity, 36)
            padDp(12, 6, 12, 6)
            setOnClickListener { startActivity(Intent(this@MainActivity, SpeechActivity::class.java)) }
        }

        val statusBadgeSlot = FrameLayout(this)
        val statusCard = glassCard(this, palette, paddingDp = AcpmTheme.SPACING_M) {
            addView(row(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(statusBadgeSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(this@MainActivity, 8)
                })
            })
        }

        val rootFrame = FrameLayout(this).apply { setBackgroundColor(palette.windowBg) }
        toast = ToastController(rootFrame)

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
            addView(iconButton(this@MainActivity, palette, R.drawable.ic_acpm_back, "Back") { finish() })
            addView(brandMarkView(this@MainActivity, 30), LinearLayout.LayoutParams(dp(this@MainActivity, 30), dp(this@MainActivity, 30)).apply {
                marginStart = dp(this@MainActivity, 10)
            })
            addView(column(this@MainActivity).apply {
                padDp(10, 0, 8, 0)
                addView(label(this@MainActivity, "Local Agent", 17.5f, palette.textPrimary, bold = true))
                addView(label(this@MainActivity, "ACP runtime & host tools", 11.5f, palette.textSecondary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(speech)
        }
        shell.addView(topBar)

        val form = column(this).apply {
            padDp(AcpmTheme.SPACING_L, 4, AcpmTheme.SPACING_L, 28)

            // Status Banner Card
            addView(statusCard)

            // Card 1: Backend & Model Endpoint
            addView(glassCard(this@MainActivity, palette) {
                addView(sectionHeader(this@MainActivity, palette, "Backend & Endpoint", R.drawable.ic_acpm_cpu, palette.indigo))
                addView(fieldLabel("Backend"), spaced(this@MainActivity, 10))
                addView(listing, spaced(this@MainActivity, 4))
                addView(fieldLabel("Model base URL"), spaced(this@MainActivity, 10))
                addView(endpoint, spaced(this@MainActivity, 4))
                addView(fieldLabel("Model identifier"), spaced(this@MainActivity, 10))
                addView(model, spaced(this@MainActivity, 4))
                addView(fieldLabel("API key if required"), spaced(this@MainActivity, 10))
                addView(credential, spaced(this@MainActivity, 4))
            }, spaced(this@MainActivity, 12))

            // Card 2: Host Tools & Permissions
            addView(glassCard(this@MainActivity, palette) {
                addView(sectionHeader(this@MainActivity, palette, "Host Tools & Permissions", R.drawable.ic_acpm_shield, palette.purple))
                addView(innerWell(this@MainActivity, palette, paddingHDp = 12, paddingVDp = 9) {
                    addView(noteStatus)
                }, spaced(this@MainActivity, 10))
                addView(row(this@MainActivity).apply {
                    addView(selectNote, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(revokeNote, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(this@MainActivity, 8)
                    })
                }, spaced(this@MainActivity, 8))
                addView(dividerView(this@MainActivity, palette), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(this@MainActivity, 1))).apply {
                    topMargin = dp(this@MainActivity, 12)
                    bottomMargin = dp(this@MainActivity, 6)
                })
                addView(fresh)
                addView(scripts)
                addView(background)
                addView(androidUse)
                addView(androidUseActions, spaced(this@MainActivity, 4))
            }, spaced(this@MainActivity, 12))

            // Card 3: Task & Run Controls
            addView(glassCard(this@MainActivity, palette) {
                addView(sectionHeader(this@MainActivity, palette, "Task", R.drawable.ic_acpm_agent, palette.cyan))
                addView(task, spaced(this@MainActivity, 10))
                addView(row(this@MainActivity).apply {
                    addView(run, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(cancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(this@MainActivity, 8)
                    })
                }, spaced(this@MainActivity, 12))
            }, spaced(this@MainActivity, 12))

            // Card 4: Output Console
            addView(glassCard(this@MainActivity, palette, tint = palette.teal) {
                addView(sectionHeader(
                    this@MainActivity,
                    palette,
                    "Output",
                    R.drawable.ic_acpm_bolt,
                    palette.teal,
                    trailing = copyIconButton(this@MainActivity, palette, "Copy output", { output.text.toString() }) {
                        toast.show("Output copied", palette)
                    },
                ))
                addView(innerWell(this@MainActivity, palette, paddingHDp = 12, paddingVDp = 10) {
                    addView(output)
                }, spaced(this@MainActivity, 10))
            }, spaced(this@MainActivity, 12))
        }

        val screen = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(form)
        }
        shell.addView(screen, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        rootFrame.addView(shell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(rootFrame)
        AcpmTheme.applySystemBars(this, palette)

        background.setOnCheckedChangeListener { _, enabled ->
            if (enabled && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 105)
            }
        }
        showNoteStatus()
        selectNote.setOnClickListener {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "text/plain"
                addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }, SELECT_NOTE)
        }
        revokeNote.setOnClickListener {
            notes.revoke()
            showNoteStatus()
        }

        var supported = false
        scope.launch {
            if (runtime.activeRun.value != null) return@launch
            val session = runtime.sessions().lastOrNull { it.workspace == "demo" } ?: return@launch
            val previous = runtime.history(session).lastOrNull() ?: return@launch
            if (runtime.activeRun.value == null) {
                output.text = listOfNotNull(previous.answer.ifEmpty { null }, previous.message, previous.status.name)
                    .joinToString("\n\n")
                val index = installed.indexOfFirst { it.backend == session.backend }
                if (index >= 0) listing.setSelection(index)
            }
        }
        scope.launch {
            val support = DeviceSupport.check(applicationContext)
            status.text = when (support) {
                is DeviceSupport.Supported -> {
                    supported = true
                    if (installed.isEmpty()) "Install a build with a backend pack." else "Local agents ready"
                }
                DeviceSupport.UnsupportedArchitecture -> "This build requires an ARM64 device."
                DeviceSupport.MissingLauncher -> "Install a build with the extracted sandbox launcher."
                DeviceSupport.LauncherFailed -> "Android could not start the sandbox launcher."
                DeviceSupport.IsolationBlockedByAppPolicy -> "Android app policy blocks Landlock on this device."
                is DeviceSupport.IsolationUnavailable -> "This device cannot provide Landlock ABI 6."
            }
            val bannerTint = when {
                supported && installed.isNotEmpty() -> palette.green
                supported -> palette.orange
                else -> palette.red
            }
            val pillLabel = when {
                supported && installed.isNotEmpty() -> "Ready"
                supported -> "No backend"
                else -> "Unsupported"
            }
            statusCard.background = GradientDrawable().apply {
                setColor(AcpmTheme.blend(palette.cardBg, bannerTint, if (palette.isDark) 0.11f else 0.06f))
                cornerRadius = dpF(this@MainActivity, AcpmTheme.CARD_RADIUS.toFloat())
                setStroke(maxOf(1, dp(this@MainActivity, 1)), AcpmTheme.withAlpha(bannerTint, 0.28f))
            }
            statusBadgeSlot.removeAllViews()
            statusBadgeSlot.addView(statusPill(this@MainActivity, palette, pillLabel, bannerTint))
            run.isEnabled = supported && installed.isNotEmpty() && runtime.activeRun.value == null
        }

        scope.launch {
            runtime.activeRun.filterNotNull().collect { handle ->
                run.isEnabled = false
                cancel.isEnabled = true
                val approvals = launch { showApprovals(handle) }
                val final = handle.state.first { turn ->
                    output.text = listOfNotNull(turn.activeTool?.let { "Tool: $it" }, turn.answer.ifEmpty { null },
                        turn.message, turn.status.takeIf { it != RunStatus.Running }?.name).joinToString("\n\n")
                    turn.status != RunStatus.Running
                }
                approvals.cancel()
                cancel.isEnabled = false
                run.isEnabled = supported && installed.isNotEmpty()
                if (final.answer.isBlank() && final.message == null) output.text = final.status.name
            }
        }
        cancel.setOnClickListener {
            AndroidUseSession.revoke()
            runtime.activeRun.value?.cancel()
        }

        run.setOnClickListener {
            val backend = installed.getOrNull(listing.selectedItemPosition)?.backend ?: return@setOnClickListener
            val base = endpoint.text.toString().trim()
            val modelId = model.text.toString().trim()
            val target = androidTarget
            if (androidUse.isChecked) {
                if (target == null) {
                    output.text = "Choose the Android app this task may operate."
                    return@setOnClickListener
                }
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 105)
                    output.text = "Enable notifications to show the Android Use stop control."
                    return@setOnClickListener
                }
                val endpointHost = runCatching { java.net.URI(base).host }.getOrNull()
                AlertDialog.Builder(this, AcpmTheme.dialogTheme(palette))
                    .setTitle("Allow Android Use for this task?")
                    .setMessage("The agent may read and operate $target while it is in the foreground. " +
                        "Screen content can be sent to the configured model (${endpointHost ?: "model endpoint"}). " +
                        "If the task opens another app or a system window, AI SDK will ask before allowing access. " +
                        "Use the task notification to stop access at any time.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Allow this task") { _, _ ->
                        run.isEnabled = false
                        scope.launch {
                            try {
                                val handle = (application as SampleAgentHost).androidUse.start(
                                    backend, task.text.toString(),
                                    ModelEndpoint(base, modelId, credential.text.toString().ifBlank { null }), target,
                                )
                                try {
                                    startTaskService(handle.id)
                                } catch (_: IllegalStateException) {
                                    AndroidUseSession.revoke()
                                    handle.cancel()
                                    output.text = "Android did not allow the task notification."
                                }
                            } catch (failure: IllegalArgumentException) {
                                output.text = failure.message
                                run.isEnabled = supported
                            } catch (_: dev.androidagent.sdk.AgentBusyException) {
                                output.text = "Another task is running."
                            }
                        }
                    }.show()
                return@setOnClickListener
            }
            run.isEnabled = false
            scope.launch {
                try {
                    val endpointValue = ModelEndpoint(base, modelId, credential.text.toString().ifBlank { null })
                    preferences.edit().putString("endpoint", base).putString("model", modelId).apply()
                    val previous = if (fresh.isChecked) null else runtime.sessions()
                        .lastOrNull { it.backend == backend && it.workspace == "demo" }
                    val session = previous ?: runtime.openSession(backend, "demo")
                    fresh.isChecked = false
                    val sessionTools = if (scripts.isChecked) {
                        listOf(notes.readNote, runtime.workspaceScriptTool(session.workspace))
                    } else listOf(notes.readNote)
                    val host = application as SampleAgentHost
                    val hostScope = host.agentScope
                    val mcp = SampleMcpServer(hostScope, sessionTools)
                    val handle = try {
                        runtime.submitWithHostMcp(session, task.text.toString(), endpointValue, mcp.binding)
                    } catch (failure: Exception) {
                        mcp.close()
                        throw failure
                    }
                    host.consoleClient.observeMcp(hostScope, backend.name, mcp.binding.port, mcp.binding.toolNames) {
                        McpTurnOutcome.valueOf(handle.state.first { it.status != RunStatus.Running }.status.name)
                    }
                    hostScope.launch {
                        mcp.use { handle.state.first { it.status != RunStatus.Running } }
                    }
                    if (background.isChecked) {
                        try {
                            startTaskService(handle.id)
                        } catch (_: IllegalStateException) {
                            status.text = "Android did not allow background execution for this task."
                        }
                    }
                } catch (failure: IllegalArgumentException) {
                    output.text = failure.message
                    run.isEnabled = supported
                } catch (_: dev.androidagent.sdk.AgentBusyException) {
                    output.text = "Another task is running."
                }
            }
        }
    }

    private fun fieldLabel(text: String) = label(this, text, 12f, palette.textSecondary, bold = true)

    private fun startTaskService(runId: String) {
        startForegroundService(Intent(this, AgentTaskService::class.java).putExtra(AgentTaskService.RUN_ID, runId))
    }

    private fun chooseAndroidApp(button: Button) {
        @Suppress("DEPRECATION")
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .sortedBy { it.first.lowercase() }
        AlertDialog.Builder(this, AcpmTheme.dialogTheme(palette)).setTitle("Choose an Android app")
            .setItems(apps.map { (label, packageName) -> "$label ($packageName)" }.toTypedArray()) { _, index ->
                val (label, packageName) = apps[index]
                androidTarget = packageName
                button.text = label
            }.setNegativeButton("Cancel", null).show()
    }

    @Deprecated("Android activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != SELECT_NOTE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            notes.select(uri)
            promptField.setText("Use read_note with id document and summarize the selected note.")
            showNoteStatus()
        } catch (_: SecurityException) {
            noteStatus.text = "The provider did not grant access to this document."
        }
    }

    private fun showNoteStatus() {
        val selected = notes.hasDocument()
        noteStatus.text = if (selected) "Selected document available to read_note" else "Using the synthetic sample note"
        revokeNote.isEnabled = selected
    }

    private suspend fun showApprovals(run: AgentRun) {
        run.approval.collectLatest { request ->
            if (request == null || (application as SampleAgentHost).androidUse.runId == run.id) return@collectLatest
            val dialog = AlertDialog.Builder(this@MainActivity, AcpmTheme.dialogTheme(palette)).setTitle(request.title)
                .setItems(request.options.map { it.label }.toTypedArray()) { _, index ->
                    run.respondToApproval(request.id, request.options[index].id)
                }
                .setNegativeButton("Cancel") { _, _ -> run.respondToApproval(request.id, null) }
                .setOnCancelListener { run.respondToApproval(request.id, null) }
                .create()
            dialog.show()
            try {
                awaitCancellation()
            } finally {
                dialog.dismiss()
            }
        }
    }

    override fun onDestroy() {
        toast.clear()
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val SELECT_NOTE = 104
    }
}
