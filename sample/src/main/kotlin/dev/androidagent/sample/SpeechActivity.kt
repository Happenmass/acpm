package dev.androidagent.sample

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.androidagent.sample.ui.AcpmComponents.ToastController
import dev.androidagent.sample.ui.AcpmComponents.borderedButton
import dev.androidagent.sample.ui.AcpmComponents.brandMarkView
import dev.androidagent.sample.ui.AcpmComponents.capabilityBadge
import dev.androidagent.sample.ui.AcpmComponents.column
import dev.androidagent.sample.ui.AcpmComponents.copyIconButton
import dev.androidagent.sample.ui.AcpmComponents.destructiveButton
import dev.androidagent.sample.ui.AcpmComponents.dp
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
import dev.androidagent.sample.ui.AcpmPalette
import dev.androidagent.sample.ui.AcpmTheme
import dev.androidagent.speech.PyannoteVad
import dev.androidagent.speech.SpeakerClustering
import dev.androidagent.speech.SpeakerEmbeddings
import dev.androidagent.speech.SpeakerObservation
import dev.androidagent.speech.SpeechRange
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SpeechActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val models by lazy { SpeechModels(this) }
    private val directory get() = models.directory
    private var audio: File? = null
    private var embeddings = emptyList<SpeakerObservation>()
    private var job: Job? = null
    private lateinit var palette: AcpmPalette
    private lateinit var toast: ToastController
    private lateinit var output: TextView
    private lateinit var audioStatusSlot: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = AcpmTheme.palette(this)

        // The instrumentation fixture is supplied by the caller into private storage.
        if (packageName.endsWith(".fixture")) audio = File(directory, "fixture.wav").takeIf(File::isFile)

        val rootFrame = FrameLayout(this).apply { setBackgroundColor(palette.windowBg) }
        toast = ToastController(rootFrame)

        val shell = column(this).apply {
            setBackgroundColor(palette.windowBg)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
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
            addView(iconButton(this@SpeechActivity, palette, R.drawable.ic_acpm_back, "Back") { finish() })
            addView(brandMarkView(this@SpeechActivity, 30), LinearLayout.LayoutParams(dp(this@SpeechActivity, 30), dp(this@SpeechActivity, 30)).apply {
                marginStart = dp(this@SpeechActivity, 10)
            })
            addView(column(this@SpeechActivity).apply {
                padDp(10, 0, 8, 0)
                addView(label(this@SpeechActivity, "On-device speech", 17.5f, palette.textPrimary, bold = true))
                addView(label(this@SpeechActivity, "HTP ASR & CPU speech tools", 11.5f, palette.textSecondary))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(capabilityBadge(this@SpeechActivity, palette, "HTP", tint = palette.teal))
            addView(capabilityBadge(this@SpeechActivity, palette, "VAD", tint = palette.cyan),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(this@SpeechActivity, 6)
                })
        }
        shell.addView(topBar)

        fun actionButton(labelText: String, accentColor: Int? = null, action: () -> Unit): Button =
            borderedButton(this, palette, labelText, accentColor = accentColor, onClick = action)

        val chooseWavBtn = actionButton("Choose 16 kHz mono WAV") {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "audio/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }, 1)
        }
        val vadBtn = actionButton("Detect speech", palette.cyan) {
            run("VAD") { wav ->
                models.prepareSpeakers()
                val result = PyannoteVad(File(models.speakerDirectory, "segmentation.onnx")).detect(wav)
                "VAD: ${result.size} speech ranges"
            }
        }
        val embedBtn = actionButton("Extract speaker embedding", palette.purple) {
            run("Embedding") { wav ->
                val file = java.io.RandomAccessFile(wav, "r").use { it.length() }
                // The example requests the first two seconds. The SDK validates the supplied interval.
                require(file > 64044) { "Choose a WAV longer than two seconds." }
                models.prepareSpeakers()
                embeddings = SpeakerEmbeddings(File(models.speakerDirectory, "embedding.onnx")).extract(wav, listOf(SpeechRange(0, 32000)))
                "Embedding: ${embeddings.single().embedding?.size ?: 0} dimensions"
            }
        }
        val clusterBtn = actionButton("Cluster speaker embeddings", palette.indigo) {
            run("Clustering") { _ ->
                check(embeddings.isNotEmpty()) { "Extract an embedding first." }
                val result = withContext(Dispatchers.Default) { SpeakerClustering().cluster(embeddings) }
                "Clustering: ${result.speakers} speaker(s)"
            }
        }
        val cancelBtn = destructiveButton(this, palette, "Cancel") { job?.cancel() }
        val manageModelsBtn = actionButton("Download / manage ASR model", palette.teal) {
            startActivity(
                Intent(this, ConsoleActivity::class.java)
                    .putExtra(ConsoleActivity.EXTRA_SECTION, ConsoleActivity.SECTION_MODELS),
            )
        }
        val activeModelSummary = label(this, "", 12f, palette.textSecondary, mono = true)
        val transcribeBtn = primaryButton(this, palette, "Transcribe with HTP") {
            run("HTP ASR") { wav ->
                models.prepareAsr()
                val engine = models.asr()
                val started = android.os.SystemClock.elapsedRealtime()
                val result = engine.transcribe(wav)
                val elapsed = android.os.SystemClock.elapsedRealtime() - started
                val timings = result.segments.map { it.timing }
                val evidence = "HTP timings (ms): total=$elapsed, load=${result.modelLoadMs}, " +
                    "mel=${timings.sumOf { it.melMs }}, encoder=${timings.sumOf { it.encoderMs }}, " +
                    "prefill=${timings.sumOf { it.prefillMs }}, decode=${timings.sumOf { it.decodeMs }}, " +
                    "decodeGraph=${timings.sumOf { it.decodeGraphMs }}, decodeKv=${timings.sumOf { it.decodeKvMs }}, " +
                    "decodeOther=${timings.sumOf { it.decodeOtherMs }}, tokens=${timings.sumOf { it.tokens }}, " +
                    "workerPeakRssKiB=${timings.maxOfOrNull { it.workerPeakRssKiB }}"
                "HTP ASR: ${result.executedWindows} windows\n${result.text}\n$evidence"
            }
        }

        output = label(
            this,
            if (audio == null) "Choose a WAV. Models are provisioned in the sample's private speech directory." else "Ready",
            12.5f,
            palette.textPrimary,
            mono = true,
        ).apply {
            setTextIsSelectable(true)
        }

        audioStatusSlot = FrameLayout(this)

        val form = column(this).apply {
            padDp(AcpmTheme.SPACING_L, 4, AcpmTheme.SPACING_L, 28)

            // Card 1: Audio Source
            addView(glassCard(this@SpeechActivity, palette) {
                addView(sectionHeader(this@SpeechActivity, palette, "Audio Input", R.drawable.ic_acpm_waveform, palette.cyan))
                addView(innerWell(this@SpeechActivity, palette, paddingHDp = 12, paddingVDp = 11, dashed = true) {
                    addView(audioStatusSlot)
                    addView(label(this@SpeechActivity, "Expects 16 kHz mono PCM16 WAV file", 11.5f, palette.textSecondary).apply {
                        padDp(0, 6, 0, 0)
                    })
                }, spaced(this@SpeechActivity, 10))
                addView(chooseWavBtn, spaced(this@SpeechActivity, 10))
            })

            // Card 2: Pipeline Actions
            addView(glassCard(this@SpeechActivity, palette) {
                addView(sectionHeader(this@SpeechActivity, palette, "Speech Pipeline", R.drawable.ic_acpm_mic, palette.purple))
                addView(row(this@SpeechActivity).apply {
                    addView(vadBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                    addView(embedBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        marginStart = dp(this@SpeechActivity, 8)
                    })
                }, spaced(this@SpeechActivity, 10))
                addView(row(this@SpeechActivity).apply {
                    addView(clusterBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                    addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                        marginStart = dp(this@SpeechActivity, 8)
                    })
                }, spaced(this@SpeechActivity, 8))
                addView(transcribeBtn, spaced(this@SpeechActivity, 10))
                addView(activeModelSummary, spaced(this@SpeechActivity, 8))
                addView(manageModelsBtn, spaced(this@SpeechActivity, 8))
            }, spaced(this@SpeechActivity, 12))

            // Card 3: Output & HTP Timings
            addView(glassCard(this@SpeechActivity, palette, tint = palette.teal) {
                addView(sectionHeader(
                    this@SpeechActivity,
                    palette,
                    "Result",
                    R.drawable.ic_acpm_bolt,
                    palette.teal,
                    trailing = copyIconButton(this@SpeechActivity, palette, "Copy result", { output.text.toString() }) {
                        toast.show("Result copied", palette)
                    },
                ))
                addView(innerWell(this@SpeechActivity, palette, paddingHDp = 12, paddingVDp = 10) {
                    addView(output)
                }, spaced(this@SpeechActivity, 10))
            }, spaced(this@SpeechActivity, 12))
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
        refreshAudioStatus()
        refreshModelSummary(activeModelSummary)
    }

    override fun onResume() {
        super.onResume()
        (application as? SampleAgentHost)?.asrModelManager?.refreshInstalled()
        activeModelSummaryRef?.let(::refreshModelSummary)
    }

    private var activeModelSummaryRef: TextView? = null

    private fun refreshModelSummary(target: TextView) {
        activeModelSummaryRef = target
        val active = (application as? SampleAgentHost)?.asrModelManager?.activeModel()
        target.text = if (active != null) {
            "ASR model: ${active.variant.displayName} (${active.bundle.directory})"
        } else {
            "ASR model: not downloaded (or using bundled weights)"
        }
    }

    private fun refreshAudioStatus() {
        audioStatusSlot.removeAllViews()
        val file = audio
        val view = if (file != null) {
            row(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(statusPill(this@SpeechActivity, palette, "Loaded", palette.green))
                addView(label(this@SpeechActivity, file.name, 12.5f, palette.textPrimary, bold = true, mono = true).apply {
                    padDp(8, 0, 0, 0)
                })
            }
        } else {
            statusPill(this, palette, "No WAV selected", palette.orange)
        }
        audioStatusSlot.addView(view)
    }

    @Deprecated("Activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 1 || resultCode != RESULT_OK || job?.isActive == true) return
        job = scope.launch {
            val file = File(cacheDir, "sample-speech.wav")
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(contentResolver.openInputStream(uri)).use { source ->
                        file.outputStream().use { source.copyTo(it) }
                    }
                }
                audio = file
                embeddings = emptyList()
                refreshAudioStatus()
                output.text = "Audio selected"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                output.text = error.message ?: "Could not import audio."
            }
        }
    }

    private fun run(label: String, action: suspend (File) -> String) {
        if (job?.isActive == true) return
        val selected = audio ?: run { output.text = "Choose an audio file first."; return }
        job = scope.launch {
            output.text = "$label running"
            try {
                output.text = action(selected)
            } catch (cancelled: CancellationException) {
                output.text = "Cancelled"
                throw cancelled
            } catch (failure: Exception) {
                output.text = "$label: ${failure.message ?: "failed"}"
            }
        }
    }

    override fun onDestroy() {
        toast.clear()
        scope.cancel()
        super.onDestroy()
    }
}
