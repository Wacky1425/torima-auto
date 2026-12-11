package com.neru.powlautotest

import android.app.KeyguardManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.RemoteException
import android.os.SystemClock
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import java.util.UUID

/** QA-only entry point for the signature-verified Neru Automation client. */
class TorimaQueueService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val receiver = Messenger(Handler(Looper.getMainLooper(), ::receive))
    private var active: Attempt? = null

    private class Attempt(val id: UUID, val reply: Messenger, val task: String, val tab: RewardTabPolicy.Tab) {
        val startDeadline = SystemClock.elapsedRealtime() + 15_000L
        var engine: PowlAccessibilityService? = null
        var stopping = false
        var firstEmptyStepsAt: Long? = null
        lateinit var death: IBinder.DeathRecipient
    }

    override fun onBind(intent: Intent): IBinder = receiver.binder

    override fun onUnbind(intent: Intent): Boolean {
        active?.let(::stop)
        return false
    }

    override fun onDestroy() {
        active?.let(::stop)
        super.onDestroy()
    }

    private fun trusted(uid: Int): Boolean {
        if (Build.VERSION.SDK_INT < 28 || packageManager.getPackagesForUid(uid)?.singleOrNull() != HOST) return false
        val fingerprint = getString(R.string.neru_host_signer)
        if (fingerprint.length != 64) return false
        val certificate = fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return packageManager.hasSigningCertificate(uid, certificate, PackageManager.CERT_INPUT_SHA256)
    }

    private fun receive(message: Message): Boolean {
        if (!trusted(message.sendingUid)) return true
        try {
            val data = message.data
            if (data.getInt("version") != 1) return true
            val rawId = data.getString("attemptId") ?: return true
            if (rawId.length != 36) return true
            val id = UUID.fromString(rawId)
            val reply = message.replyTo ?: return true
            val current = active
            when (message.what) {
                1 -> {
                    if (current != null) return true
                    val requested = data.getStringArrayList("tasks")
                    val task = requested?.singleOrNull() ?: return true
                    val tab = when (task) {
                        MOVEMENT -> RewardTabPolicy.Tab.MOVE
                        STEPS -> RewardTabPolicy.Tab.STEPS
                        MAP -> RewardTabPolicy.Tab.UNKNOWN
                        else -> return true
                    }
                    val attempt = Attempt(id, reply, task, tab)
                    attempt.death = IBinder.DeathRecipient { handler.post { stop(attempt) } }
                    reply.binder.linkToDeath(attempt.death, 0)
                    active = attempt
                    poll(attempt)
                }
                2 -> if (current?.id == id && current.reply.binder == reply.binder) stop(current)
            }
        } catch (_: IllegalArgumentException) {
            // Malformed request.
        } catch (_: BadParcelableException) {
            // Malformed request.
        } catch (_: RemoteException) {
            // Client disappeared before a run could be registered.
        }
        return true
    }

    private fun poll(attempt: Attempt) {
        if (active !== attempt) return
        val engine = attempt.engine
        if (engine == null) {
            val candidate = PowlAccessibilityService.instance
            if (attempt.stopping || SystemClock.elapsedRealtime() >= attempt.startDeadline ||
                candidate?.isAutomaticOperationRunning() == true || hasOtherTorimaService()) {
                finish(attempt, null)
                return
            }
            if (candidate != null && getSystemService(PowerManager::class.java).isInteractive &&
                !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
                candidate.rootInActiveWindow?.packageName?.toString() == TARGET &&
                attempt.reply.binder.isBinderAlive) {
                if (attempt.tab == RewardTabPolicy.Tab.STEPS && candidate.observesEmptyQueueSteps()) {
                    val now = SystemClock.elapsedRealtime()
                    val first = attempt.firstEmptyStepsAt
                    if (first == null) attempt.firstEmptyStepsAt = now
                    else if (RewardTabPolicy.shouldFinishEmpty(first, 2, now)) {
                        send(attempt, 101)
                        finish(attempt, now, noTarget = true)
                        return
                    }
                } else {
                    attempt.firstEmptyStepsAt = null
                    if (candidate.startQueueCollection(attempt.id, attempt.tab, mapOnly = attempt.task == MAP)) {
                        attempt.engine = candidate
                        if (!send(attempt, 101)) stop(attempt)
                    }
                }
            } else attempt.firstEmptyStepsAt = null
        } else {
            val confirmedAt = engine.queueCollectionConfirmation(attempt.id)
            val mapEmpty = engine.wasQueueMapEmpty(attempt.id)
            val userStopped = engine.wasQueueCollectionStoppedByUser(attempt.id)
            if (engine.releaseQueueCollection(attempt.id)) {
                finish(attempt, confirmedAt, userStopped, noTarget = mapEmpty)
                return
            }
        }
        handler.postDelayed({ poll(attempt) }, 350)
    }

    private fun hasOtherTorimaService(): Boolean =
        getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { info ->
                val owner = info.resolveInfo.serviceInfo.packageName
                owner == HOST || (owner != packageName && owner.startsWith("com.neru.powlautotest"))
            }

    private fun stop(attempt: Attempt) {
        if (active !== attempt) return
        attempt.stopping = true
        attempt.engine?.stopQueueCollection(attempt.id)
    }

    private fun finish(attempt: Attempt, confirmedAt: Long?, userStopped: Boolean = false, noTarget: Boolean = false) {
        active = null
        attempt.reply.binder.unlinkToDeath(attempt.death, 0)
        val result = Bundle().apply {
            putString("task", attempt.task)
            putString("status", when {
                confirmedAt == null -> "ERROR"
                noTarget -> "NO_TARGET"
                else -> "COMPLETED"
            })
            if (userStopped && confirmedAt == null) putBoolean("userStopped", true)
            if (confirmedAt != null) {
                putString("screenKey", when (attempt.task) {
                    STEPS -> "torima.steps_home"
                    MAP -> "torima.map_stock"
                    else -> "torima.move_home"
                })
                putLong("capturedAtMs", confirmedAt)
                putString("foregroundPackage", TARGET)
            }
        }
        send(attempt, 102, result)
        send(attempt, 103)
    }

    private fun send(attempt: Attempt, what: Int, result: Bundle? = null): Boolean = try {
        attempt.reply.send(Message.obtain(null, what).apply {
            data = Bundle().apply {
                putInt("version", 1)
                putString("attemptId", attempt.id.toString())
                if (result != null) putParcelableArrayList("results", arrayListOf(result))
            }
        })
        true
    } catch (_: RemoteException) {
        false
    }

    private companion object {
        const val HOST = "com.neru.automation"
        const val TARGET = "jp.co.incrementp.milemobile"
        const val MOVEMENT = "MOVEMENT"
        const val STEPS = "STEPS"
        const val MAP = "MAP"
    }
}
