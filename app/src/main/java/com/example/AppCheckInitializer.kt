package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.util.concurrent.atomic.AtomicBoolean

private const val APP_CHECK_TAG = "AppCheckInit"

// Contract keys defined by the Firebase App Check SDK and test harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val HARNESS_PREFS_NAME = "appcheck_harness_state"
private const val HARNESS_HAS_TOKEN_KEY = "has_injected_debug_token"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private val isAppCheckInstalled = AtomicBoolean(false)

@Volatile
var activeAppCheckMode: String = "uninitialized"
    private set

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
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }

        val siteKey = resolveRecaptchaSiteKey(appContext)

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
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                activeAppCheckMode = "DebugToken"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "App Check debug secret configured and DebugAppCheckProviderFactory installed.")
            } else if (harnessPrefs.getBoolean(HARNESS_HAS_TOKEN_KEY, false)) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                activeAppCheckMode = "DebugToken(Persisted)"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "Persisted App Check debug token active; DebugAppCheckProviderFactory installed.")
            } else if (siteKey.isNotBlank()) {
                // Physical phone running an exported Debug APK outside AI Studio has no debug-token Intent extra.
                // Using RecaptchaAppCheckProviderFactory avoids generating a random unregistered UUID (HTTP 403).
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                activeAppCheckMode = "reCAPTCHA(DebugDevice)"
                isAppCheckInstalled.set(true)
                Log.d(APP_CHECK_TAG, "No debug token extra on device; installed RecaptchaAppCheckProviderFactory.")
            } else {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                activeAppCheckMode = "DebugFallback"
                isAppCheckInstalled.set(true)
                Log.w(APP_CHECK_TAG, "No debug token or reCAPTCHA site key found; fell back to DebugAppCheckProviderFactory.")
            }
        } else {
            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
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
