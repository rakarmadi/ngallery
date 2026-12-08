package dev.raka.ngallery.ui

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import javax.crypto.Cipher

const val PIN_LENGTH = 6

/**
 * App-drawn PIN pad (the vault PIN is separate from the phone PIN, so no system credential UI).
 * Hardware keyboard: digits, Backspace, Enter (DeX). [onDone] fires when [PIN_LENGTH] digits are entered; the pad
 * then clears itself. The buffer lives here, in snapshot state: fast taps between recompositions all count.
 */
@Composable
fun PinPad(
    onDone: (String) -> Unit,
    title: String,
    message: String?,
    enabled: Boolean = true,
    onFingerprint: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var pin by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun add(d: Char) {
        if (!enabled || pin.length >= PIN_LENGTH) return
        pin += d
        if (pin.length == PIN_LENGTH) {
            val p = pin
            pin = ""
            onDone(p)
        }
    }
    fun onPin(p: String) { pin = p }
    Column(
        modifier
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val code = e.key.nativeKeyCode
                when (code) {
                    in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 -> { add('0' + (code - AndroidKeyEvent.KEYCODE_0)); true }
                    in AndroidKeyEvent.KEYCODE_NUMPAD_0..AndroidKeyEvent.KEYCODE_NUMPAD_9 -> { add('0' + (code - AndroidKeyEvent.KEYCODE_NUMPAD_0)); true }
                    AndroidKeyEvent.KEYCODE_DEL -> { if (enabled) onPin(pin.dropLast(1)); true }
                    AndroidKeyEvent.KEYCODE_ENTER -> true
                    else -> false
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(PIN_LENGTH) { i ->
                val on = i < pin.length
                Box(
                    Modifier.size(14.dp).clip(CircleShape)
                        .background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface)
                        .border(2.dp, if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            message ?: " ", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(24.dp))
        val rows = listOf("123", "456", "789")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { r.forEach { d -> Key(d.toString(), enabled) { add(d) } } } }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    if (onFingerprint != null) {
                        IconButton(onClick = onFingerprint, modifier = Modifier.size(72.dp), enabled = enabled) {
                            Icon(Icons.Filled.Fingerprint, "Sidik jari", Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Key("0", enabled) { add('0') }
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    IconButton(onClick = { if (enabled) onPin(pin.dropLast(1)) }, modifier = Modifier.size(72.dp), enabled = enabled) {
                        Icon(Icons.AutoMirrored.Filled.Backspace, "Hapus")
                    }
                }
            }
        }
    }
}

@Composable
private fun Key(label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(72.dp)) {
        Box(contentAlignment = Alignment.Center) { Text(label, style = MaterialTheme.typography.headlineMedium) }
    }
}

fun biometricAvailable(activity: Activity): Boolean =
    activity.getSystemService(BiometricManager::class.java)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

/** Platform BiometricPrompt, strong biometrics only: the phone PIN must not open the vault. [done] gets null on cancel/failure. */
fun authenticate(activity: Activity, cipher: Cipher, title: String, done: (Cipher?) -> Unit) {
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .setNegativeButton("Pakai PIN", activity.mainExecutor) { _, _ -> done(null) }
        .build()
    prompt.authenticate(
        BiometricPrompt.CryptoObject(cipher), CancellationSignal(), activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(result.cryptoObject?.cipher)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done(null)
        },
    )
}
