package com.example.multiplayer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun resolveDefaultWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
    if (resId == 0) return null
    return runCatching { context.getString(resId) }.getOrNull()?.takeIf { it.isNotBlank() }
}

suspend fun attemptAutoSignIn(context: Context): FirebaseUser? {
    if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) return null
    val existing = runCatching { Firebase.auth.currentUser }.getOrNull()
    if (existing != null) return existing

    val activity = context.findActivity() ?: return null
    val webClientId = resolveDefaultWebClientId(context) ?: return null

    val credentialManager = CredentialManager.create(activity)
    val googleIdOption = GetGoogleIdOption.Builder()
        .setServerClientId(webClientId)
        .setFilterByAuthorizedAccounts(true)
        .setAutoSelectEnabled(true)
        .build()

    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    return try {
        val result = credentialManager.getCredential(activity, request)
        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
            Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null))
                .await()
                .user
        } else {
            null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: NoCredentialException) {
        null
    } catch (_: GetCredentialCancellationException) {
        null
    } catch (e: Exception) {
        Log.w("GoogleAuth", "Auto sign-in skipped: ${e.message}")
        null
    }
}

suspend fun signInWithGoogle(context: Context): Result<FirebaseUser> {
    if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) {
        return Result.failure(IllegalStateException("Online multiplayer isn't configured in this APK build (missing Firebase config)."))
    }
    val activity = context.findActivity()
        ?: return Result.failure(IllegalStateException("Unable to open sign-in from current screen."))
    val webClientId = resolveDefaultWebClientId(context)
        ?: return Result.failure(IllegalStateException("Google Sign-In is not configured for this build."))

    val credentialManager = CredentialManager.create(activity)
    val option = GetSignInWithGoogleOption.Builder(webClientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(option)
        .build()

    return try {
        val result = credentialManager.getCredential(activity, request)
        val credential = result.credential
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            return Result.failure(IllegalStateException("Unexpected sign-in credential received."))
        }
        val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
        val authResult = Firebase.auth
            .signInWithCredential(GoogleAuthProvider.getCredential(token, null))
            .await()
        val user = authResult.user
            ?: return Result.failure(IllegalStateException("Sign-in succeeded without a user account."))
        Result.success(user)
    } catch (e: CancellationException) {
        throw e
    } catch (_: GetCredentialCancellationException) {
        Result.failure(IllegalStateException("Sign-in canceled."))
    } catch (e: NoCredentialException) {
        Result.failure(IllegalStateException("No Google account found on this device."))
    } catch (e: GetCredentialException) {
        Log.e("GoogleAuth", "Credential error: ${e.message}")
        Result.failure(IllegalStateException("Google Sign-In unavailable. Check Play Services and retry."))
    } catch (e: Exception) {
        Log.e("GoogleAuth", "Sign-in failed", e)
        Result.failure(e)
    }
}

suspend fun signOutGoogle(context: Context, onBeforeSignOut: suspend () -> Unit = {}) {
    withContext(NonCancellable) {
        runCatching { onBeforeSignOut() }
        runCatching { Firebase.auth.signOut() }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }
}
