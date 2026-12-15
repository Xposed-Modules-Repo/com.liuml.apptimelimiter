package com.liuml.apptimelimiter.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

sealed interface DeviceCredentialResult {
    data object Success : DeviceCredentialResult
    data object Unavailable : DeviceCredentialResult
    data object Cancelled : DeviceCredentialResult
    data class Failed(val detail: String) : DeviceCredentialResult
}

/**
 * T07：重建管控锁 PIN 前的设备凭据闸门。
 *
 * PIN 已经丢失时，若“重建 PIN”按钮直接可用，等于给清空数据留后门。这里要求强生物识别
 * 或锁屏凭据（[BiometricManager.Authenticators.DEVICE_CREDENTIAL]）之一验证通过；
 * 两者都不可用时返回 [DeviceCredentialResult.Unavailable]，调用方只能提示“需联系设备管理员”，
 * 不得提供任何无凭据的重建通道。
 */
object DeviceCredentialGate {
    const val AUTHENTICATORS: Int =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun canAuthenticate(context: Context): Boolean = runCatching {
        BiometricManager.from(context.applicationContext)
            .canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onResult: (DeviceCredentialResult) -> Unit,
    ) {
        if (!canAuthenticate(activity)) {
            onResult(DeviceCredentialResult.Unavailable)
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult,
                ) {
                    onResult(DeviceCredentialResult.Success)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    onResult(
                        if (cancelled) {
                            DeviceCredentialResult.Cancelled
                        } else {
                            DeviceCredentialResult.Failed("code=$errorCode")
                        },
                    )
                }

                // 单次指纹不匹配不终止流程，交给系统继续重试；只在最终 error 时回传结果。
                override fun onAuthenticationFailed() = Unit
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            // DEVICE_CREDENTIAL 与 setNegativeButtonText 互斥，这里只设定 allowedAuthenticators。
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure {
            onResult(DeviceCredentialResult.Failed(it.javaClass.simpleName))
        }
    }
}

/**
 * 重建判定（纯逻辑，可单测）。取消、失败或无设备凭据都不允许重建 PIN。
 */
object ChildLockRebuildPolicy {
    enum class Decision {
        ALLOWED,
        DENIED_NO_CREDENTIAL,
        DENIED_CANCELLED,
        DENIED_FAILED,
    }

    fun decide(outcome: DeviceCredentialResult?): Decision = when (outcome) {
        DeviceCredentialResult.Success -> Decision.ALLOWED
        DeviceCredentialResult.Unavailable -> Decision.DENIED_NO_CREDENTIAL
        null, DeviceCredentialResult.Cancelled -> Decision.DENIED_CANCELLED
        is DeviceCredentialResult.Failed -> Decision.DENIED_FAILED
    }
}
