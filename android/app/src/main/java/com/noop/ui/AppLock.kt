package com.noop.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Boop app lock (Android-only). Covers the app's SCREEN with a lock until the wearer unlocks with a
 * fingerprint/face or the phone's own PIN, pattern or password (the system prompt; Boop never sees or
 * stores any of it). Only the UI is covered: the strap service, sync, alarms, widgets, notifications
 * and scheduled jobs keep running exactly as before, and the app content underneath stays composed,
 * so unlocking returns to the same screen.
 */
object AppLockPrefs {
    private const val PREFS = "noop_app_lock"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TIMEOUT = "timeoutSec"

    /** Grace options in seconds; "Immediately" keeps a few seconds so system pickers don't relock. */
    val TIMEOUT_OPTIONS = listOf(5, 60, 300)
    const val DEFAULT_TIMEOUT_SEC = 60

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(c: Context): Boolean = p(c).getBoolean(KEY_ENABLED, false)
    fun setEnabled(c: Context, on: Boolean) = p(c).edit().putBoolean(KEY_ENABLED, on).apply()
    fun timeoutSec(c: Context): Int = p(c).getInt(KEY_TIMEOUT, DEFAULT_TIMEOUT_SEC)
    fun setTimeoutSec(c: Context, s: Int) = p(c).edit().putInt(KEY_TIMEOUT, s).apply()

    fun timeoutLabel(s: Int): String = when (s) {
        5 -> "Now"
        60 -> "1 min"
        300 -> "5 min"
        else -> "${s}s"
    }
}

object AppLock {
    /** True while the lock screen covers the app. Starts locked on a cold start when enabled. */
    var locked by mutableStateOf(false)
        private set
    private var lastBackgroundMs = 0L
    private var coldStartChecked = false
    private var prompting = false

    /** Pure: should the app lock on return, given when it went to the background. */
    fun shouldLock(enabled: Boolean, lastBackgroundMs: Long, nowMs: Long, timeoutSec: Int): Boolean =
        enabled && lastBackgroundMs > 0 && nowMs - lastBackgroundMs >= timeoutSec * 1000L

    /** Call from Activity.onStart. */
    fun onAppForeground(ctx: Context, nowMs: Long = System.currentTimeMillis()) {
        val enabled = AppLockPrefs.enabled(ctx)
        if (!coldStartChecked) {
            coldStartChecked = true
            if (enabled) locked = true
        } else if (shouldLock(enabled, lastBackgroundMs, nowMs, AppLockPrefs.timeoutSec(ctx))) {
            locked = true
        }
    }

    /** Call from Activity.onStop. A stop while the lock prompt is up is the prompt itself, not leaving. */
    fun onAppBackground(nowMs: Long = System.currentTimeMillis()) {
        if (!locked && !prompting) lastBackgroundMs = nowMs
    }

    fun unlock() {
        locked = false
        prompting = false
        lastBackgroundMs = 0L
    }

    /** Turning the lock off must never leave the screen covered. */
    fun disable(ctx: Context) {
        AppLockPrefs.setEnabled(ctx, false)
        unlock()
    }

    /** True when the phone has a screen lock (PIN/pattern/password), which the app lock relies on. */
    fun deviceSecure(ctx: Context): Boolean =
        (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    /** Null when the phone can show the unlock prompt, else a short reason the wearer can act on. */
    fun unavailableReason(ctx: Context): String? =
        if (deviceSecure(ctx)) null
        else "Set a screen lock (PIN, pattern or password) in your phone's settings first."

    private var pendingResult: ((Boolean, String?) -> Unit)? = null

    /**
     * Show the unlock prompt. [onResult] gets (true, null) on success, or (false, the phone's reason).
     *
     * Android 10+: the system BiometricPrompt (fingerprint/face, or the phone's PIN/pattern/password).
     * Several OEM builds fail that combined prompt straight away, so any error other than the wearer
     * cancelling falls back to the phone's standard confirm-credential screen via [keyguardLauncher],
     * which every phone with a screen lock supports. Older phones go straight to that screen.
     */
    fun prompt(activity: Activity, keyguardLauncher: (Intent) -> Unit, onResult: (Boolean, String?) -> Unit) {
        if (prompting) return
        prompting = true
        pendingResult = onResult
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            keyguardFallback(activity, keyguardLauncher, null)
            return
        }
        val builder = android.hardware.biometrics.BiometricPrompt.Builder(activity)
            .setTitle("Unlock Boop")
            .setSubtitle("Fingerprint or your phone's screen lock")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        runCatching {
            builder.build().authenticate(
                CancellationSignal(),
                activity.mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                        finish(true, null)
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (isUserCancel(errorCode)) finish(false, errString?.toString())
                        else keyguardFallback(activity, keyguardLauncher, errString?.toString())
                    }
                },
            )
        }.onFailure { keyguardFallback(activity, keyguardLauncher, it.message) }
    }

    /** Wearer backed out (cancel / back / tapped outside): report, don't fall back. */
    internal fun isUserCancel(code: Int): Boolean =
        code == 10 /* ERROR_USER_CANCELED */ || code == 13 /* ERROR_NEGATIVE_BUTTON */

    private fun keyguardFallback(activity: Activity, launcher: (Intent) -> Unit, reason: String?) {
        val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        @Suppress("DEPRECATION")
        val intent = runCatching { km.createConfirmDeviceCredentialIntent("Unlock Boop", "Use your phone's screen lock") }.getOrNull()
        if (intent == null) { finish(false, reason ?: "Your phone has no screen lock set."); return }
        runCatching { launcher(intent) }.onFailure { finish(false, reason ?: it.message) }
    }

    /** Result of the confirm-credential screen (routed from MainActivity). */
    fun onKeyguardResult(ok: Boolean) = finish(ok, if (ok) null else "Unlock wasn't confirmed.")

    private fun finish(ok: Boolean, reason: String?) {
        prompting = false
        val cb = pendingResult
        pendingResult = null
        cb?.invoke(ok, reason)
    }
}
/** The full-screen cover shown while [AppLock.locked]. Opaque and touch-consuming; auto-prompts once. */
@Composable
fun AppLockOverlay(onUnlockRequest: () -> Unit) {
    LaunchedEffect(Unit) { onUnlockRequest() }
    // Back must not reach the (hidden) app underneath; it just sends Boop to the background.
    val activity = androidx.compose.ui.platform.LocalContext.current as? Activity
    androidx.activity.compose.BackHandler(enabled = true) { activity?.moveTaskToBack(true) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.surfaceBase)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(32.dp),
        ) {
            val clock = rememberDotClock()
            Canvas(modifier = Modifier.size(120.dp)) {
                with(DotMatrix) { particleSphereGradient(fill = 0.85, now = clock.value) }
            }
            Text("Boop is locked", style = NoopType.title2, color = Palette.textPrimary)
            Text(
                "Your strap keeps syncing in the background.",
                style = NoopType.footnote, color = Palette.textTertiary, textAlign = TextAlign.Center,
            )
            NoopButton(text = "Unlock", leadingIcon = Icons.Outlined.Fingerprint, onClick = onUnlockRequest)
        }
        // Which build is installed, small at the bottom (Boop-NN plus the app version and its code).
        Text(
            appBuildLabel(),
            style = NoopType.footnote, color = Palette.textTertiary,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
        )
    }
}

/** e.g. "Boop-25 · 12.1.0-staging (558)": the Boop build plus the app version name and code. */
internal fun appBuildLabel(): String {
    val b = com.noop.BuildConfig.BOOP_BUILD
    val prefix = if (b == "dev") "Boop dev build" else "Boop-$b"
    return "$prefix · ${com.noop.BuildConfig.VERSION_NAME} (${com.noop.BuildConfig.VERSION_CODE})"
}
