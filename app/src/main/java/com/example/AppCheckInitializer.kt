package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val APP_CHECK_TAG = "AppCheckInit"

// Contract keys defined by the Firebase App Check SDK and test harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val HARNESS_PREFS_NAME = "appcheck_harness_state"
private const val HARNESS_HAS_TOKEN_KEY = "has_injected_debug_token"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private val isAppCheckInstalled = AtomicBoolean(false)

const val EXPECTED_PROVISIONED_SHA1 =
    "3B:D1:05:42:7E:59:FD:6F:D7:9B:9F:47:84:CE:7E:0F:CD:CC:EE:2E"

@Volatile
var activeAppCheckMode: String = "uninitialized"
    private set

@Volatile
var lastAppCheckFailureCause: String? = null
    private set

@Volatile
var firstRealAppCheckCause: String? = null
    private set

@Volatile
var installedApkSha1: String = ""
    private set

@Volatile
var installedApkSha256: String = ""
    private set

@Suppress("DEPRECATION")
private fun resolveApkSigningFingerprints(context: Context): Pair<String, String> {
    return runCatching {
        val pm = context.packageManager
        val pkg = context.packageName
        val rawCertBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkg,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            val signingInfo = info.signingInfo
            val certs = if (signingInfo?.hasMultipleSigners() == true) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo?.signingCertificateHistory
            }
            certs?.firstOrNull()?.toByteArray()
        } else {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
            info.signatures?.firstOrNull()?.toByteArray()
        }
        if (rawCertBytes == null || rawCertBytes.isEmpty()) return@runCatching "" to ""
        val sha1 = MessageDigest.getInstance("SHA-1").digest(rawCertBytes)
            .joinToString(":") { b -> "%02X".format(b) }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(rawCertBytes)
            .joinToString(":") { b -> "%02X".format(b) }
        sha1 to sha256
    }.getOrDefault("" to "")
}

private fun resolveRecaptchaSiteKey(context: Context): String {
    val direct = runCatching { context.getString(R.string.recaptcha_site_key).trim() }.getOrNull()
    if (!direct.isNullOrBlank()) return direct
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    return if (resId != 0) context.getString(resId).trim() else ""
}

/**
 * Ensures App Check is initialized when background services (e.g. DailyGeminiSyncJobService)
 * wake up in a cold process where FirebaseInitProvider already initialized FirebaseApp.
 */
fun ensureAppCheckConfigured(context: Context) {
    if (!isAppCheckInstalled.get()) {
        configureAppCheck(context.applicationContext, null)
    }
}

private suspend fun fetchAppCheckTokenOnce(forceRefresh: Boolean): Result<String> {
    val appCheck = runCatching { FirebaseAppCheck.getInstance() }.getOrElse {
        return Result.failure(it)
    }
    val result = withTimeoutOrNull(6_500L) {
        suspendCancellableCoroutine<Result<String>> { cont ->
            appCheck.getAppCheckToken(forceRefresh)
                .addOnSuccessListener { token ->
                    val value = token?.token.orEmpty()
                    if (cont.isActive) {
                        if (value.isNotBlank()) {
                            cont.resume(Result.success(value))
                        } else {
                            cont.resume(Result.failure(IllegalStateException("Empty App Check token")))
                        }
                    }
                }
                .addOnFailureListener { ex ->
                    if (cont.isActive) {
                        cont.resume(Result.failure(ex))
                    }
                }
        }
    }
    return result ?: Result.failure(IllegalStateException("App Check token fetch timed out"))
}

/**
 * Warms up Firebase App Check attestation before Firebase AI calls so reCAPTCHA Enterprise
 * finishes client initialization and caches a valid token. Returns null on success, or the
 * exact underlying exception detail immediately if attestation fails (never triggering Firebase's
 * RetryManager "Too many attempts." backoff that masks the real HTTP/reCAPTCHA cause).
 */
suspend fun warmUpAppCheckToken(forceRefresh: Boolean = false): String? {
    val first = fetchAppCheckTokenOnce(forceRefresh)
    if (first.isSuccess) {
        lastAppCheckFailureCause = null
        return null
    }
    val firstErr = first.exceptionOrNull()
    val firstMsg = firstErr?.message.orEmpty()
    Log.w(APP_CHECK_TAG, "App Check token attempt 1 failed (force=$forceRefresh): $firstMsg", firstErr)

    // Retry ONLY if the first call timed out locally during cold start; HTTP/reCAPTCHA rejections
    // trigger Firebase RetryManager's exponential backoff and mask the real cause as "Too many attempts."
    val finalErr = if ("timed out" in firstMsg.lowercase()) {
        delay(800L)
        val second = fetchAppCheckTokenOnce(forceRefresh = false)
        if (second.isSuccess) {
            lastAppCheckFailureCause = null
            return null
        }
        second.exceptionOrNull() ?: firstErr
    } else {
        firstErr
    }

    val causeSummary = buildString {
        if (finalErr != null) {
            append(finalErr.javaClass.simpleName)
            val msg = finalErr.message?.trim().orEmpty()
            if (msg.isNotBlank()) {
                append(": ")
                append(msg.take(220))
            }
            val nested = finalErr.cause?.message?.trim().orEmpty()
            if (nested.isNotBlank() && nested !in msg) {
                append(" -> ")
                append(nested.take(120))
            }
        } else {
            append("Unknown attestation error")
        }
    }
    lastAppCheckFailureCause = causeSummary
    if ("too many attempts" !in causeSummary.lowercase()) {
        firstRealAppCheckCause = causeSummary
    }
    Log.e(APP_CHECK_TAG, "App Check attestation failed: $causeSummary", finalErr)
    return causeSummary
}

/**
 * Configures Firebase App Check before any UI, ViewModel, or Firebase AI Logic call.
 * - In AI Studio / emulator debug launches carrying `FIREBASE_APPCHECK_DEBUG_TOKEN`, persists
 *   the token synchronously with `.commit()` and installs `DebugAppCheckProviderFactory`.
 * - On physical phones running either Release or exported Debug APKs (no harness debug token),
 *   installs `RecaptchaAppCheckProviderFactory` with the provisioned `recaptcha_site_key` so
 *   App Check never fails with an unregistered random debug UUID.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        val appContext = context.applicationContext ?: context
        if (installedApkSha1.isBlank()) {
            val (sha1, sha256) = resolveApkSigningFingerprints(appContext)
            installedApkSha1 = sha1
            installedApkSha256 = sha256
        }
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }

        val siteKey = resolveRecaptchaSiteKey(appContext)
        val appCheck = FirebaseAppCheck.getInstance()

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            val harnessPrefs = appContext.getSharedPreferences(HARNESS_PREFS_NAME, Context.MODE_PRIVATE)

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val prefs = appContext.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit() is required before DebugAppCheckProviderFactory reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                harnessPrefs.edit()
                    .putBoolean(HARNESS_HAS_TOKEN_KEY, true)
                    .commit()
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                activeAppCheckMode = "DebugToken"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "App Check debug secret configured and DebugAppCheckProviderFactory installed.")
            } else if (harnessPrefs.getBoolean(HARNESS_HAS_TOKEN_KEY, false)) {
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                activeAppCheckMode = "DebugToken(Persisted)"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "Persisted App Check debug token active; DebugAppCheckProviderFactory installed.")
            } else if (siteKey.isNotBlank()) {
                // Physical phone running an exported Debug APK outside AI Studio has no debug-token Intent extra.
                // Using RecaptchaAppCheckProviderFactory avoids generating a random unregistered UUID (HTTP 403).
                appCheck.installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                activeAppCheckMode = "reCAPTCHA(DebugDevice)"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "No debug token extra on device; installed RecaptchaAppCheckProviderFactory.")
            } else {
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                activeAppCheckMode = "DebugFallback"
                isAppCheckInstalled.set(true)
                Log.w(APP_CHECK_TAG, "No debug token or reCAPTCHA site key found; fell back to DebugAppCheckProviderFactory.")
            }
        } else {
            if (siteKey.isNotBlank()) {
                appCheck.installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                activeAppCheckMode = "reCAPTCHA(Release)"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "RecaptchaAppCheckProviderFactory installed for release build.")
            } else {
                activeAppCheckMode = "MissingSiteKey"
                Log.e(APP_CHECK_TAG, "recaptcha_site_key string resource is missing or blank.")
            }
        }
    } catch (e: Exception) {
        activeAppCheckMode = "InitError(${e.javaClass.simpleName})"
        Log.e(APP_CHECK_TAG, "Failed to initialize Firebase App Check", e)
    }
}
