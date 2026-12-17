package com.example.firebase

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.diagnostics.DebugLogStore
import com.example.diagnostics.LogCategory
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager?,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
): kotlinx.coroutines.Job? {
    if (!FirebaseAvailability.isFirebaseConfigured(context)) {
        onUnauthenticated()
        return null
    }
    if (FirebaseAvailability.currentUserOrNull() != null) {
        DebugLogStore.i(LogCategory.AUTH, "Existing Firebase session restored")
        onAuthSuccess()
        return null
    }
    val manager = credentialManager ?: run {
        onUnauthenticated()
        return null
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return null
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        DebugLogStore.w(LogCategory.AUTH, "default_web_client_id missing during auto sign-in", throwable = e)
        null
    } ?: run {
        onUnauthenticated()
        return null
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    return scope.launch {
        try {
            val cred = manager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                DebugLogStore.i(LogCategory.AUTH, "Silent Google auto sign-in succeeded")
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DebugLogStore.d(
                LogCategory.AUTH,
                "Silent auto sign-in unavailable; showing interactive sign-in",
                "${e::class.java.simpleName}: ${e.message}"
            )
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager?,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: (String?) -> Unit = {}
): kotlinx.coroutines.Job? {
    if (!FirebaseAvailability.isFirebaseConfigured(context) || credentialManager == null) {
        val msg = "Google Sign-In is not available on this device or build. Tap 'Continue Without Google (Local Mode)' to use TapNC offline."
        DebugLogStore.w(LogCategory.AUTH, msg)
        onAuthError(msg)
        return null
    }
    val activity = context.findActivity() ?: run {
        val msg = "Unable to launch Google Sign-In without an Activity context"
        DebugLogStore.e(LogCategory.AUTH, msg)
        onAuthError(msg)
        return null
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        DebugLogStore.e(LogCategory.AUTH, "default_web_client_id not found", throwable = e)
        null
    } ?: run {
        val msg = "Google Sign-In is not configured in this build. Use 'Continue Without Google (Local Mode)' instead."
        onAuthError(msg)
        return null
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    return scope.launch {
        try {
            DebugLogStore.i(LogCategory.AUTH, "Launching interactive Credential Manager Google Sign-In")
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                DebugLogStore.d(LogCategory.AUTH, "Google ID token received; signing in to Firebase Auth")
                withContext(NonCancellable) {
                    Firebase.auth.signInWithCredential(
                        GoogleAuthProvider.getCredential(googleCred.idToken, null)
                    ).await()
                    DebugLogStore.i(LogCategory.AUTH, "Interactive Google Sign-In succeeded")
                }
                onAuthSuccess()
            } else {
                val msg = "Unexpected credential type returned by Credential Manager (${cred.type})"
                DebugLogStore.e(LogCategory.AUTH, msg)
                onAuthError(msg)
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            DebugLogStore.w(
                LogCategory.AUTH,
                "Google Sign-In cancelled or dismissed",
                "type=${e.type}, msg=${e.errorMessage ?: e.message}",
                e
            )
            onAuthCancelled(e.errorMessage?.toString() ?: e.message)
        } catch (e: CancellationException) {
            DebugLogStore.d(LogCategory.AUTH, "Google Sign-In coroutine cancelled")
            throw e
        } catch (e: Throwable) {
            Log.e("Auth", "Google Sign-In failed", e)
            DebugLogStore.e(
                LogCategory.AUTH,
                "Google Sign-In failed (${e::class.java.simpleName})",
                e.message,
                e
            )
            onAuthError(
                "Google Sign-In isn't available here (${e.localizedMessage ?: e::class.java.simpleName}). You can tap 'Continue Without Google (Local Mode)' to use TapNC without Google services."
            )
        }
    }
}

fun signOut(
    credentialManager: CredentialManager?,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                if (credentialManager != null) {
                    DebugLogStore.i(LogCategory.AUTH, "Clearing credential state and signing out")
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                }
            } catch (e: Throwable) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
                DebugLogStore.w(LogCategory.AUTH, "Failed to clear credential state", e.message)
            } finally {
                FirebaseAvailability.signOutSafe()
                DebugLogStore.i(LogCategory.AUTH, "Signed out of Firebase Auth")
                onSignOutComplete()
            }
        }
    }
}
