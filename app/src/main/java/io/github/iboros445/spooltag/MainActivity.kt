package io.github.iboros445.spooltag

import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

sealed interface Screen {
    data object Home : Screen
    data class Detail(val color: FColor) : Screen
    data class Write(val session: WriteSession) : Screen
}

sealed interface Phase {
    data object Wait : Phase
    data object Working : Phase
    data class Retap(val uid: String) : Phase
    data class Done(val ams: AmsSafety) : Phase
    data class Failed(val msg: String, val retry: Boolean) : Phase
}

class WriteSession(val ref: DumpRef) {
    var phase by mutableStateOf<Phase>(Phase.Wait)
    var progress by mutableFloatStateOf(0f)
}

sealed interface Probe {
    val ref: DumpRef
    data class Armed(override val ref: DumpRef) : Probe
    data class Running(override val ref: DumpRef) : Probe
    data class Result(override val ref: DumpRef, val ams: AmsSafety) : Probe
}

enum class NfcStatus { OK, MISSING, OFF, NO_MIFARE }

class AppState {
    var screen by mutableStateOf<Screen>(Screen.Home)
    var tab by mutableStateOf(0)
    var identified by mutableStateOf<Identified?>(null)
    var probe by mutableStateOf<Probe?>(null)
    var nfc by mutableStateOf(NfcStatus.OK)

    fun back() {
        screen = when (val s = screen) {
            is Screen.Write -> Screen.Detail(s.session.ref.color)
            else -> Screen.Home
        }
    }
}

class MainActivity : ComponentActivity(), NfcAdapter.ReaderCallback {
    lateinit var catalog: Catalog
    lateinit var store: Store
    val app = AppState()
    private var adapter: NfcAdapter? = null
    @Volatile private var lastTag: Tag? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        catalog = Catalog.load(this)
        store = Store(this)
        adapter = NfcAdapter.getDefaultAdapter(this)
        setContent { SpoolTheme { AppUi(this) } }
    }

    override fun onResume() {
        super.onResume()
        val a = adapter
        app.nfc = when {
            a == null -> NfcStatus.MISSING
            !a.isEnabled -> NfcStatus.OFF
            !packageManager.hasSystemFeature("com.nxp.mifare") -> NfcStatus.NO_MIFARE
            else -> NfcStatus.OK
        }
        a?.enableReaderMode(
            this, this,
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
            Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 300) },
        )
    }

    override fun onPause() {
        super.onPause()
        adapter?.disableReaderMode(this)
    }

    fun startWrite(ref: DumpRef) {
        app.identified = null
        app.screen = Screen.Write(WriteSession(ref))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun leaveWrite(to: Screen) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        app.screen = to
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    /** Test the sticker that was just identified; if the phone has moved off it, wait for the next tap. */
    fun startAmsTest(ref: DumpRef) {
        app.identified = null
        app.probe = Probe.Running(ref)
        val t = lastTag
        Thread {
            val r = t?.let { TagWriter.amsTest(it, catalog.dump(ref.index)) }
            ui { app.probe = if (r == null) Probe.Armed(ref) else Probe.Result(ref, r) }
            if (r != null) {
                ui { store.setAms(ref.uid, r) }
                buzz(r != AmsSafety.VULNERABLE)
            }
        }.start()
    }

    private fun runArmedTest(tag: Tag, ref: DumpRef) {
        ui { app.probe = Probe.Running(ref) }
        val r = TagWriter.amsTest(tag, catalog.dump(ref.index))
        ui {
            app.probe = if (r == null) Probe.Armed(ref) else Probe.Result(ref, r)
            if (r != null) store.setAms(ref.uid, r)
        }
        buzz(r != null && r != AmsSafety.VULNERABLE)
    }

    private fun buzz(ok: Boolean) = ui {
        val c = if (Build.VERSION.SDK_INT >= 30) {
            if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT
        } else HapticFeedbackConstants.LONG_PRESS
        window.decorView.performHapticFeedback(c)
    }

    /** Runs on the NFC binder thread; blocking tag I/O is fine here. */
    override fun onTagDiscovered(tag: Tag) {
        lastTag = tag
        val armed = app.probe as? Probe.Armed
        if (armed != null) {
            if (tag.id.hex() == armed.ref.uid) {
                runArmedTest(tag, armed.ref)
                return
            }
            ui { app.probe = null }  // a different sticker: just identify it
        }
        val ws = (app.screen as? Screen.Write)?.session
        val p = ws?.phase
        if (ws != null && p !is Phase.Done && !(p is Phase.Failed && !p.retry)) {
            ui { ws.phase = Phase.Working; ws.progress = 0f }
            val out = TagWriter.write(tag, catalog.dump(ws.ref.index)) { v -> ui { ws.progress = v } }
            ui {
                when (out) {
                    is Outcome.NeedRetap -> { ws.phase = Phase.Retap(out.uid) }
                    is Outcome.Done -> {
                        store.setUsed(ws.ref.index, true)
                        store.add(
                            HistoryEntry(
                                System.currentTimeMillis(), ws.ref.index, ws.ref.uid,
                                "${ws.ref.color.title} #${ws.ref.n}", ws.ref.color.hex.first(), out.ams,
                            )
                        )
                        ws.phase = Phase.Done(out.ams)
                    }
                    is Outcome.Error -> { ws.phase = Phase.Failed(out.msg, out.retry) }
                }
            }
            buzz(out is Outcome.Done && out.ams != AmsSafety.VULNERABLE || out is Outcome.NeedRetap)
            return
        }
        val r = TagWriter.identify(tag, catalog)
        ui {
            if (r.kind == TagKind.WRITTEN && r.ref != null) store.setUsed(r.ref.index, true)
            app.identified = r
        }
    }
}
