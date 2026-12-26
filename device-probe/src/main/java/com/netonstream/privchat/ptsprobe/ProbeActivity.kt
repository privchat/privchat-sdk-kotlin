package com.netonstream.privchat.ptsprobe

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.netonstream.privchat.sdk.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Debug fixture. Configuration and results live in this app's private directory only. */
class ProbeActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val background = CompletableDeferred<Unit>()
    private val resumed = CompletableDeferred<Unit>()
    private var phase = "starting"
    private var client: PrivchatClient? = null

    private fun report(value: String) {
        val tmp = File(filesDir, "progress.tmp")
        tmp.writeText(value)
        check(tmp.renameTo(File(filesDir, "progress")))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).apply { text = "PrivChat · PTS recovery test" })
        scope.launch {
            try {
                withTimeout(120_000) { exercise() }
            } catch (e: Exception) {
                report("ERROR $phase ${e.javaClass.simpleName} at ${e.stackTrace.firstOrNull { it.className.contains("ProbeActivity") }}")
            } finally {
                client?.shutdown()
                client?.close()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        background.complete(Unit)
    }

    override fun onStart() {
        super.onStart()
        if (background.isCompleted) resumed.complete(Unit)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun exercise() {
        val file = File(filesDir, "fixture")
        val config = JSONObject(file.readText())
        check(file.delete())
        val id = config.getString("channel").toULong()
        val expected = config.getString("initial").toULong()
        val run = UUID.fromString(config.optString("run", UUID.randomUUID().toString()))
        val uid = config.optString("uid")
        val restoring = config.optBoolean("restore")
        val endpoints = listOf("a", "b").map {
            checkNotNull(parseServerUrl("ws://127.0.0.1:${config.getInt(it)}/gate"))
        }
        val sdk = PrivchatClient.create(PrivchatConfig(
            dataDir = File(filesDir, run.toString()).apply { mkdirs() }.path,
            serverEndpoints = endpoints, connectionTimeout = 5u
        )).getOrThrow()
        client = sdk
        if (restoring) {
            phase = "offline-cache"
            check(uid.isNotEmpty() && !config.has("password"))
            sdk.setCurrentUid(uid).getOrThrow()
            val cached = sdk.getChannelSyncState(id, 1u).getOrThrow()
            check(cached.localPts == expected && cached.serverPtsKnown && cached.serverPts == expected)
            check(cached.unread == 0)
            report("CACHED $expected")
            phase = "restore"
            check(sdk.restoreLocalSession().getOrThrow())
        } else {
            phase = "connect"
            sdk.connect().getOrThrow()
            phase = "login"
            val auth = sdk.login(config.getString("user"), config.getString("password"), UUID.randomUUID().toString()).getOrThrow()
            check(uid.isEmpty() || auth.userId.toString() == uid)
            phase = "authenticate"
            sdk.authenticate(auth.userId, auth.token, auth.deviceId).getOrThrow()
        }
        phase = "bootstrap"
        sdk.runBootstrapSync().getOrThrow()
        suspend fun snapshot(at: ULong, count: Int) {
            val s = sdk.syncChannel(id, 1u).getOrThrow()
            report("SNAP $phase ${s.localPts} ${s.serverPts} ${s.unread} ${s.needsSync}")
            check(s.serverPtsKnown && s.localPts == at && s.serverPts == at && !s.needsSync)
            check(s.unread == count)
            check(!sdk.needsSync(id, 1u).getOrThrow())
        }
        if (!restoring) {
            phase = "baseline"
            sdk.markReadToPts(id, expected).getOrThrow()
            snapshot(expected, 0)
            report("READY")
            background.await()
            phase = "background"
            sdk.enterBackground().getOrThrow()
            report("BACKGROUND")
            resumed.await()
            phase = "foreground"
            sdk.enterForeground().getOrThrow()
            report("FOREGROUND")
        }
        val head = expected + 2uL
        withTimeout(45_000) {
            while (sdk.getChannelCurrentPts(id, 1u).getOrNull() != head) delay(350)
        }
        phase = "recovered"
        snapshot(head, 2)
        val rows = sdk.getMessagesByType(id, 1, 40u, null).getOrThrow()
        for (text in listOf("offline-a", "offline-b")) check(rows.count { it.body.text == text } == 1)
        report("RECOVERED $head 2")
        phase = "read"
        while (!File(filesDir, "read").exists()) delay(150)
        sdk.markReadToPts(id, head).getOrThrow()
        snapshot(head, 0)
        report("DONE $head 0")
    }
}
